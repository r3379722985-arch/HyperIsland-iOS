package io.github.hyperisland.compose.service

import io.github.hyperisland.data.ConfigGuard
import io.github.hyperisland.data.ConfigStorageSchema
import io.github.hyperisland.compose.data.ConfigSectionGroups
import java.io.InputStream
import android.content.Context
import android.content.SharedPreferences
import io.github.hyperisland.compose.theme.MAX_UI_GLASS_BLUR_RADIUS
import io.github.hyperisland.compose.theme.MAX_UI_GLASS_TRANSPARENCY
import io.github.hyperisland.compose.theme.MAX_WALLPAPER_BLUR_RADIUS
import io.github.hyperisland.compose.theme.MAX_WALLPAPER_BRIGHTNESS
import io.github.hyperisland.compose.theme.MAX_WALLPAPER_DARK_BRIGHTNESS
import io.github.hyperisland.compose.theme.NavigationBarStyle
import io.github.hyperisland.compose.theme.PREF_CARD_GLASS_BLUR_RADIUS
import io.github.hyperisland.compose.theme.PREF_CARD_GLASS_ENABLED
import io.github.hyperisland.compose.theme.PREF_CARD_GLASS_TRANSPARENCY
import io.github.hyperisland.compose.theme.PREF_GLASS_EFFECTS_ENABLED
import io.github.hyperisland.compose.theme.PREF_NAVIGATION_BAR_GLASS_BLUR_RADIUS
import io.github.hyperisland.compose.theme.PREF_NAVIGATION_BAR_GLASS_ENABLED
import io.github.hyperisland.compose.theme.PREF_NAVIGATION_BAR_GLASS_TRANSPARENCY
import io.github.hyperisland.compose.theme.PREF_NAVIGATION_BAR_STYLE
import io.github.hyperisland.compose.theme.PREF_UI_GLASS_BLUR_RADIUS
import io.github.hyperisland.compose.theme.PREF_UI_GLASS_ENABLED
import io.github.hyperisland.compose.theme.PREF_UI_GLASS_TRANSPARENCY
import io.github.hyperisland.compose.theme.PREF_WALLPAPER_BLUR_RADIUS
import io.github.hyperisland.compose.theme.PREF_WALLPAPER_BRIGHTNESS
import io.github.hyperisland.compose.theme.PREF_WALLPAPER_DARK_BRIGHTNESS
import io.github.hyperisland.pet.CatDenSettings
import io.github.hyperisland.data.SystemUiEffectLevel
import io.github.hyperisland.utils.IslandBehaviorConfig
import io.github.hyperisland.utils.IslandMediaBackgroundConfig
import io.github.hyperisland.utils.IslandWidthPreferences
import io.github.hyperisland.utils.SoftGlassSceneBrightnessConfig
import io.github.hyperisland.xposed.hook.SystemUI.extensions.StatusBarScrollToTopHook.StatusBarScrollToTopMode
import org.json.JSONArray
import org.json.JSONObject

internal object ConfigBackupService {
    private const val prefsName = "FlutterSharedPreferences"
    private const val legacyStoragePrefix = "flutter."
    private const val schemaVersion = 2
    private const val appConfigPrefix = "pref_app_config_"
    private const val whitelistKey = "pref_generic_whitelist"

    private fun isLocalPetKey(key: String) = key == CatDenSettings.ADOPTED || key == CatDenSettings.MODEL_ID

    /** 分节并集匹配（exact+prefix），备份白名单的分节层。 */
    private fun sectionMatcher(key: String): Boolean =
        ConfigSectionGroups.any { it.matches(key) }

    fun exportJson(context: Context): String {
        val prefs = prefs(context)
        migrateLegacyPrefs(prefs)
        val settings = JSONObject()
        logicalEntries(prefs).forEach { (key, value) ->
            // 只导出白名单键：私密/端点/仅本机键永不导出，未知/别名键也不带出。
            if (ConfigGuard.isWhitelistedBackupKey(key, ::sectionMatcher)) {
                settings.put(key, exportValue(value))
            }
        }
        // 自检：导出内容绝不能含私密/端点键，命中即失败关闭而不是泄露。
        check(settings.keys().asSequence().none { ConfigGuard.isBlockedKey(it) }) {
            "Export contains blocked keys"
        }
        val appVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
        settings.put("pref_config_app_version", appVersion)
        settings.put("pref_config_schema_version", schemaVersion)
        return JSONObject()
            .put("version", schemaVersion)
            .put("appVersion", appVersion)
            .put("settings", settings)
            .toString(2)
    }

