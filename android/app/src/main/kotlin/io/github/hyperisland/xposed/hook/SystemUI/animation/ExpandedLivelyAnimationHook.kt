package io.github.hyperisland.xposed.hook.SystemUI.animation

import io.github.hyperisland.xposed.diagnostics.profiledHook

import android.view.View
import io.github.hyperisland.data.ExpandedCollapsePreferences
import io.github.hyperisland.xposed.ConfigManager
import io.github.hyperisland.xposed.hook.BaseHook
import io.github.hyperisland.xposed.utils.HookUtils
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import java.util.Collections
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.tanh

/** Synchronized content/outline morph with configurable nonlinear spring and rebound. */
object ExpandedLivelyAnimationHook : BaseHook() {
    private data class Transition(
        val expanding: Boolean, val bounce: Boolean,
        val curve: String, val keepContentSize: Boolean,
        val momentum: Float, val iosStyle: Boolean,
    )
    private val transition = ThreadLocal<Transition>()
    private val hooked = Collections.synchronizedSet(
        Collections.newSetFromMap(WeakHashMap<Class<*>, Boolean>()),
    )
    @Volatile private var animationType = "system"
    @Volatile private var rebound = true
    @Volatile private var curve = "balanced"
    @Volatile private var keepContentSize = false

    override fun getTag() = "HyperIsland[ExpandedLively]"
    internal fun isReboundEnabled() = rebound &&
        ExpandedCollapsePreferences.isCustomType(animationType)
    override fun onConfigChanged() {
        animationType = ConfigManager.getString(ExpandedCollapsePreferences.TYPE, "system")
        curve = ConfigManager.getString(ExpandedCollapsePreferences.CURVE, "balanced")
        keepContentSize = ConfigManager.getBoolean(ExpandedCollapsePreferences.KEEP_CONTENT_SIZE, false)
        val legacyRebound = ConfigManager.getBoolean(ExpandedCollapsePreferences.REBOUND, true)
        rebound = !keepContentSize && legacyRebound
    }

    override fun onInit(module: XposedModule, param: PackageLoadedParam) {
        if (param.packageName != "com.android.systemui") return
        onConfigChanged()
        install(module, param.defaultClassLoader)
        HookUtils.hookDynamicClassLoaders(module, ClassLoader.getSystemClassLoader()) {
            install(module, it)
        }
    }

