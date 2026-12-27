package io.github.hyperisland.compose.data

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import io.github.hyperisland.utils.LiquidGlassDefaults
import io.github.hyperisland.utils.LiquidGlassSnapshot
import io.github.hyperisland.utils.LiquidGlassStateSnapshot
import org.json.JSONObject

/**
 * ios.8 液态玻璃旧配置迁移。
 *
 * 本地三态配置恰等于 ios.7 内置液态玻璃旧默认组合（见
 * [LiquidGlassDefaults.isOldLiquidGlassDefault]）时，静默升级到新默认
 * （#101014 / 60% / 模糊 24 / softDarker 18 / 描边 show）；用户改过
 * 任一字段都不强改。只跑一次：独立版本键
 * [VERSION_KEY] 标记完成，不复用备份的 pref_config_schema_version
 * （那是 ConfigBackupService 的版本号，混用会让备份导入的旧字段迁移被跳过）。
 *
 * 全部写入走同一个 editor + commit：commit 失败时版本键也不落盘，
 * 下次启动重试；重复执行幂等（升级后不再匹配旧组合）。
 */
internal object LiquidGlassMigration {

    const val VERSION_KEY = "pref_liquid_glass_migration_version"
    private const val VERSION = 1
    private const val TAG = "HyperIsland[GlassMigration]"
    private const val PREFS_NAME = "FlutterSharedPreferences"
    private const val DRAFTS_PREFS_NAME = "HyperIslandMaterialDrafts"
    private const val FLUTTER_PREFIX = "flutter."

    private val STATE_NAMES = listOf("small", "big", "expand")

    private val OUTLINE_KEYS = listOf(
        "pref_island_outline_mode",
        "pref_focus_outline_mode",
        "pref_island_outline_style",
        "pref_island_outline_width_tenths",
        "pref_island_outline_alpha",
        "pref_outer_glow_single_color",
    )

    /**
     * 启动时调用（主进程）。返回 true 表示本次执行了迁移写入或标记完成；
     * 读取/解析异常或 commit 失败返回 false，下次启动再试，不丢配置。
     */
    fun migrateIfNeeded(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val storedVersion = (prefs.all[storageKey(VERSION_KEY)] as? Number)?.toInt() ?: 0
        if (storedVersion >= VERSION) return false

        val snapshot = runCatching { readSnapshot(prefs) }
            .onFailure { Log.w(TAG, "read config failed, retry next launch", it) }
            .getOrNull() ?: return false

        // 草稿槽里恰为旧默认的柔光参数先升级：否则切走再切回材质时
        // 旧参数会被翻出来。草稿 commit 失败则整体放弃本次迁移，下次重试。
        if (!upgradeOldDrafts(context)) return false

        val editor = prefs.edit()
        if (LiquidGlassDefaults.isOldLiquidGlassDefault(snapshot)) {
            STATE_NAMES.forEach { state ->
                val materialKey = "pref_island_material_${state}_config"
                val upgraded = upgradeMaterialJson(prefs.getString(storageKey(materialKey), null))
                    ?: return false
                editor.putString(storageKey(materialKey), upgraded)
                editor.putBoolean(storageKey("pref_island_blur_${state}_enabled"), true)
                editor.putLong(
                    storageKey("pref_island_blur_${state}_radius"),
                    LiquidGlassDefaults.NEW_BLUR.toLong(),
                )
                editor.putString(
                    storageKey("pref_island_blur_${state}_color"),
                    LiquidGlassDefaults.NEW_BLEND_COLOR,
                )
            }
            editor.putString(storageKey("pref_island_outline_mode"), "show")
            editor.putString(storageKey("pref_focus_outline_mode"), "hide")
            editor.putString(storageKey("pref_island_outline_style"), "subtle_light")
            editor.putLong(storageKey("pref_island_outline_width_tenths"), 8L)
            editor.putLong(storageKey("pref_island_outline_alpha"), 40L)
            editor.putBoolean(storageKey("pref_outer_glow_single_color"), false)
        }
        editor.putLong(storageKey(VERSION_KEY), VERSION.toLong())
        val committed = runCatching { editor.commit() }.getOrDefault(false)
        if (!committed) {
            Log.w(TAG, "commit failed, retry next launch")
        }
        return committed
    }