    /** 流式导入：边读边计数，超 2MB 立即中止，不先全量读入。 */
    fun importJson(context: Context, input: InputStream): Int {
        val bytes = runCatching { ConfigGuard.readCapped(input) }
            .getOrElse { throw InvalidConfigException() }
        return importJson(context, bytes.toString(Charsets.UTF_8))
    }

    fun importJson(context: Context, raw: String): Int {
        // 备份是纯配置 JSON，正常远小于此；按 UTF-8 字节计，超限视为损坏/恶意文件。
        if (raw.toByteArray(Charsets.UTF_8).size > ConfigGuard.MAX_PAYLOAD_BYTES) {
            throw InvalidConfigException()
        }
        // 严格解析：重复键、NaN/Infinity 字面量、超深嵌套、尾随垃圾一律拒绝
        // （org.json 会静默吞重复键并接受非有限字面量）。
        val root = ConfigGuard.parseStrictJson(raw) as? Map<*, *>
            ?: throw InvalidConfigException()
        val settings = root["settings"] as? Map<*, *> ?: throw InvalidConfigException()
        val values = linkedMapOf<String, Any>()
        for ((rawKey, rawValue) in settings) {
            val key = rawKey as? String ?: continue
            if (isLocalPetKey(key)) continue
            // 白名单+类型+值域：私密/端点/越界/大小写/空格/别名键跳过，嵌套对象拒绝，
            // app_config 递归校验。单键非法只跳过该键，不整包失败。
            if (!ConfigGuard.isWhitelistedBackupKey(key, ::sectionMatcher)) continue
            if (rawValue == null) continue
            val guarded = ConfigGuard.sanitizeValue(key, rawValue) ?: continue
            val value = BackupValueSanitizer.sanitizePrimitive(key, guarded) ?: continue
            val normalized: Any? = when (key) {
                CatDenSettings.SHOW_ON_ISLAND, CatDenSettings.QUIET, CatDenSettings.EXPANDABLE,
                CatDenSettings.SHOW_IN_BOTTOM_BAR, CatDenSettings.FIXED_WIDTH_ENABLED,
                PREF_GLASS_EFFECTS_ENABLED, PREF_UI_GLASS_ENABLED, PREF_CARD_GLASS_ENABLED,
                PREF_NAVIGATION_BAR_GLASS_ENABLED, IslandMediaBackgroundConfig.KEY ->
                    value as? Boolean
                CatDenSettings.DISPLAY_MODE -> (value as? String)?.let(CatDenSettings::displayMode)
                CatDenSettings.FIXED_WIDTH -> (value as? Number)?.toLong()
                    ?.let { IslandWidthPreferences.clamp(it).toLong() }
                PREF_UI_GLASS_TRANSPARENCY, PREF_CARD_GLASS_TRANSPARENCY,
                PREF_NAVIGATION_BAR_GLASS_TRANSPARENCY -> (value as? Number)?.toLong()
                    ?.coerceIn(0, MAX_UI_GLASS_TRANSPARENCY)
                PREF_UI_GLASS_BLUR_RADIUS, PREF_CARD_GLASS_BLUR_RADIUS,
                PREF_NAVIGATION_BAR_GLASS_BLUR_RADIUS -> (value as? Number)?.toLong()
                    ?.coerceIn(0, MAX_UI_GLASS_BLUR_RADIUS)
                PREF_WALLPAPER_BLUR_RADIUS -> (value as? Number)?.toLong()
                    ?.coerceIn(0, MAX_WALLPAPER_BLUR_RADIUS)
                PREF_WALLPAPER_BRIGHTNESS -> (value as? Number)?.toLong()
                    ?.coerceIn(0, MAX_WALLPAPER_BRIGHTNESS)
                PREF_WALLPAPER_DARK_BRIGHTNESS -> (value as? Number)?.toLong()
                    ?.coerceIn(0, MAX_WALLPAPER_DARK_BRIGHTNESS)
                PREF_NAVIGATION_BAR_STYLE -> NavigationBarStyle.entries
                    .firstOrNull { it.storedValue == value }?.storedValue
                SoftGlassSceneBrightnessConfig.BRIGHTNESS_KEY -> (value as? Number)?.toLong()
                    ?.let(SoftGlassSceneBrightnessConfig::brightness)
                StatusBarScrollToTopMode.KEY -> (value as? String)
                    ?.let { StatusBarScrollToTopMode.fromStoredValue(it).storedValue }
                SystemUiEffectLevel.KEY -> (value as? Number)?.toLong()
                    ?.let { SystemUiEffectLevel.fromStoredValue(it).toLong() }
                else -> value
            }
            if (normalized != null) {
                values[key] = normalized
            }
        }
        // 过滤后 0 键：报错且不清原配置。
        if (values.isEmpty()) {
            throw InvalidConfigException()
        }
        (root["appVersion"] as? String)?.trim()?.takeIf(String::isNotEmpty)?.let { appVersion ->
            if (appVersion.length <= 64) values.putIfAbsent("pref_config_app_version", appVersion)
        }

        val prefs = prefs(context)
        val entries = logicalEntries(prefs)
        // 仅当备份确实带应用级配置时才整体替换旧应用配置；只删白名单内的
        // app_config/旧版动态键，私密键永不触碰。
        val importsAppConfig = values.keys.any(::isImportedAppConfigKey)
        val removals = if (importsAppConfig) {
            entries.keys.filter {
                isImportedAppConfigKey(it) && !ConfigGuard.isBlockedKey(it) &&
                    ConfigGuard.isWhitelistedBackupKey(it, ::sectionMatcher)
            }
        } else {
            emptyList()
        }
        val importedVersion = (root["version"] as? Number)?.toInt() ?: 1
        val affected = (removals + values.keys +
            if (importedVersion >= schemaVersion) listOf("pref_config_schema_version") else emptyList()
            ).distinct()
        val backup = affected.associateWith { entries[it] }
        val editor = prefs.edit()
        removals.forEach { editor.remove(storageKey(it)) }
        var count = 0
        values.forEach { (key, value) ->
            when (value) {
                is Boolean -> editor.putBoolean(storageKey(key), value)
                is Number -> if (ConfigStorageSchema.isDouble(key, value)) {
                    editor.putString(storageKey(key), ConfigStorageSchema.encodeDouble(value))
                } else {
                    editor.putLong(storageKey(key), value.toLong())
                }
                is String -> editor.putString(storageKey(key), value)
            }
            count++
        }
        if (importedVersion >= schemaVersion) {
            editor.putLong(storageKey("pref_config_schema_version"), schemaVersion.toLong())
        }
        if (!editor.commit()) {
            // commit 失败回滚快照，不半写。
            val rollback = prefs.edit()
            backup.forEach { (key, old) ->
                when (old) {
                    null -> rollback.remove(storageKey(key))
                    is Boolean -> rollback.putBoolean(storageKey(key), old)
                    is Number -> rollback.putLong(storageKey(key), old.toLong())
                    is String -> rollback.putString(storageKey(key), old)
                    else -> rollback.remove(storageKey(key))
                }
            }
            rollback.commit()
            throw IllegalStateException("SharedPreferences commit failed")
        }
        return count + migrateLegacyPrefs(prefs, force = importedVersion < schemaVersion)
    }

