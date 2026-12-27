package io.github.hyperisland.xposed.hook.SystemUI.extensions

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Icon
import android.net.TrafficStats
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.diagnostics.profiledHook
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.islanddispatch.IslandDispatcher
import io.github.hyperisland.xposed.islanddispatch.definition.IslandRequest
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.io.File
import java.lang.reflect.Proxy
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * 热点岛自定义：
 * - 监听系统标准热点状态广播（android.net.wifi.WIFI_AP_STATE_CHANGED），并通过 WifiManager 真实状态二次核验；
 * - 连接设备数优先通过 WifiManager.registerSoftApCallback 监听实时回调，不可用时回退 getSoftApStations() 或 "--"；
 * - 网速与会话流量优先读取热点共享接口（ap0 / swlan0 / wlan1 / softap0，经 /proc/net/dev 或接口级 TrafficStats），
 *   不可读时安全降级为 "--"，避免用整机流量误导；
 * - 支持无设备连接显示开关、图标颜色与左右内容自定义（设备数 / 网速 / 流量）。
 */
object HotspotIslandHook : BaseHook() {

    private const val TAG = "HyperIsland[HotspotIsland]"
    private const val ACTION_WIFI_AP_STATE_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"
    private const val EXTRA_WIFI_AP_STATE = "wifi_state"
    private const val WIFI_AP_STATE_ENABLED = 13
    private const val HOTSPOT_NOTIF_ID = 0x48535054
    private const val UPDATE_INTERVAL_MS = 2_000L
    private const val PROC_NET_DEV_PATH = "/proc/net/dev"

    const val KEY_ENABLED = "pref_hotspot_island"
    const val KEY_SHOW_WHEN_EMPTY = "pref_hotspot_show_when_empty"
    const val KEY_LEFT_MODE = "pref_hotspot_left_mode"
    const val KEY_RIGHT_MODE = "pref_hotspot_right_mode"
    const val KEY_ICON_COLOR = "pref_hotspot_icon_color"

    private const val MODE_CLIENTS = "clients"
    private const val MODE_SPEED = "speed"
    private const val MODE_TRAFFIC = "traffic"
    private const val MODE_NONE = "none"
    private const val DEFAULT_ICON_COLOR = "#34C759"
    private const val CLIENT_COUNT_UNKNOWN = -1

