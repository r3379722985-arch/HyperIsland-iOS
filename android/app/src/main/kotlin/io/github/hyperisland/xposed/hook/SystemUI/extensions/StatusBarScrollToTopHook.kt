package io.github.hyperisland.xposed.hook.SystemUI.extensions

import android.view.MotionEvent
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.diagnostics.profiledHook
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.libxposed.api.XposedInterface.HookHandle
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam

/** Changes only the status-bar detector's native scroll-to-top callbacks. */
object StatusBarScrollToTopHook : BaseHook() {
    private const val TAG = "HyperIsland[StatusBarScrollToTop]"

    internal enum class StatusBarScrollToTopMode(val storedValue: String) {
        SYSTEM("system"),
        DOUBLE_TAP("double_tap"),
        DISABLED("disabled"),
        LONG_PRESS("long_press");

        companion object {
            const val KEY = "pref_status_bar_scroll_to_top_mode"

            fun fromStoredValue(value: String) = entries.firstOrNull { it.storedValue == value } ?: SYSTEM
        }
    }

    override fun getTag() = TAG

    /** 当前模式每次回调现读：lazy 安装只装一次，改回 SYSTEM 后立即恢复原生行为。 */
    private fun currentMode(): StatusBarScrollToTopMode =
        StatusBarScrollToTopMode.fromStoredValue(
            ConfigManager.getString(
                StatusBarScrollToTopMode.KEY,
                StatusBarScrollToTopMode.SYSTEM.storedValue,
            ),
        )

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        if (currentMode() == StatusBarScrollToTopMode.SYSTEM) return

        val loader = param.defaultClassLoader
        val listener = sequenceOf("statusbar.gesture", "shade").firstNotNullOfOrNull { packageName ->
            try {
                loader.loadClass("com.android.systemui.$packageName.StatusBarLongPressGestureDetector\$gestureDetector\$1")
            } catch (_: ClassNotFoundException) {
                null
            }
        } ?: error("Native status bar gesture listener not found")

        val singleTap = listener.getDeclaredMethod("onSingleTapConfirmed", MotionEvent::class.java)
        val doubleTap = listener.getDeclaredMethod("onDoubleTapEvent", MotionEvent::class.java)
        val handles = mutableListOf<HookHandle>()
        try {
            // 三个回调都装：模式运行期可切换，回调首行按当前模式决定放行还是拦截。
            // 此前只按安装时的模式装/捕获，改回 SYSTEM 后单击仍被吞、长按仍触发。
            val longPress = listener.getDeclaredMethod("onLongPress", MotionEvent::class.java)
            val detectorField = listener.getDeclaredField("this\$0").apply { isAccessible = true }
            val clickToolField = detectorField.type.getDeclaredField("clickTool").apply { isAccessible = true }
            val scrollToTop = clickToolField.type
                .getDeclaredMethod("invokeInputManager", Boolean::class.javaPrimitiveType!!)
                .apply { isAccessible = true }
            handles += module.profiledHook(TAG, longPress).intercept { chain ->
                val result = chain.proceed()
                if (currentMode() == StatusBarScrollToTopMode.LONG_PRESS) {
                    runCatching {
                        val detector = detectorField.get(chain.thisObject)
                        val clickTool = clickToolField.get(detector)
                        scrollToTop.invoke(clickTool, false)
                    }.onFailure { error ->
                        logFailureOnce(module, "longPress") { "Native scroll-to-top call failed: ${error.message}" }
                    }
                }
                result
            }

            handles += module.profiledHook(TAG, singleTap).intercept { chain ->
                if (currentMode() == StatusBarScrollToTopMode.SYSTEM) chain.proceed() else true
            }
            handles += module.profiledHook(TAG, doubleTap).intercept { chain ->
                val mode = currentMode()
                if (mode == StatusBarScrollToTopMode.SYSTEM) return@intercept chain.proceed()
                val event = chain.args[0] as MotionEvent
                // The detector delivers several events for one double tap. Run on the second release.
                if (mode == StatusBarScrollToTopMode.DOUBLE_TAP && event.actionMasked == MotionEvent.ACTION_UP) {
                    chain.proceed()
                } else {
                    true
                }
            }
        } catch (error: Throwable) {
            handles.asReversed().forEach { runCatching { it.unhook() } }
            throw error
        }
    }
}