    fun cleanUninstalled(context: Context): Int {
        val prefs = prefs(context)
        migrateLegacyPrefs(prefs)
        val installed = context.packageManager.getInstalledApplications(0).mapTo(mutableSetOf()) { it.packageName }
        val entries = logicalEntries(prefs)
        val editor = prefs.edit()
        var count = 0
        entries.keys.filter { it.startsWith(appConfigPrefix) }.forEach { key ->
            if (key.removePrefix(appConfigPrefix) !in installed) {
                editor.remove(storageKey(key))
                count++
            }
        }
        val enabled = csv(entries[whitelistKey] as? String)
        val remaining = enabled.intersect(installed)
        if (remaining.size != enabled.size) {
            editor.putString(storageKey(whitelistKey), remaining.joinToString(","))
            count += enabled.size - remaining.size
        }
        if (!editor.commit()) throw IllegalStateException("SharedPreferences commit failed")
        return count
    }

    fun cleanDisabled(context: Context): Int {
        val prefs = prefs(context)
        migrateLegacyPrefs(prefs)
        val enabledPackages = csv(logicalEntries(prefs)[whitelistKey] as? String)
        val editor = prefs.edit()
        var count = 0
        logicalEntries(prefs).forEach { (key, value) ->
            if (!key.startsWith(appConfigPrefix) || value !is String) return@forEach
            val packageName = key.removePrefix(appConfigPrefix)
            val config = runCatching { JSONObject(value) }.getOrElse { JSONObject() }
            val toast = config.optJSONObject("toast")
            if (toast != null && !toast.optBoolean("forward", false)) {
                config.remove("toast")
                count++
            }
            if (packageName !in enabledPackages) {
                if (config.remove("notification") != null) count++
                if (config.remove("channels") != null) count++
            } else {
                val channels = config.optJSONObject("channels")
                val enabledChannels = channels?.optJSONArray("enabled")?.stringSet()
                val channelSettings = channels?.optJSONObject("settings")
                if (enabledChannels != null && channelSettings != null) {
                    channelSettings.keys().asSequence().toList().forEach { channelId ->
                        if (channelId !in enabledChannels) {
                            channelSettings.remove(channelId)
                            count++
                        }
                    }
                    if (channelSettings.length() == 0) channels.remove("settings")
                }
            }
            if (config.length() == 0) editor.remove(storageKey(key))
            else editor.putString(storageKey(key), config.toString())
        }
        if (!editor.commit()) throw IllegalStateException("SharedPreferences commit failed")
        return count
    }

