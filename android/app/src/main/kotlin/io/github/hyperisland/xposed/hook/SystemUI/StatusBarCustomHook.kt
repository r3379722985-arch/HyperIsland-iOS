package io.github.hyperisland.xposed.hook.SystemUI

import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import android.view.View
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.diagnostics.profiledHook
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

/**
 * 状态栏定制增强：
 * - 状态图标缩放与水平位置微调（仅操作已验证的 MiuiCollapsedStatusBarFragment 视图字段）；
 * - 隐藏整个状态栏开关（支持热切换，关闭时完整恢复默认 visibility / alpha / scale / translation）。
 */
object StatusBarCustomHook : BaseHook() {

    private const val TAG = "HyperIsland[StatusBarCustom]"
    private const val TARGET_FRAGMENT_CLASS =
        "com.android.systemui.statusbar.phone.MiuiCollapsedStatusBarFragment"

    const val KEY_HIDE_ALL = "pref_status_bar_hide_all"
    const val KEY_ICON_SCALE = "pref_status_bar_icon_scale"
    const val KEY_ICON_OFFSET_X = "pref_status_bar_icon_offset_x"

    private const val DEFAULT_SCALE = 100
    private const val MIN_SCALE = 70
    private const val MAX_SCALE = 130
    private const val MIN_OFFSET_DP = -24
    private const val MAX_OFFSET_DP = 24

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var hooked = false
    @Volatile private var hideAll = false
    @Volatile private var iconScalePercent = DEFAULT_SCALE
    @Volatile private var iconOffsetXDp = 0
    @Volatile private var fragmentRef: WeakReference<Any>? = null
    @Volatile private var appliedHideAll = false
    @Volatile private var appliedTransform = false

    override fun getTag() = TAG

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        if (param.packageName != "com.android.systemui") return
        if (hooked) return
        hooked = true
        loadConfig()
        val classLoader = param.defaultClassLoader
        val fragmentClass = runCatching {
            classLoader.loadClass(TARGET_FRAGMENT_CLASS)
        }.getOrNull() ?: run {
            log(module) { "skipped — $TARGET_FRAGMENT_CLASS not found" }
            return
        }

        val updateMethod = runCatching {
            fragmentClass.getDeclaredMethod(
                "updateStatusBarVisibilities",
                Boolean::class.javaPrimitiveType!!,
            )
        }.getOrNull()
        if (updateMethod != null) {
            runCatching {
                module.profiledHook("StatusBarCustomHook", updateMethod).intercept { chain ->
                    val result = chain.proceed()
                    val fragment = chain.thisObject
                    if (fragment != null) {
                        fragmentRef = WeakReference(fragment)
                        applyToFragment(fragment)
                    }
                    result
                }
                log(module) { "hooked ${fragmentClass.name}.updateStatusBarVisibilities(boolean)" }
            }.onFailure {
                logError(module, "hook updateStatusBarVisibilities failed: ${it.message}")
            }
        }
    }

    override fun onConfigChanged() {
        loadConfig()
        val fragment = fragmentRef?.get() ?: return
        mainHandler.post { applyToFragment(fragment) }
    }

    private fun loadConfig() {
        hideAll = ConfigManager.getBoolean(KEY_HIDE_ALL, false)
        iconScalePercent = ConfigManager.getInt(KEY_ICON_SCALE, DEFAULT_SCALE)
            .coerceIn(MIN_SCALE, MAX_SCALE)
        iconOffsetXDp = ConfigManager.getInt(KEY_ICON_OFFSET_X, 0)
            .coerceIn(MIN_OFFSET_DP, MAX_OFFSET_DP)
    }

    private fun applyToFragment(fragment: Any) {
        val rootView = resolveFragmentRootView(fragment)
        if (rootView != null) {
            if (hideAll) {
                rootView.visibility = View.INVISIBLE
                rootView.alpha = 0f
                appliedHideAll = true
            } else if (appliedHideAll) {
                rootView.visibility = View.VISIBLE
                rootView.alpha = 1f
                appliedHideAll = false
            }
        }

        val needTransform = iconScalePercent != DEFAULT_SCALE || iconOffsetXDp != 0
        if (!needTransform && !appliedTransform) return

        val scale = if (needTransform) iconScalePercent / 100f else 1f
        val offsetPx = if (needTransform) {
            (iconOffsetXDp * Resources.getSystem().displayMetrics.density).roundToInt().toFloat()
        } else {
            0f
        }
        val iconViews = listOfNotNull(
            getViewField(fragment, "mStatusBarIcons"),
            getViewField(fragment, "mStatusContainer"),
        ).distinct()
        if (needTransform) {
            val outermost = filterOutermostViews(iconViews)
            for (view in iconViews) {
                if (view in outermost) {
                    view.scaleX = scale
                    view.scaleY = scale
                    view.translationX = offsetPx
                } else {
                    view.scaleX = 1f
                    view.scaleY = 1f
                    view.translationX = 0f
                }
            }
        } else {
            for (view in iconViews) {
                view.scaleX = 1f
                view.scaleY = 1f
                view.translationX = 0f
            }
        }
        appliedTransform = needTransform
    }

    private fun filterOutermostViews(views: List<View>): List<View> {
        if (views.size <= 1) return views
        val targetSet = views.toSet()
        return views.filter { view ->
            var parent = view.parent
            var hasTargetAncestor = false
            while (parent is View) {
                if (parent in targetSet) {
                    hasTargetAncestor = true
                    break
                }
                parent = parent.parent
            }
            !hasTargetAncestor
        }
    }

    private fun resolveFragmentRootView(fragment: Any): View? {
        var c: Class<*>? = fragment.javaClass
        while (c != null) {
            try {
                val m = c.getDeclaredMethod("getView")
                m.isAccessible = true
                return m.invoke(fragment) as? View
            } catch (_: NoSuchMethodException) {
                c = c.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun getViewField(instance: Any, fieldName: String): View? {
        var c: Class<*>? = instance.javaClass
        while (c != null) {
            try {
                val f = c.getDeclaredField(fieldName)
                f.isAccessible = true
                return f.get(instance) as? View
            } catch (_: NoSuchFieldException) {
                c = c.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }
}
