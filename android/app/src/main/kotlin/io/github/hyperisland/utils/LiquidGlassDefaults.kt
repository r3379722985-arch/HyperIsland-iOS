package io.github.hyperisland.utils

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 液态玻璃可读性参数与纯判定逻辑（无 Android 依赖，可单测）。
 *
 * 对比度按 WCAG 相对亮度公式计算，背景取最不利的纯白，tint 按
 * blendOpacity 线性叠加；softDarker 只是缩放原生参数（原值未知），
 * 不计入对比度。核实数值（tint #101014 叠白底、白字）：
 * - 不透明度 60%：主标题约 4.97:1，过 4.5:1；
 * - 副标题白字 85% alpha：约 4.11:1，仍不过线；
 * - 副标题白字 90% alpha：约 4.39:1，更稳，故副标题取 90%。
 */
internal object LiquidGlassDefaults {

    /** 新默认混合不透明度（%）。 */
    const val DEFAULT_BLEND_OPACITY = 60

    /** 低于此值（%）在材质页给出可读性警告。45% 时白字对比度仅约 3.05:1。 */
    const val BLEND_OPACITY_WARNING_BELOW = 45

    /** 模糊不可用（softFallback）时底色 alpha 下限（%）。 */
    const val FALLBACK_ALPHA_PERCENT = 85

    /** 副标题 alpha 下限：白字 90%（230/255），黑字 85%（217/255）。 */
    const val SUBTITLE_ALPHA_ON_DARK = 230
    const val SUBTITLE_ALPHA_ON_LIGHT = 217

    const val NEW_BLEND_COLOR = "#101014"
    const val NEW_BLUR = 24
    const val NEW_SOFT_DARKER = 18

    // ios.7 内置液态玻璃旧默认（git show HEAD 核实），迁移判定以此为准。
    const val OLD_BLEND_COLOR = "#FFE7DE"
    const val OLD_BLEND_OPACITY = 3
    const val OLD_BLUR = 6
    const val OLD_SOFT_DARKER = 0
    const val OLD_BLUR_COLOR = "#FFFFFF"
    const val OLD_BLUR_RADIUS = 6

    private const val FALLBACK_ALPHA = 217 // 85% of 255, rounded up
    private const val DARK_FALLBACK_RGB = 0x101014

    fun clampBlendOpacity(value: Int): Int = value.coerceIn(0, 100)

    fun clampBlendOpacity(value: Float): Int =
        if (value.isNaN()) DEFAULT_BLEND_OPACITY else clampBlendOpacity(value.roundToInt())

    fun blendOpacityNeedsWarning(opacityPercent: Int): Boolean =
        clampBlendOpacity(opacityPercent) < BLEND_OPACITY_WARNING_BELOW

    /** 副标题 alpha 抬到下限；已高于下限的值原样保留。 */
    fun subtitleAlpha(alpha: Int, onDarkBackground: Boolean): Int {
        val floor = if (onDarkBackground) SUBTITLE_ALPHA_ON_DARK else SUBTITLE_ALPHA_ON_LIGHT
        return alpha.coerceIn(0, 255).coerceAtLeast(floor)
    }

    /** 可见性门控：可见 && 已 attach && 亮屏，三者缺一不跑截屏/陀螺仪。 */
    fun shouldRunGlass(visible: Boolean, attached: Boolean, screenOn: Boolean): Boolean =
        visible && attached && screenOn

    /**
     * 模糊不可用时的兜底底色：alpha 至少 85%；浅色 tint 即使拉到 85%
     * 白字仍看不清（#FFE7DE 叠白底约 1.15:1），此时换成深色 #101014，
     * 只保留原 alpha 的下限部分，不改用户已设的更高 alpha。
     */
    fun fallbackBlendColor(argb: Int): Int {
        val alpha = max((argb ushr 24) and 0xFF, FALLBACK_ALPHA)
        val rgb = argb and 0xFFFFFF
        val composited = compositeOver(rgb, alpha / 255.0, 0xFFFFFF)
        val readable = contrastRatio(0xFFFFFF, composited) >= 4.5
        val safeRgb = if (readable) rgb else DARK_FALLBACK_RGB
        return (alpha shl 24) or safeRgb
    }

    /** 白字压在 tint（按不透明度叠纯白背景）上的对比度。 */
    fun whiteTextContrastOnTint(tintRgb: Int, opacityPercent: Int): Double {
        val background = compositeOver(
            tintRgb and 0xFFFFFF,
            clampBlendOpacity(opacityPercent) / 100.0,
            0xFFFFFF,
        )
        return contrastRatio(0xFFFFFF, background)
    }

    /** 半透明前景色（alpha 0..255）叠在不透明背景上的对比度。 */
    fun translucentTextContrast(textRgb: Int, textAlpha: Int, backgroundRgb: Int): Double {
        val effective = compositeOver(
            textRgb and 0xFFFFFF,
            textAlpha.coerceIn(0, 255) / 255.0,
            backgroundRgb and 0xFFFFFF,
        )
        return contrastRatio(effective, backgroundRgb and 0xFFFFFF)
    }

    fun contrastRatio(firstRgb: Int, secondRgb: Int): Double {
        val first = relativeLuminance(firstRgb)
        val second = relativeLuminance(secondRgb)
        return (max(first, second) + 0.05) / (min(first, second) + 0.05)
    }

