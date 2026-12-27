package io.github.hyperisland.xposed

import io.github.hyperisland.data.ConfigStorageSchema
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import io.github.hyperisland.data.RemotePrefsRouting
import io.github.libxposed.api.XposedModule
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * 基于 RemotePreferences 的配置管理器。RemotePreferences 打开时会初始化整组数据，
 * 所以配置被拆为一个小 core 组和多个 shard，避免单次 Binder 事务超过缓冲区。
 */
object ConfigManager {

    private const val TAG = "HyperIsland[ConfigManager]"

    @Volatile private var corePrefs: SharedPreferences? = null
    @Volatile private var initialized = false
    @Volatile private var module: XposedModule? = null

    private val shardPrefs = AtomicReferenceArray<SharedPreferences>(RemotePrefsRouting.SHARD_COUNT)

    /** 分片加载失败的退避记录，避免每次读配置都去撞一次 Binder。 */
    private val shardFailureAt = LongArray(RemotePrefsRouting.SHARD_COUNT)
    private val shardFailureCount = IntArray(RemotePrefsRouting.SHARD_COUNT)

    @Volatile private var initAttempt = 0
    @Volatile private var permanentFailure = false
    @Volatile private var unlockReceiverRegistered = false
    private var retryFuture: ScheduledFuture<*>? = null
    private val retryExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "HyperIsland-ConfigRetry").apply { isDaemon = true }
    }
    private val appConfigCache = ConcurrentHashMap<String, CachedAppConfig>()

    @Volatile private var appPackagesCache = AppPackagesCache("", emptyList())

    private val changeListeners = mutableListOf<() -> Unit>()
    private val matchingChangeListeners = mutableListOf<Pair<(String) -> Boolean, () -> Unit>>()
    private val keyedChangeListeners = mutableMapOf<String, MutableList<() -> Unit>>()

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        module?.log { "$TAG: prefs changed: key=$key" }
        invalidateCaches(key)
        notifyListeners(key)
    }

    /**
     * 初始化：直接通过 [XposedModule.getRemotePreferences] 同步获取远程 SharedPreferences。
     * 成功后幂等；失败（框架服务未就绪、Direct Boot 期间 CE 存储未解锁等）按
     * [ConfigRetryPolicy] 指数退避重试，USER_UNLOCKED 时也会立即重载。
     * 此前失败即永久标记已初始化，进程不重启就永远读不到配置。
     */
    @Synchronized
    fun init(module: XposedModule) {
        this.module = module
        if (initialized || permanentFailure) return
        // 已有退避重试在排队时不重复尝试（启动期每个 Hook 都会调 init）。
        if (retryFuture?.isDone == false) return
        if (tryLoadCoreLocked(module)) {
            initAttempt = 0
            retryFuture?.cancel(false)
            retryFuture = null
            notifyListeners()
        } else if (!permanentFailure) {
            scheduleRetryLocked(module)
        }
    }

    /** 尝试加载 core 组；调用方须持有 this 锁。成功返回 true。 */
    private fun tryLoadCoreLocked(module: XposedModule): Boolean {
        return try {
            val p = module.getRemotePreferences(RemotePrefsRouting.CORE_NAME)
            p.registerOnSharedPreferenceChangeListener(prefsListener)
            corePrefs = p
            initialized = true
            keyedChangeListeners.keys.forEach { prefsForKey(it.removePrefix(RemotePrefsRouting.KEY_PREFIX)) }
            module.log { "$TAG: remote prefs '${RemotePrefsRouting.CORE_NAME}' loaded" }
            true
        } catch (e: UnsupportedOperationException) {
            // 内嵌框架没有 RemotePreferences，重试也不会变好。
            module.logWarn("$TAG: init failed: embedded framework, remote prefs unavailable")
            permanentFailure = true
            false
        } catch (e: Throwable) {
            module.logError("$TAG: init failed (attempt $initAttempt): ${e.message}")
            false
        }
    }

    private fun scheduleRetryLocked(module: XposedModule) {
        if (!ConfigRetryPolicy.shouldRetry(initAttempt)) {
            module.logWarn("$TAG: init retries exhausted, waiting for USER_UNLOCKED")
            return
        }
        if (retryFuture?.isDone == false) return
        val delay = ConfigRetryPolicy.delayMs(initAttempt)
        initAttempt++
        retryFuture = retryExecutor.schedule(
            {
                synchronized(this) {
                    retryFuture = null
                    if (!initialized && !permanentFailure) {
                        if (tryLoadCoreLocked(module)) {
                            initAttempt = 0
                            notifyListeners()
                        } else if (!permanentFailure) {
                            scheduleRetryLocked(module)
                        }
                    }
                }
            },
            delay,
            TimeUnit.MILLISECONDS,
        )
    }

    /**
     * 注册 USER_UNLOCKED 监听（幂等）：解锁后 CE 存储可用，
     * 立即重载 core 与分片并通知监听者，覆盖 Direct Boot 期间读到空配置的情况。
     * ACTION_USER_UNLOCKED 只发给动态注册的接收器。
     */
    fun registerUserUnlockedReceiver(context: Context) {
        synchronized(this) {
            if (unlockReceiverRegistered) return
            unlockReceiverRegistered = true
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_USER_UNLOCKED) reloadAfterUnlock()
            }
        }
        runCatching {
            val appContext = context.applicationContext ?: context
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                appContext.registerReceiver(
                    receiver,
                    IntentFilter(Intent.ACTION_USER_UNLOCKED),
                    Context.RECEIVER_NOT_EXPORTED,
                )
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(receiver, IntentFilter(Intent.ACTION_USER_UNLOCKED))
            }
        }.onFailure {
            synchronized(this) { unlockReceiverRegistered = false }
            module?.logWarn("$TAG: USER_UNLOCKED receiver failed: ${it.message}")
        }
    }

    /** 解锁后重载：清掉可能为空的分片缓存，重新拉 core，并通知全部监听者。 */
    @Synchronized
    fun reloadAfterUnlock() {
        val m = module ?: return
        if (permanentFailure) return
        retryFuture?.cancel(false)
        retryFuture = null
        initAttempt = 0
        for (index in 0 until RemotePrefsRouting.SHARD_COUNT) {
            shardPrefs.set(index, null)
            shardFailureAt[index] = 0L
            shardFailureCount[index] = 0
        }
        appConfigCache.clear()
        appPackagesCache = AppPackagesCache("", emptyList())
        val oldCore = corePrefs
        initialized = false
        corePrefs = null
        if (tryLoadCoreLocked(m)) {
            if (oldCore != null && oldCore !== corePrefs) {
                runCatching { oldCore.unregisterOnSharedPreferenceChangeListener(prefsListener) }
            }
            notifyListeners()
        } else {
            // 重载失败先恢复旧 core，避免配置从「可能过期」变成「完全没有」。
            corePrefs = oldCore
            initialized = oldCore != null
            if (!permanentFailure) scheduleRetryLocked(m)
        }
    }

    /** 注册配置变化回调，Prefs 每次变更后触发（调用方负责只注册一次）。 */
    @Synchronized
    fun addChangeListener(listener: () -> Unit) {
        changeListeners += listener
    }

    @Synchronized
    fun addChangeListener(key: String, listener: () -> Unit) {
        keyedChangeListeners.getOrPut(fk(key), ::mutableListOf).add(listener)
        prefsForKey(key)
    }

    /** Observe matching keys in groups already used by the feature. */
    @Synchronized
    fun addChangeListenerMatching(matches: (String) -> Boolean, listener: () -> Unit) {
        matchingChangeListeners += matches to listener
    }

    // ── 类型化读取 ──────────────────────────────────────────────────────────────

    fun getBoolean(key: String, default: Boolean): Boolean =
        try {
            when (val value = appConfigValue(key)) {
                AppConfigMissing -> default
                null -> prefsForKey(key)?.getBoolean(fk(key), default) ?: default
                is Boolean -> value
                is String -> value.equals("true", ignoreCase = true)
                else -> default
            }
        }
        catch (_: ClassCastException) { default }

    fun getString(key: String, default: String = ""): String =
        try {
            val value = when (val stored = appConfigValue(key)) {
                AppConfigMissing -> default
                null -> prefsForKey(key)?.getString(fk(key), default) ?: default
                else -> stored.toString()
            }
            if (key.startsWith(ConfigStorageSchema.CHANNEL_TEMPLATE_PREFIX)) {
                ConfigStorageSchema.channelTemplate(value)
            } else value
        }
        catch (_: ClassCastException) { default }

    /**
     * Flutter 的 int 在 Android SharedPreferences 中以 Long 存储，
     * 优先用 getLong 读取再转换，若类型不符再尝试 getInt。
     */
    fun getInt(key: String, default: Int): Int =
        try {
            when (val value = appConfigValue(key)) {
                AppConfigMissing -> default
                null -> prefsForKey(key)?.getLong(fk(key), default.toLong())?.toInt() ?: default
                is Number -> value.toInt()
                is String -> value.toIntOrNull() ?: default
                else -> default
            }
        }
        catch (_: ClassCastException) {
            try { prefsForKey(key)?.getInt(fk(key), default) ?: default }
            catch (_: ClassCastException) { default }
        }

    /**
     * Flutter 的 double 在 Android SharedPreferences 中以特定前缀 + 明文值存储，
     * 格式为 "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBEb3VibGUu" + value。
     * 直接截取前缀后的字符串即可获取实际 double 值。
     */
    fun getDouble(key: String, default: Double): Double =
        numericValue(key)?.toDouble() ?: default

    fun getFloat(key: String, default: Float): Float =
        numericValue(key)?.toFloat() ?: default

    private fun numericValue(key: String): Number? {
        val value = appConfigValue(key) ?: try {
            val prefs = prefsForKey(key)
            try {
                prefs?.getString(fk(key), null)
            } catch (_: ClassCastException) {
                try {
                    prefs?.getLong(fk(key), 0L)
                } catch (_: ClassCastException) {
                    try {
                        prefs?.getInt(fk(key), 0)
                    } catch (_: ClassCastException) {
                        prefs?.getFloat(fk(key), Float.NaN)
                    }
                }
            }
        } catch (_: ClassCastException) {
            null
        }
        return when (value) {
            is Number -> value
            is String -> ConfigStorageSchema.decodeDouble(value)
            else -> null
        }
    }

    fun contains(key: String): Boolean = when (appConfigValue(key)) {
        AppConfigMissing -> false
        null -> prefsForKey(key)?.contains(fk(key)) ?: false
        else -> true
    }

    fun isDebugLogEnabled(): Boolean = getBoolean("pref_debug_log", false)

    /** 调试模式总开关：关闭时调试类 Hook 一个都不注册。 */
    fun isDebugModeEnabled(): Boolean = getBoolean("pref_debug_mode", false)

    /**
     * 「Hook 管理」里被强制停用的 Hook 简单类名集合（逗号分隔的单个字符串）。
     * 总开关关闭时由调用方忽略本集合，这里不重复判断。
     */
    fun disabledDebugHooks(): Set<String> =
        getString("pref_debug_disabled_hooks", "")
            .split(',')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    fun isDebugHookDisabled(name: String): Boolean =
        name.isNotEmpty() && name in disabledDebugHooks()

    /** 供同进程内其他组件（如 template）获取 module 引用以写日志。 */
    fun module(): XposedModule? = module

    // ── 内部实现 ────────────────────────────────────────────────────────────────

    private fun fk(key: String) = "${RemotePrefsRouting.KEY_PREFIX}$key"

    private fun appConfigValue(key: String): Any? {
        parseAppField(key, toastFields)?.let { field ->
            val config = appConfigJson(field.pkg) ?: return null
            return config.optJSONObject("toast")?.opt(field.name)?.takeUnless { it == JSONObject.NULL }
                ?: AppConfigMissing
        }
        parseAppField(key, notificationFields)?.let { field ->
            val config = appConfigJson(field.pkg) ?: return null
            return config.optJSONObject("notification")?.opt(field.name)?.takeUnless { it == JSONObject.NULL }
                ?: AppConfigMissing
        }
        if (key.startsWith("pref_channels_")) {
            val pkg = key.removePrefix("pref_channels_")
            val config = appConfigJson(pkg) ?: return null
            val enabled = config.optJSONObject("channels")?.optJSONArray("enabled")
                ?: return AppConfigMissing
            return (0 until enabled.length()).joinToString(",") { enabled.optString(it) }
        }
        parseChannelField(key)?.let { field ->
            val config = appConfigJson(field.pkg) ?: return null
            val settings = config.optJSONObject("channels")
                ?.optJSONObject("settings")
                ?.optJSONObject(field.channelId)
                ?: return AppConfigMissing
            return settings.opt(field.name)?.takeUnless { it == JSONObject.NULL } ?: AppConfigMissing
        }
        return null
    }

    private fun appConfigJson(pkg: String): JSONObject? {
        val prefKey = "pref_app_config_$pkg"
        val raw = try {
            prefsForKey(prefKey)?.getString(fk(prefKey), null)
        } catch (_: Throwable) {
            null
        } ?: run {
            appConfigCache.remove(pkg)
            return null
        }
        appConfigCache[pkg]?.takeIf { it.raw == raw }?.let { return it.json }
        return try {
            JSONObject(raw).also { appConfigCache[pkg] = CachedAppConfig(raw, it) }
        } catch (_: Throwable) {
            appConfigCache.remove(pkg)
            null
        }
    }

    private fun parseAppField(key: String, fields: List<Pair<String, String>>): AppField? {
        for ((prefix, name) in fields) {
            if (key.startsWith(prefix)) return AppField(key.removePrefix(prefix), name)
        }
        return null
    }

    private fun parseChannelField(key: String): ChannelField? {
        for ((prefix, name) in channelFields) {
            if (!key.startsWith(prefix)) continue
            val rest = key.removePrefix(prefix)
            val pkg = appPackages().firstOrNull { rest == it || rest.startsWith("${it}_") }
                ?: continue
            if (rest.length <= pkg.length + 1) continue
            return ChannelField(pkg, rest.substring(pkg.length + 1), name)
        }
        return null
    }

    private fun appPackages(): List<String> {
        val csv = try { prefsForKey("pref_generic_whitelist")?.getString(fk("pref_generic_whitelist"), "") }
        catch (_: Throwable) { "" }
        val normalized = csv.orEmpty()
        appPackagesCache.takeIf { it.raw == normalized }?.let { return it.packages }
        return normalized.split(',')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedByDescending { it.length }
            .toList()
            .also { appPackagesCache = AppPackagesCache(normalized, it) }
    }

    private fun invalidateCaches(key: String?) {
        if (key == null) {
            appConfigCache.clear()
            appPackagesCache = AppPackagesCache("", emptyList())
            return
        }
        val rawKey = key.removePrefix(RemotePrefsRouting.KEY_PREFIX)
        if (rawKey.startsWith("pref_app_config_")) {
            appConfigCache.remove(rawKey.removePrefix("pref_app_config_"))
        }
        if (rawKey == "pref_generic_whitelist") {
            appPackagesCache = AppPackagesCache("", emptyList())
        }
    }

    private fun prefsForKey(key: String): SharedPreferences? {
        val index = RemotePrefsRouting.shardIndexForKey(key) ?: return corePrefs
        shardPrefs.get(index)?.let { return it }
        val m = module ?: return null
        return synchronized(this) {
            shardPrefs.get(index)?.let { return@synchronized it }
            // 失败退避：退避窗口内直接返回 null（读默认值），不反复撞 Binder。
            val failures = shardFailureCount[index]
            if (failures > 0 && ConfigRetryPolicy.shouldRetry(failures - 1)) {
                val waitUntil = shardFailureAt[index] +
                    ConfigRetryPolicy.delayMs(failures - 1)
                if (System.currentTimeMillis() < waitUntil) return@synchronized null
            }
            try {
                val name = RemotePrefsRouting.shardName(index)
                m.getRemotePreferences(name).also { prefs ->
                    prefs.registerOnSharedPreferenceChangeListener(prefsListener)
                    shardPrefs.set(index, prefs)
                    shardFailureCount[index] = 0
                    shardFailureAt[index] = 0L
                    m.log { "$TAG: remote prefs '$name' loaded" }
                }
            } catch (e: Throwable) {
                shardFailureCount[index] = failures + 1
                shardFailureAt[index] = System.currentTimeMillis()
                m.logError("$TAG: shard $index load failed: ${e.message}")
                null
            }
        }
    }

    private fun notifyListeners(key: String? = null) {
        val listeners = synchronized(this) {
            val rawKey = key?.removePrefix(RemotePrefsRouting.KEY_PREFIX)
            val matching = matchingChangeListeners.mapNotNull { (matches, listener) ->
                listener.takeIf { rawKey == null || matches(rawKey) }
            }
            changeListeners + matching + if (key == null) keyedChangeListeners.values.flatten()
            else keyedChangeListeners[key].orEmpty()
        }
        listeners.forEach { runCatching { it() } }
    }

    private data class AppField(val pkg: String, val name: String)
    private data class ChannelField(val pkg: String, val channelId: String, val name: String)
    private data class CachedAppConfig(val raw: String, val json: JSONObject)
    private data class AppPackagesCache(val raw: String, val packages: List<String>)
    private object AppConfigMissing

    private val toastFields = sortedFields(ConfigStorageSchema.toastFields)
    private val notificationFields = sortedFields(ConfigStorageSchema.notificationFields)
    private val channelFields = sortedFields(ConfigStorageSchema.channelFields)

    private fun sortedFields(fields: Map<String, ConfigStorageSchema.LegacyField>): List<Pair<String, String>> =
        fields.entries.sortedByDescending { it.value.prefix.length }.map { it.value.prefix to it.key }
}