    private fun install(module: XposedModule, loader: ClassLoader) {
        ExpandedParabolicAnimationHook.installVelocityTracking(module, loader)
        val delegate = runCatching {
            Class.forName("miui.systemui.dynamicisland.anim.DynamicIslandAnimationDelegate", false, loader)
        }.getOrNull() ?: return
        if (hooked.contains(delegate)) return
        try {
            val state = Class.forName("miuix.animation.controller.AnimState", false, loader)
            val executor = sequenceOf("ui", "p110ui", "p120ui", "p130ui", "p140ui").mapNotNull {
                runCatching { Class.forName(
                    "miui.systemui.dynamicisland.anim.$it.animator.IslandTransitionExecutor", false, loader,
                ) }.getOrNull()
            }.firstOrNull() ?: delegate.declaredFields
                .asSequence()
                .map { it.type }
                .distinct()
                .firstOrNull { fieldType ->
                    runCatching {
                        fieldType.declaredMethods.any {
                            it.name == "execute" && it.parameterCount == 10 && it.parameterTypes[0] == state
                        }
                    }.getOrDefault(false)
                } ?: return
            val cfgClass = Class.forName("miuix.animation.base.AnimConfig", false, loader)
            val property = Class.forName("miuix.animation.property.FloatProperty", false, loader)
            val ease = Class.forName("miuix.animation.utils.EaseManager", false, loader)
            val easeStyle = Class.forName("miuix.animation.utils.EaseManager\$EaseStyle", false, loader)
            val companion = delegate.getDeclaredField("Companion").get(null)
            fun prop(name: String): Any = companion.javaClass.getMethod("get$name").invoke(companion)
            val scaleX = prop("EXPANDED_SCALE_X")
            val scaleY = prop("EXPANDED_SCALE_Y")
            val transY = prop("EXPANDED_TRANS_Y")
            val bigScale = prop("BIG_ISLAND_SCALE")
            val bigTransY = prop("BIG_ISLAND_TRANS_Y")
            val smallTransY = prop("SMALL_ISLAND_TRANS_Y")
            val expandedAlpha = prop("EXPANDED_ALPHA")
            val expandedBlur = prop("EXPANDED_BLUR")
            val verticalGeometry = listOf("CONTAINER_CLIP_TOP_PROGRESS",
                "CONTAINER_CLIP_BOTTOM_PROGRESS").map(::prop)
            val horizontalGeometry = listOf("CONTAINER_CLIP_START_PROGRESS",
                "CONTAINER_CLIP_END_PROGRESS").map(::prop) +
                listOf("CONTAINER_WIDTH", "CONTAINER_SCALE_X").mapNotNull {
                    runCatching { prop(it) }.getOrNull()
                }
            val containerY = prop("CONTAINER_TRANS_Y")
            val containerX = runCatching { prop("CONTAINER_X") }.getOrNull()
            val springProperties = verticalGeometry + horizontalGeometry +
                listOf(scaleX, scaleY, bigScale, containerY, transY, bigTransY, smallTransY)
            val fadeProperties = listOf(expandedAlpha, expandedBlur)
            val copyState = state.getMethod("set", state)
            val stateConstructor = state.getConstructor()
            val add = state.getMethod("add", property, Float::class.javaPrimitiveType, LongArray::class.java)
            val configCopy = cfgClass.getConstructor(cfgClass)
            val special = cfgClass.getMethod("setSpecial", property, easeStyle, FloatArray::class.java)
            val delayedSpecial = cfgClass.getMethod("setSpecial", property, easeStyle,
                Long::class.javaPrimitiveType, FloatArray::class.java)
            val getStyle = ease.getMethod("getStyle", Int::class.javaPrimitiveType, FloatArray::class.java)
            val execute = executor.declaredMethods.firstOrNull {
                it.name == "execute" && it.parameterCount == 10 && it.parameterTypes[0] == state
            } ?: return
            val names = mapOf("bigIslandToExpandedAnimation" to true,
                "smallIslandToExpandedAnimation" to true, "expandedToBigIslandAnimation" to false,
                "expandedToSmallIslandAnimation" to false)
            val sources = delegate.declaredMethods.filter {
                it.name in names && it.parameterCount == 1
            }
            if (sources.isEmpty()) return
            if (!hooked.add(delegate)) return
            module.profiledHook("ExpandedLivelyAnimationHook", execute).intercept { chain ->
                val active = transition.get() ?: return@intercept chain.proceed()
                // Preserve the system's no-animation path (rotation, initialization, etc.).
                if (chain.args[3] == true) return@intercept chain.proceed()
                val args = chain.args.toTypedArray()
                val prepared = runCatching {
                    if (active.keepContentSize) {
                        // Independent copies keep the system's cached endpoint states intact.
                        val target = stateConstructor.newInstance()
                        copyState.invoke(target, args[0])
                        val initial = stateConstructor.newInstance()
                        args[2]?.let { copyState.invoke(initial, it) }
                        listOf(scaleX, scaleY, bigScale).forEach { key ->
                            add.invoke(target, key, 1f, longArrayOf())
                            add.invoke(initial, key, 1f, longArrayOf())
                        }
                        args[0] = target
                        args[2] = initial
                    }
                    // Keep the system's geometry-derived scale and translation endpoints.
                    // Content and outline share their own axis's spring.
                    val config = args[1]?.let { configCopy.newInstance(it) }
                        ?: cfgClass.getConstructor().newInstance()
                    // One response for both content and outline prevents split rebounds.
                    val response = if (active.iosStyle) {
                        val base = when (active.curve) {
                            "snappy" -> .34f
                            "gentle" -> .42f
                            else -> .38f
                        }
                        // iOS Dynamic Island collapses crisply faster than it expands.
                        if (active.expanding) base else (base - .04f).coerceAtLeast(.28f)
                    } else {
                        val base = when (active.curve) {
                            "snappy" -> .40f
                            "gentle" -> .48f
                            else -> .44f
                        }
                        base + if (active.expanding) 0f else .04f
                    }
                    val baseDamping = if (active.iosStyle) {
                        // Subtle elastic overshoot on expand, tighter controlled settle rebound on collapse.
                        val expandDamping = when (active.curve) {
                            "snappy" -> .76f
                            "gentle" -> .82f
                            else -> .78f
                        }
                        if (active.expanding) expandDamping else (expandDamping + .04f).coerceAtMost(.92f)
                    } else {
                        when (active.curve) {
                            "snappy" -> .70f
                            "gentle" -> .74f
                            else -> .72f
                        }
                    }
                    val momentumScale = if (active.iosStyle) .12f else .20f
                    // Only Y velocity strengthens the vertical rebound. Horizontal
                    // endpoint overshoot belongs to the parabolic flight, not width morphs.
                    fun spring(bounce: Boolean): Any = getStyle.invoke(
                        null,
                        -2,
                        floatArrayOf(
                            if (bounce) (baseDamping - momentumScale * active.momentum).coerceAtLeast(.58f) else 1f,
                            response,
                        ),
                    )
                    val sharedSpring = spring(active.bounce)
                    springProperties.forEach {
                        special.invoke(config, it, sharedSpring, floatArrayOf())
                    }
                    // X returns monotonically; X endpoint overshoot is flight-owned.
                    containerX?.let { special.invoke(config, it, spring(false), floatArrayOf()) }
                    // Fade timing is independent of either rebound switch.
                    val fadeResponse = if (active.iosStyle) .24f else .30f
                    val fade = getStyle.invoke(null, -2, floatArrayOf(1f, fadeResponse))
                    val fadeDelay = if (active.iosStyle) {
                        if (active.expanding) 30L else 55L
                    } else {
                        if (active.expanding) 45L else 85L
                    }
                    fadeProperties.forEach {
                        delayedSpecial.invoke(config, it, fade,
                            fadeDelay,
                            floatArrayOf())
                    }
                    args[1] = config
                }.isSuccess
                if (prepared) chain.proceed(args) else chain.proceed()
            }
            sources.forEach { method ->
                module.profiledHook("ExpandedLivelyAnimationHook", method).intercept { chain ->
                    val view = chain.args.firstOrNull() as? View
                    // Phone notification morphs only. App launch/miniwindows retain their own
                    // fake-view window animation and do not enter these four source methods.
                    val type = animationType
                    if (!ExpandedCollapsePreferences.isCustomType(type) || view == null ||
                        runCatching { view.resources.configuration.smallestScreenWidthDp >= 600 }
                            .getOrDefault(true)
                    ) return@intercept chain.proceed()
                    val previous = transition.get()
                    val speed = runCatching { ExpandedParabolicAnimationHook.takeVerticalTransitionSpeed(view) }
                        .getOrDefault(0f)
                    val momentum = tanh(abs(speed) / 1800f)
                    transition.set(Transition(
                        expanding = names.getValue(method.name),
                        bounce = rebound,
                        curve = curve,
                        keepContentSize = keepContentSize,
                        momentum = momentum,
                        iosStyle = type == ExpandedCollapsePreferences.TYPE_IOS,
                    ))
                    try {
                        chain.proceed()
                    } finally {
                        if (previous == null) transition.remove() else transition.set(previous)
                    }
                }
            }
            log(module) { "installed: synchronized content and outline spring morph" }
        } catch (e: Throwable) {
            logWarn(module, "installation failed: ${e.message}")
        }
    }
}