    fun compositeOver(foregroundRgb: Int, alpha: Double, backgroundRgb: Int): Int {
        val a = alpha.coerceIn(0.0, 1.0)
        fun channel(shift: Int): Int {
            val fg = (foregroundRgb shr shift) and 0xFF
            val bg = (backgroundRgb shr shift) and 0xFF
            return (a * fg + (1.0 - a) * bg).roundToInt().coerceIn(0, 255)
        }
        return (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    private fun relativeLuminance(rgb: Int): Double {
        fun linear(channel: Int): Double {
            val c = channel / 255.0
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear((rgb shr 16) and 0xFF) +
            0.7152 * linear((rgb shr 8) and 0xFF) +
            0.0722 * linear(rgb and 0xFF)
    }

    // ── 旧默认组合判定 ──────────────────────────────────────────────────────
    //
    // 输入是与存储格式无关的字段表（值只会是 Number / Boolean / String），
    // 本地配置迁移与旧预设重新应用共用同一套判定。恰等于旧默认才算，
    // 任一字段被用户改过都返回 false，自定义配置不强改。

    /** ios.7 液态玻璃材质 JSON 的全部字段（syncHyperLight 当时不存在，单独处理）。 */
    private val OLD_MATERIAL_FIELDS: Map<String, Any> = mapOf(
        "type" to "soft_glass",
        "blur" to OLD_BLUR,
        "softSchema" to 3,
        "softLight" to 0.0,
        "saturation" to 0.0,
        "brightness" to 0.0,
        "softDarker" to OLD_SOFT_DARKER.toDouble(),
        "transparency" to -0.57,
        "burn" to 0.0,
        "softRefraction" to 0.0,
        "softEdgeThickness" to 0.8,
        "softShapeEdgeWidth" to 0.0,
        "softShapeEdgePower" to 0.0,
        "softReflectionLighten" to 0.0,
        "softReflection" to 0.0,
        "directionalLightIntensity" to 1.0,
        "backgroundSaturation" to 0.0,
        "backgroundBrightness" to 0.04,
        "refraction" to 16,
        "depthEffect" to 100,
        "edgeThickness" to 16,
        "reflectionStrength" to 42,
        "darker" to 14,
        "lightDirection" to 243,
        "dispersion" to 18,
        "blendColor" to OLD_BLEND_COLOR,
        "blendOpacity" to OLD_BLEND_OPACITY,
        "highlight" to true,
    )

    fun isOldLiquidGlassMaterial(fields: Map<String, Any?>): Boolean {
        // 后来新增的 syncHyperLight：缺失或 false 都算旧默认，true 是用户自定义。
        val sync = fields["syncHyperLight"]
        if (sync != null && sync != false) return false
        return OLD_MATERIAL_FIELDS.all { (key, expected) ->
            fieldEquals(fields[key], expected)
        }
    }

    /**
     * ios.7 预设的描边组合。style/width/outerGlow 在设置页里选回默认值时
     * 键会被删除，故缺失等同默认值；mode/focus/alpha 必须显式等于旧值。
     */
    fun isOldLiquidGlassOutline(fields: Map<String, Any?>): Boolean {
        if (fields["pref_island_outline_mode"] != "hide") return false
        if (fields["pref_focus_outline_mode"] != "hide") return false
        val style = fields["pref_island_outline_style"]
        if (style != null && style != "default") return false
        val width = fields["pref_island_outline_width_tenths"]
        if (width != null && !fieldEquals(width, 10)) return false
        if (!fieldEquals(fields["pref_island_outline_alpha"], 25)) return false
        val glowSingle = fields["pref_outer_glow_single_color"]
        if (glowSingle != null && glowSingle != false) return false
        return true
    }

    /**
     * 三态 blur 键是否为旧默认。预设写入的是 enabled=true / 半径 6 / #FFFFFF；
     * 材质页保存时 syncLegacy 会把柔光的 enabled 写成 false、颜色写成
     * blendColor（#FFE7DE），这两种都是旧默认的确定产物，不是用户自定义，
     * 一并接受；半径必须恰为 6。
     */
    fun isOldLiquidGlassBlur(enabled: Boolean?, radius: Long?, color: String?): Boolean {
        if (enabled == null) return false
        if (radius != OLD_BLUR_RADIUS.toLong()) return false
        val normalized = color?.trim()?.uppercase() ?: return false
        return normalized == OLD_BLUR_COLOR || normalized == OLD_BLEND_COLOR
    }

    /**
     * 本地三态配置是否恰等于 ios.7 液态玻璃旧默认组合：
     * 三态材质 + 三态 blur + follow 均为 false + 旧描边，缺一不可。
     */
    fun isOldLiquidGlassDefault(snapshot: LiquidGlassSnapshot): Boolean {
        if (snapshot.states.size != 3) return false
        if (snapshot.smallFollowBig != false || snapshot.expandFollowBig != false) return false
        if (!isOldLiquidGlassOutline(snapshot.outline)) return false
        return snapshot.states.all { state ->
            isOldLiquidGlassMaterial(state.material) &&
                isOldLiquidGlassBlur(state.blurEnabled, state.blurRadius, state.blurColor)
        }
    }

    private fun fieldEquals(actual: Any?, expected: Any): Boolean = when (expected) {
        is Number -> (actual as? Number)?.let {
            abs(it.toDouble() - expected.toDouble()) < 1e-9
        } ?: false
        is String -> (actual as? String)?.trim()?.equals(expected, ignoreCase = true) == true
        else -> actual == expected
    }
}

/** 单个形态（小岛/大岛/展开）的旧默认判定输入。 */
internal data class LiquidGlassStateSnapshot(
    val material: Map<String, Any?>,
    val blurEnabled: Boolean?,
    val blurRadius: Long?,
    val blurColor: String?,
)

/** 本地三态配置快照，顺序为 small / big / expand。 */
internal data class LiquidGlassSnapshot(
    val states: List<LiquidGlassStateSnapshot>,
    val smallFollowBig: Boolean?,
    val expandFollowBig: Boolean?,
    val outline: Map<String, Any?>,
)