    /**
     * 旧预设重新应用前的处理（不改 PresetStore 的整体替换语义）：
     *
     * - 预设里恰为旧默认的材质/描边升级到新默认，避免把 softDarker 18
     *   和新描边覆盖回 0 / hide；
     * - 旧预设缺失的 softDarker / 描边键用当前配置补齐，整体替换时
     *   不会把现有值清成 0 / 默认；
     * - 显式写了其他值的自定义预设原样保留。
     */
    fun preparePresetForApply(
        context: Context,
        preset: ConfigPreset,
        selectedSectionIds: Set<String>,
    ): ConfigPreset {
        val background = preset.sections["appearance_background"]
            ?.takeIf { "appearance_background" in selectedSectionIds }
        val outline = preset.sections["appearance_outline"]
            ?.takeIf { "appearance_outline" in selectedSectionIds }
        if (background == null && outline == null) return preset

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val sections = LinkedHashMap(preset.sections)
        var changed = false

        if (background != null) {
            val upgraded = JSONObject(background.toString())
            STATE_NAMES.forEach { state ->
                val materialKey = "pref_island_material_${state}_config"
                val raw = upgraded.optString(materialKey).takeIf { it.isNotBlank() }
                    ?: return@forEach
                val material = runCatching { JSONObject(raw) }.getOrNull() ?: return@forEach
                when {
                    LiquidGlassDefaults.isOldLiquidGlassMaterial(material.toFieldMap()) -> {
                        upgraded.put(materialKey, upgradeMaterialJson(raw) ?: raw)
                        upgraded.put("pref_island_blur_${state}_enabled", true)
                        upgraded.put("pref_island_blur_${state}_radius", LiquidGlassDefaults.NEW_BLUR)
                        upgraded.put(
                            "pref_island_blur_${state}_color",
                            LiquidGlassDefaults.NEW_BLEND_COLOR,
                        )
                        changed = true
                    }
                    !material.has("softDarker") -> {
                        currentSoftDarker(prefs, state)?.let { current ->
                            material.put("softDarker", current)
                            upgraded.put(materialKey, material.toString())
                            changed = true
                        }
                    }
                }
            }
            if (changed) sections["appearance_background"] = upgraded
        }

        if (outline != null) {
            val fields = outline.toFieldMap()
            val upgraded = JSONObject(outline.toString())
            if (LiquidGlassDefaults.isOldLiquidGlassOutline(fields)) {
                upgraded.put("pref_island_outline_mode", "show")
                upgraded.put("pref_focus_outline_mode", "hide")
                upgraded.put("pref_island_outline_style", "subtle_light")
                upgraded.put("pref_island_outline_width_tenths", 8)
                upgraded.put("pref_island_outline_alpha", 40)
                upgraded.put("pref_outer_glow_single_color", false)
                sections["appearance_outline"] = upgraded
                changed = true
            } else {
                var filled = false
                OUTLINE_KEYS.forEach { key ->
                    if (!upgraded.has(key)) {
                        prefs.all[storageKey(key)]?.let { current ->
                            upgraded.put(key, current)
                            filled = true
                        }
                    }
                }
                if (filled) {
                    sections["appearance_outline"] = upgraded
                    changed = true
                }
            }
        }

        return if (changed) preset.copy(sections = sections) else preset
    }

    private fun readSnapshot(prefs: SharedPreferences): LiquidGlassSnapshot {
        val entries = prefs.all
        fun value(key: String): Any? = entries[storageKey(key)]
        val states = STATE_NAMES.map { state ->
            val raw = value("pref_island_material_${state}_config") as? String
            LiquidGlassStateSnapshot(
                material = raw?.let { JSONObject(it).toFieldMap() } ?: emptyMap(),
                blurEnabled = value("pref_island_blur_${state}_enabled") as? Boolean,
                blurRadius = (value("pref_island_blur_${state}_radius") as? Number)?.toLong(),
                blurColor = value("pref_island_blur_${state}_color") as? String,
            )
        }
        return LiquidGlassSnapshot(
            states = states,
            smallFollowBig = value("pref_island_material_small_follow_big") as? Boolean,
            expandFollowBig = value("pref_island_material_expand_follow_big") as? Boolean,
            outline = OUTLINE_KEYS.associateWith { value(it) },
        )
    }

    /** 只改四个可读性字段，其余字段（含 syncHyperLight）原样保留。 */
    private fun upgradeMaterialJson(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return runCatching {
            JSONObject(raw).apply {
                put("blur", LiquidGlassDefaults.NEW_BLUR)
                put("softDarker", LiquidGlassDefaults.NEW_SOFT_DARKER)
                put("blendColor", LiquidGlassDefaults.NEW_BLEND_COLOR)
                put("blendOpacity", LiquidGlassDefaults.DEFAULT_BLEND_OPACITY)
            }.toString()
        }.getOrNull()
    }

    private fun upgradeOldDrafts(context: Context): Boolean {
        val drafts = context.getSharedPreferences(DRAFTS_PREFS_NAME, Context.MODE_PRIVATE)
        val editor = drafts.edit()
        var dirty = false
        STATE_NAMES.forEach { state ->
            val key = "${state}_soft_glass"
            val raw = drafts.getString(key, null) ?: return@forEach
            val material = runCatching { JSONObject(raw) }.getOrNull() ?: return@forEach
            if (LiquidGlassDefaults.isOldLiquidGlassMaterial(material.toFieldMap())) {
                upgradeMaterialJson(raw)?.let {
                    editor.putString(key, it)
                    dirty = true
                }
            }
        }
        if (!dirty) return true
        return runCatching { editor.commit() }.getOrDefault(false)
    }

    private fun currentSoftDarker(prefs: SharedPreferences, state: String): Double? {
        val raw = prefs.getString(storageKey("pref_island_material_${state}_config"), null)
            ?: return null
        val material = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (!material.has("softDarker")) return null
        return material.optDouble("softDarker").takeIf { !it.isNaN() }
    }

    private fun JSONObject.toFieldMap(): Map<String, Any?> {
        val result = LinkedHashMap<String, Any?>()
        keys().forEach { key ->
            val value = opt(key)
            result[key] = if (value == JSONObject.NULL) null else value
        }
        return result
    }

    private fun storageKey(key: String): String = FLUTTER_PREFIX + key
}