    private fun migrateLegacyPrefs(prefs: SharedPreferences, force: Boolean = false): Int {
        val entries = logicalEntries(prefs)
        val current = (entries["pref_config_schema_version"] as? Number)?.toInt() ?: 1
        val migrateAllLegacyFields = force || current < schemaVersion
        // Previous v2 backups could still contain this key because the migration did not know it.
        val channelFields = if (migrateAllLegacyFields) ConfigStorageSchema.channelFields
            else ConfigStorageSchema.channelFields.filterKeys { it == "status_bar_icon" }
        val channelKeys = entries.keys.filter { key -> channelFields.values.any { key.startsWith(it.prefix) } }
        if (!migrateAllLegacyFields && channelKeys.isEmpty()) return 0

        val packages = csv(entries[whitelistKey] as? String).toMutableSet()
        entries.keys.forEach { key ->
            when {
                key.startsWith(appConfigPrefix) -> packages += key.removePrefix(appConfigPrefix)
                else -> legacyPackageName(key)?.takeIf(String::isNotEmpty)?.let(packages::add)
            }
        }
        val sortedPackages = packages.sortedByDescending(String::length)
        val sortedFields = channelFields.entries.sortedByDescending { it.value.prefix.length }
        val channelsByPackage = channelKeys.mapNotNull { key ->
            for ((name, field) in sortedFields) {
                if (!key.startsWith(field.prefix)) continue
                val rest = key.removePrefix(field.prefix)
                val pkg = sortedPackages.firstOrNull { rest.startsWith("${it}_") } ?: continue
                val channelId = rest.substring(pkg.length + 1).takeIf(String::isNotEmpty) ?: continue
                return@mapNotNull LegacyChannelValue(key, pkg, channelId, name, field)
            }
            null
        }.groupBy(LegacyChannelValue::packageName)

        val editor = prefs.edit()
        var count = 0
        packages.forEach { packageName ->
            val configKey = "$appConfigPrefix$packageName"
            val config = runCatching { JSONObject(entries[configKey] as? String ?: "{}") }.getOrElse { JSONObject() }
            if (migrateAllLegacyFields) {
                count += migrateSection(config, "toast", packageName, ConfigStorageSchema.toastFields, entries)
                count += migrateSection(config, "notification", packageName, ConfigStorageSchema.notificationFields, entries)
            }

            val channels = config.optJSONObject("channels") ?: JSONObject()
            if (migrateAllLegacyFields) {
                (entries["pref_channels_$packageName"] as? String)?.takeIf(String::isNotEmpty)?.let { raw ->
                    channels.put("enabled", JSONArray(csv(raw).toList()))
                    count++
                }
            }
            val channelSettings = channels.optJSONObject("settings") ?: JSONObject()
            channelsByPackage[packageName].orEmpty().forEach { entry ->
                val channel = channelSettings.optJSONObject(entry.channelId) ?: JSONObject()
                val value = entries[entry.key]
                if (value != entry.field.defaultValue && (migrateAllLegacyFields || !channel.has(entry.name))) {
                    channel.put(entry.name, exportValue(value))
                    channelSettings.put(entry.channelId, channel)
                    count++
                }
            }
            if (channelSettings.length() > 0) channels.put("settings", channelSettings)
            if (channels.length() > 0) config.put("channels", channels)
            if (config.length() > 0) editor.putString(storageKey(configKey), config.toString())
        }
        val migratedKeys = if (migrateAllLegacyFields) {
            entries.keys.filter(::isLegacyAppConfigKey)
        } else {
            channelsByPackage.values.flatten().map(LegacyChannelValue::key)
        }
        if (!migrateAllLegacyFields && migratedKeys.isEmpty()) return 0
        migratedKeys.forEach { editor.remove(storageKey(it)) }
        editor.putLong(storageKey("pref_config_schema_version"), schemaVersion.toLong())
        if (!editor.commit()) throw IllegalStateException("SharedPreferences commit failed")
        return count
    }