    private val mainHandler = Handler(Looper.getMainLooper())
    private val mainExecutor = Executor { command -> mainHandler.post(command) }
    private val ioExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "HyperIsland-HotspotIO").apply { isDaemon = true }
    }

    @Volatile private var registered = false
    @Volatile private var appContext: Context? = null
    @Volatile private var cachedModule: XposedModule? = null
    @Volatile private var hotspotActive = false
    @Volatile private var screenInteractive = true
    @Volatile private var pausedByScreenOff = false
    @Volatile private var sampleInFlight = false
    @Volatile private var posted = false
    @Volatile private var sessionStartBytes: Long? = null
    @Volatile private var lastSampleBytes: Long? = null
    @Volatile private var lastSampleTimeMs = 0L
    @Volatile private var lastSpeedBps: Long? = null
    @Volatile private var lastPostedSignature: String? = null
    @Volatile private var cachedIconColor = ""
    @Volatile private var cachedIcon: Icon? = null

    @Volatile private var softApCallbackProxy: Any? = null
    @Volatile private var softApCallbackInterface: Class<*>? = null
    private val clientCountTracker = HotspotClientCountTracker()

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!hotspotActive || !isFeatureEnabled()) {
                cancelIsland()
                return
            }
            if (!HotspotPollingPolicy.shouldPoll(isFeatureEnabled(), hotspotActive, screenInteractive)) {
                return
            }
            val ctx = appContext ?: return
            scheduleAsyncSample(ctx)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenInteractive = false
                    pausedByScreenOff = true
                    stopPolling()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenInteractive = true
                    if (HotspotPollingPolicy.shouldPoll(isFeatureEnabled(), hotspotActive, screenInteractive)) {
                        startPolling()
                    }
                }
            }
        }
    }

    private val apReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ACTION_WIFI_AP_STATE_CHANGED) return
            val state = intent.getIntExtra(EXTRA_WIFI_AP_STATE, -1)
            val broadcastActive = state == WIFI_AP_STATE_ENABLED
            val verifyCtx = context?.applicationContext ?: appContext
            val verifiedActive = verifyCtx?.let(::queryWifiApActiveOrNull)
            // 二次核验 WifiManager 真实状态，防止其他应用伪造广播；接口不可用时安全回退到广播状态
            val active = verifiedActive ?: broadcastActive
            if (active && !hotspotActive) {
                hotspotActive = true
                resetTrafficBaselineAsync()
                if (isFeatureEnabled()) {
                    verifyCtx?.let(::registerSoftApCallback)
                    if (screenInteractive) {
                        startPolling()
                    }
                }
            } else if (!active && hotspotActive) {
                hotspotActive = false
                pausedByScreenOff = false
                lastPostedSignature = null
                unregisterSoftApCallback()
                clearTrafficState()
                stopPolling()
                cancelIsland()
            }
        }
    }

    override fun getTag() = TAG

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        if (param.packageName != "com.android.systemui") return
        cachedModule = module
        hookApplicationOnCreate(module, param.defaultClassLoader)
        mainHandler.post { ensureRegistered() }
    }

    private fun hookApplicationOnCreate(module: XposedModule, classLoader: ClassLoader) {
        runCatching {
            val method = classLoader.loadClass("android.app.Application").getDeclaredMethod("onCreate")
            module.profiledHook("HotspotIslandHook", method).intercept { chain ->
                val result = chain.proceed()
                (chain.thisObject as? Context)?.let { ctx ->
                    mainHandler.post { ensureRegistered(ctx) }
                }
                result
            }
        }.onFailure { error ->
            logError(module, "failed to hook Application.onCreate: ${error.message}")
        }
    }

    override fun onConfigChanged() {
        mainHandler.post {
            if (!isFeatureEnabled()) {
                lastPostedSignature = null
                unregisterSoftApCallback()
                stopPolling()
                cancelIsland()
                return@post
            }
            ensureRegistered()
            val ctx = appContext
            if (ctx != null) {
                hotspotActive = queryWifiApActiveOrNull(ctx) ?: hotspotActive
                screenInteractive = queryScreenInteractive(ctx)
            }
            if (hotspotActive) {
                ctx?.let(::registerSoftApCallback)
                if (lastSampleTimeMs == 0L) {
                    resetTrafficBaselineAsync()
                }
                if (screenInteractive) {
                    startPolling()
                }
            }
        }
    }

    private fun isFeatureEnabled(): Boolean = ConfigManager.getBoolean(KEY_ENABLED, false)

    @SuppressLint("PrivateApi")
    private fun resolveContext(): Context? {
        appContext?.let { return it }
        val resolved = runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            atClass.getMethod("currentApplication").invoke(null) as? Context
        }.getOrNull()?.applicationContext
        if (resolved != null) appContext = resolved
        return resolved
    }

    private fun ensureRegistered(providedContext: Context? = null) {
        if (providedContext != null && appContext == null) {
            appContext = providedContext.applicationContext ?: providedContext
        }
        val ctx = resolveContext() ?: return
        cachedModule?.let { module ->
            try {
                IslandDispatcher.register(ctx, module)
            } catch (_: Throwable) {
            }
        }
        if (registered) return
        runCatching {
            screenInteractive = queryScreenInteractive(ctx)
            ctx.registerReceiver(apReceiver, IntentFilter(ACTION_WIFI_AP_STATE_CHANGED), Context.RECEIVER_EXPORTED)
            val screenFilter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            }
            ctx.registerReceiver(screenReceiver, screenFilter, Context.RECEIVER_EXPORTED)
            registered = true
            hotspotActive = queryWifiApActiveOrNull(ctx) == true
            if (hotspotActive && isFeatureEnabled()) {
                registerSoftApCallback(ctx)
                resetTrafficBaselineAsync()
                if (screenInteractive) {
                    startPolling()
                }
            }
        }.onFailure {
            cachedModule?.let { m -> logError(m, "register hotspot receiver failed: ${it.message}") }
        }
    }

    private fun registerSoftApCallback(ctx: Context) {
        if (softApCallbackProxy != null) return
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        try {
            val callbackIface = Class.forName("android.net.wifi.WifiManager\$SoftApCallback")
            if (!callbackIface.isInterface) return
            val proxy = Proxy.newProxyInstance(
                callbackIface.classLoader,
                arrayOf(callbackIface),
            ) { instance, method, args ->
                when (method.name) {
                    "onConnectedClientsChanged" -> {
                        when {
                            args != null && args.size == 1 && args[0] is Collection<*> -> {
                                clientCountTracker.onAggregateClients((args[0] as Collection<*>).size)
                            }
                            args != null && args.size >= 2 && args[1] is Collection<*> -> {
                                val instanceKey = resolveSoftApInstanceKey(args[0])
                                clientCountTracker.onInstanceClients(
                                    instanceKey,
                                    (args[1] as Collection<*>).size,
                                )
                            }
                            else -> {
                                val clients = args?.firstOrNull { it is Collection<*> } as? Collection<*>
                                if (clients != null) {
                                    clientCountTracker.onAggregateClients(clients.size)
                                }
                            }
                        }
                        null
                    }
                    "onStateChanged" -> {
                        val state = args?.firstOrNull() as? Int
                        if (state != null && state != WIFI_AP_STATE_ENABLED) {
                            clientCountTracker.reset()
                        }
                        null
                    }
                    "equals" -> instance === args?.getOrNull(0)
                    "hashCode" -> System.identityHashCode(instance)
                    "toString" -> "HyperIslandSoftApCallback"
                    else -> null
                }
            }
            val registeredWithExecutor = try {
                val m = wm.javaClass.getMethod("registerSoftApCallback", Executor::class.java, callbackIface)
                m.invoke(wm, mainExecutor, proxy)
                true
            } catch (_: NoSuchMethodException) {
                false
            }
            if (!registeredWithExecutor) {
                val m = wm.javaClass.getMethod("registerSoftApCallback", callbackIface, Handler::class.java)
                m.invoke(wm, proxy, mainHandler)
            }
            softApCallbackInterface = callbackIface
            softApCallbackProxy = proxy
        } catch (_: Throwable) {
            softApCallbackInterface = null
            softApCallbackProxy = null
        }
    }

    private fun resolveSoftApInstanceKey(softApInfo: Any?): String {
        if (softApInfo == null) return "default"
        val id = runCatching {
            softApInfo.javaClass.getMethod("getApInstanceIdentifier").invoke(softApInfo) as? String
        }.getOrNull()
        if (!id.isNullOrBlank()) return id
        return softApInfo.toString().ifBlank { "default" }
    }

    private fun unregisterSoftApCallback() {
        val proxy = softApCallbackProxy
        val iface = softApCallbackInterface
        softApCallbackProxy = null
        softApCallbackInterface = null
        clientCountTracker.reset()
        if (proxy == null || iface == null) return
        val ctx = appContext ?: return
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
        try {
            wm.javaClass.getMethod("unregisterSoftApCallback", iface).invoke(wm, proxy)
        } catch (_: Throwable) {
        }
    }

    private fun clearTrafficState() {
        sessionStartBytes = null
        lastSampleBytes = null
        lastSampleTimeMs = 0L
        lastSpeedBps = null
    }

    private fun resetTrafficBaselineAsync() {
        clearTrafficState()
        pausedByScreenOff = false
        ioExecutor.execute {
            val total = readHotspotTotalBytes()
            val now = if (total != null) System.currentTimeMillis() else 0L
            mainHandler.post {
                if (hotspotActive && sessionStartBytes == null && total != null) {
                    sessionStartBytes = total
                    lastSampleBytes = total
                    lastSampleTimeMs = now
                    lastSpeedBps = null
                }
            }
        }
    }

    private fun startPolling() {
        if (!HotspotPollingPolicy.shouldPoll(isFeatureEnabled(), hotspotActive, screenInteractive)) return
        mainHandler.removeCallbacks(pollRunnable)
        mainHandler.post(pollRunnable)
    }

    private fun stopPolling() {
        mainHandler.removeCallbacks(pollRunnable)
    }

    private fun scheduleAsyncSample(ctx: Context) {
        if (sampleInFlight) return
        sampleInFlight = true
        ioExecutor.execute {
            val clients = queryConnectedClientCount(ctx)
            val total = readHotspotTotalBytes()
            val sampledAtMs = System.currentTimeMillis()
            mainHandler.post {
                sampleInFlight = false
                applySampleOnMain(ctx, clients, total, sampledAtMs)
                if (HotspotPollingPolicy.shouldPoll(isFeatureEnabled(), hotspotActive, screenInteractive)) {
                    mainHandler.removeCallbacks(pollRunnable)
                    mainHandler.postDelayed(pollRunnable, UPDATE_INTERVAL_MS)
                }
            }
        }
    }

    private fun applySampleOnMain(
        ctx: Context,
        clients: Int,
        total: Long?,
        now: Long,
    ) {
        if (!isFeatureEnabled() || !hotspotActive) {
            cancelIsland()
            return
        }
        val showWhenEmpty = ConfigManager.getBoolean(KEY_SHOW_WHEN_EMPTY, true)
        // 仅在确认为 0 台连接且关闭「无设备显示」时隐藏；反射/回调不可用返回未知(-1)时不误隐藏
        if (clients == 0 && !showWhenEmpty) {
            cancelIsland()
            return
        }

        val speedBps: Long?
        val sessionBytes: Long?
        if (total != null) {
            val prev = lastSampleBytes
            val start = sessionStartBytes
            if (prev == null || start == null || lastSampleTimeMs <= 0L) {
                sessionStartBytes = total
                lastSampleBytes = total
                lastSampleTimeMs = now
                lastSpeedBps = 0L
                pausedByScreenOff = false
                speedBps = 0L
                sessionBytes = 0L
            } else if (pausedByScreenOff) {
                // 息屏恢复首帧：保留会话累计流量，重新锚定瞬时网速采样起点，避免把整段息屏时长平均进去
                pausedByScreenOff = false
                lastSampleBytes = total
                lastSampleTimeMs = now
                lastSpeedBps = 0L
                speedBps = 0L
                sessionBytes = (total - start).coerceAtLeast(0L)
            } else {
                val elapsedMs = (now - lastSampleTimeMs).coerceAtLeast(0L)
                val deltaBytes = (total - prev).coerceAtLeast(0L)
                speedBps = HotspotTrafficParser.computeSpeedBps(deltaBytes, elapsedMs, lastSpeedBps)
                sessionBytes = (total - start).coerceAtLeast(0L)
                if (elapsedMs >= HotspotTrafficParser.MIN_SPEED_SAMPLE_INTERVAL_MS) {
                    lastSpeedBps = speedBps
                    lastSampleBytes = total
                    lastSampleTimeMs = now
                }
            }
        } else {
            pausedByScreenOff = false
            speedBps = null
            sessionBytes = null
        }

        val leftMode = ConfigManager.getString(KEY_LEFT_MODE, MODE_CLIENTS)
        val rightMode = ConfigManager.getString(KEY_RIGHT_MODE, MODE_SPEED)
        val leftText = formatField(leftMode, clients, speedBps, sessionBytes)
        val rightText = formatField(rightMode, clients, speedBps, sessionBytes)
        val iconColor = ConfigManager.getString(KEY_ICON_COLOR, DEFAULT_ICON_COLOR).ifBlank { DEFAULT_ICON_COLOR }
        val signature = HotspotTrafficParser.buildSignature(
            hotspotActive = hotspotActive,
            leftMode = leftMode,
            rightMode = rightMode,
            leftText = leftText,
            rightText = rightText,
            iconColor = iconColor,
            showWhenEmpty = showWhenEmpty,
        )
        if (posted && signature == lastPostedSignature) return

        val request = IslandRequest(
            title = leftText.ifBlank { " " },
            content = rightText,
            icon = hotspotIcon(iconColor),
            notifId = HOTSPOT_NOTIF_ID,
            timeoutSecs = Int.MAX_VALUE,
            firstFloat = false,
            enableFloat = false,
            showNotification = false,
            islandOnly = true,
            isOngoing = true,
            showIslandIcon = true,
            preserveStatusBarSmallIcon = false,
            updatable = true,
            clearBeforePost = !posted,
            sourcePackage = "io.github.hyperisland",
            sourceChannelId = "hotspot_island",
            notificationOnlyAlertOnce = true,
            notificationSilent = true,
        )
        runCatching {
            IslandDispatcher.post(ctx, request)
            posted = true
            lastPostedSignature = signature
        }.onFailure {
            cachedModule?.let { m -> logError(m, "post hotspot island failed: ${it.message}") }
        }
    }

    private fun cancelIsland() {
        lastPostedSignature = null
        if (!posted) return
        val ctx = appContext ?: return
        try { IslandDispatcher.cancel(ctx, HOTSPOT_NOTIF_ID) } catch (_: Throwable) {}
        posted = false
    }

    private fun formatClients(clients: Int): String =
        if (clients < 0) "--" else "$clients"

    private fun formatField(mode: String, clients: Int, speedBps: Long?, sessionBytes: Long?): String = when (mode) {
        MODE_CLIENTS -> formatClients(clients)
        MODE_SPEED -> HotspotTrafficParser.formatSpeed(speedBps)
        MODE_TRAFFIC -> HotspotTrafficParser.formatBytes(sessionBytes)
        MODE_NONE -> ""
        else -> formatClients(clients)
    }

    /**
     * 读取热点共享接口累计收发字节数：
     * 1. 优先解析 /proc/net/dev 中已知热点接口（ap0 / swlan0 / wlan1 / softap0 等）；
     * 2. 不可读时尝试通过 TrafficStats 接口级方法反射读取同一组热点接口；
     * 3. 两者均不可用时返回 null，由格式化层安全降级为 "--"，不以整机流量替代。
     */
    private fun readHotspotTotalBytes(): Long? {
        val fromProc = runCatching {
            val file = File(PROC_NET_DEV_PATH)
            if (file.canRead()) {
                file.bufferedReader().useLines { lines ->
                    HotspotTrafficParser.parseHotspotTotalBytes(lines)
                }
            } else {
                null
            }
        }.getOrNull()
        if (fromProc != null) return fromProc

        return runCatching {
            val rxMethod = TrafficStats::class.java.getMethod("getRxBytes", String::class.java)
            val txMethod = TrafficStats::class.java.getMethod("getTxBytes", String::class.java)
            var fallbackZero: Long? = null
            for (iface in HotspotTrafficParser.PREFERRED_INTERFACES) {
                val rx = (rxMethod.invoke(null, iface) as? Long) ?: -1L
                val tx = (txMethod.invoke(null, iface) as? Long) ?: -1L
                if (rx >= 0L && tx >= 0L) {
                    val sum = rx + tx
                    if (sum > 0L) return@runCatching sum
                    if (fallbackZero == null) fallbackZero = sum
                }
            }
            fallbackZero
        }.getOrNull()
    }

    private fun queryScreenInteractive(ctx: Context): Boolean {
        val pm = ctx.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return pm?.isInteractive ?: true
    }

    private fun queryWifiApActiveOrNull(ctx: Context): Boolean? {
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return null
        val byState = runCatching {
            val m = wm.javaClass.getMethod("getWifiApState")
            (m.invoke(wm) as? Int)?.let { it == WIFI_AP_STATE_ENABLED }
        }.getOrNull()
        if (byState != null) return byState
        return runCatching {
            val m = wm.javaClass.getMethod("isWifiApEnabled")
            m.invoke(wm) as? Boolean
        }.getOrNull()
    }

    private fun queryConnectedClientCount(ctx: Context): Int {
        val fromCallback = clientCountTracker.currentCount()
        if (fromCallback >= 0) return fromCallback
        val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: return CLIENT_COUNT_UNKNOWN
        return runCatching {
            val m = wm.javaClass.getMethod("getSoftApStations")
            (m.invoke(wm) as? Collection<*>)?.size ?: CLIENT_COUNT_UNKNOWN
        }.getOrDefault(CLIENT_COUNT_UNKNOWN)
    }

    private fun hotspotIcon(hexColor: String): Icon {
        if (cachedIconColor == hexColor && cachedIcon != null) return cachedIcon!!
        val color = runCatching { Color.parseColor(hexColor) }.getOrDefault(Color.parseColor(DEFAULT_ICON_COLOR))
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 5.5f
            strokeCap = Paint.Cap.ROUND
        }
        val cx = size / 2f
        val cy = size / 2f
        // Two interlocking hotspot rings
        val outer = RectF(cx - 22f, cy - 22f, cx + 22f, cy + 22f)
        val inner = RectF(cx - 13f, cy - 13f, cx + 13f, cy + 13f)
        canvas.drawArc(outer, -210f, 240f, false, paint)
        canvas.drawArc(inner, -210f, 240f, false, paint)
        paint.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy, 4.5f, paint)
        return Icon.createWithBitmap(bmp).also {
            cachedIconColor = hexColor
            cachedIcon = it
        }
    }
}
