package io.github.hyperisland.xposed.hook.SystemUI.LiqudGlass

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import io.github.hyperisland.xposed.logWarn
import java.util.Collections
import java.util.WeakHashMap

/**
 * Shares one process-wide screen on/off BroadcastReceiver across all active
 * [LiquidGlassDrawable] instances (mirroring [LiquidGlassTiltController]).
 *
 * Using [WeakHashMap] prevents Application context -> Receiver -> Drawable leaks
 * if a view transition aborts before [LiquidGlassDrawable.release] is called.
 */
internal object LiquidGlassScreenMonitor {
    private const val TAG = "HyperIsland[LiquidGlassScreen]"

    private val targets = Collections.newSetFromMap(
        WeakHashMap<LiquidGlassDrawable, Boolean>(),
    )
    private var receiverContext: Context? = null
    private var registered = false

    @Volatile
    var isInteractive: Boolean = true
        private set

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val interactive = when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> false
                Intent.ACTION_SCREEN_ON -> true
                else -> return
            }
            isInteractive = interactive
            val snapshot = synchronized(targets) { targets.toList() }
            snapshot.forEach { it.onScreenInteractiveChanged(interactive) }
        }
    }

    fun attach(context: Context, drawable: LiquidGlassDrawable): Boolean {
        val appContext = context.applicationContext ?: context
        val currentInteractive = runCatching {
            appContext.getSystemService(PowerManager::class.java)?.isInteractive
        }.getOrNull() ?: true
        isInteractive = currentInteractive
        synchronized(targets) {
            targets.add(drawable)
            if (!registered) {
                val filter = IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_SCREEN_ON)
                }
                registered = runCatching {
                    if (Build.VERSION.SDK_INT >= 33) {
                        appContext.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                    } else {
                        @Suppress("UnspecifiedRegisterReceiverFlag")
                        appContext.registerReceiver(receiver, filter)
                    }
                    receiverContext = appContext
                    true
                }.onFailure { error ->
                    logWarn("$TAG registerReceiver failed: ${error.message}")
                }.getOrDefault(false)
            }
        }
        return currentInteractive
    }

    fun detach(drawable: LiquidGlassDrawable) {
        synchronized(targets) {
            targets.remove(drawable)
            if (targets.isNotEmpty() || !registered) return
            registered = false
            val ctx = receiverContext
            receiverContext = null
            if (ctx != null) {
                runCatching { ctx.unregisterReceiver(receiver) }
            }
        }
    }
}