    private data class LegacyChannelValue(
        val key: String,
        val packageName: String,
        val channelId: String,
        val name: String,
        val field: ConfigStorageSchema.LegacyField,
    )

    private fun migrateSection(
        config: JSONObject,
        sectionName: String,
        packageName: String,
        fields: Map<String, ConfigStorageSchema.LegacyField>,
        entries: Map<String, Any?>,
    ): Int {
        val section = config.optJSONObject(sectionName) ?: JSONObject()
        var count = 0
        fields.forEach { (name, field) ->
            val value = entries["${field.prefix}$packageName"] ?: return@forEach
            if (value != field.defaultValue) {
                section.put(name, exportValue(value))
                count++
            } else {
                section.remove(name)
            }
        }
        if (section.length() == 0) config.remove(sectionName) else config.put(sectionName, section)
        return count
    }

    private fun logicalEntries(prefs: SharedPreferences): Map<String, Any?> = prefs.all
        .filterKeys { it.startsWith(legacyStoragePrefix) }
        .mapKeys { it.key.removePrefix(legacyStoragePrefix) }

    private fun exportValue(value: Any?): Any = if (value is String && value.startsWith(ConfigStorageSchema.DOUBLE_PREFIX)) {
        ConfigStorageSchema.decodeDouble(value) ?: value
    } else {
        value ?: JSONObject.NULL
    }


    private fun legacyPackageName(key: String): String? {
        (ConfigStorageSchema.toastFields.values + ConfigStorageSchema.notificationFields.values).firstOrNull { key.startsWith(it.prefix) }?.let {
            return key.removePrefix(it.prefix)
        }
        return key.takeIf { it.startsWith("pref_channels_") }?.removePrefix("pref_channels_")
    }

    private fun isImportedAppConfigKey(key: String): Boolean =
        key.startsWith(appConfigPrefix) || isLegacyAppConfigKey(key)

    private fun isLegacyAppConfigKey(key: String): Boolean =
        legacyPackageName(key) != null || ConfigStorageSchema.channelFields.values.any { key.startsWith(it.prefix) }

    private fun storageKey(key: String) = legacyStoragePrefix + key
    private fun prefs(context: Context) = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private fun csv(value: String?): Set<String> = value.orEmpty().split(',').filter(String::isNotEmpty).toSet()
    private fun JSONArray.stringSet(): Set<String> = buildSet {
        for (index in 0 until length()) optString(index).takeIf(String::isNotEmpty)?.let(::add)
    }
}

internal class InvalidConfigException : IllegalArgumentException()
