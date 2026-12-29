package io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model

import android.graphics.Color
import io.github.hyperisland.utils.LiquidGlassDefaults
import io.github.hyperisland.xposed.hook.SystemUI.SoftGlass.SoftGlassConfig

internal enum class IslandType { SMALL, BIG, EXPAND }

internal enum class MaterialType {
    DEFAULT,
    GAUSSIAN,
    HIGHLIGHT,
    LIQUID,
    SOFT;

    companion object {
        fun fromValue(value: String): MaterialType = when (value) {
            "gaussian" -> GAUSSIAN
            "highlight_glass" -> HIGHLIGHT
            "liquid_glass" -> LIQUID
            "soft_glass" -> SOFT
            else -> DEFAULT
        }
    }
}

internal class BlurConfig(
    enabled: Boolean,
    val radius: Int,
    val blendColor: Int,
) {
    val isActive = enabled
}

internal data class MaterialConfig(
    val type: MaterialType,
    val blur: Int,
    val softGlass: SoftGlassConfig,
    val darker: Int,
    val refraction: Int,
    val edgeThickness: Int,
    val reflectionStrength: Int,
    val lightDirection: Int,
    val dispersion: Int,
    val blendColor: Int,
    val highlight: Boolean,
    val depthEffect: Int = 100,
) {
    fun isCustomFor(islandType: IslandType): Boolean =
        type != MaterialType.DEFAULT && !(isOpaqueBlackGaussian && islandType != IslandType.EXPAND)

    val isCustom get() = isCustomFor(IslandType.BIG)

    /**
     * 100% 不透明纯黑高斯（#FF000000）：
     * - 在 SMALL / BIG 胶囊态下，澎湃 OS3/4 原生就是纯黑不透明底，继续走高斯会向
     *   SurfaceFlinger 提交不可见 blurRegion 并迫使整屏退出 DEVICE 硬件叠加，故直接回退原生。
     * - 在 EXPAND 展开态下，澎湃 OS4 原生默认是半透明 Bionics 柔光玻璃（EXPANDED_GLASS_TOKEN），
     *   高亮度或浅色背景上会明显发灰变透明；因此保留 isActive=true + radius=0 + #FF000000，
     *   既能清掉系统柔光玻璃保持绝对纯黑，又不提交活跃 blurRegions（仍维持 100% DEVICE 合成）。
     */
    private val isOpaqueGaussian: Boolean
        get() = type == MaterialType.GAUSSIAN && ((blendColor ushr 24) and 0xFF) >= 255

    private val isOpaqueBlackGaussian: Boolean
        get() = isOpaqueGaussian && (blendColor and 0x00FFFFFF) == 0

    fun toBlurConfig(islandType: IslandType = IslandType.BIG): BlurConfig {
        val wantsNativeBlur = type == MaterialType.GAUSSIAN ||
            type == MaterialType.HIGHLIGHT ||
            type == MaterialType.LIQUID
        if (isOpaqueBlackGaussian && islandType != IslandType.EXPAND) {
            return BlurConfig(false, 0, blendColor)
        }
        return BlurConfig(
            wantsNativeBlur,
            if (isOpaqueGaussian) 0 else blur,
            blendColor,
        )
    }

    /**
     * 柔光玻璃不可用（OS3 / 原生渲染失败）时的高斯兜底：底色 alpha
     * 至少 85%，浅色 tint 换深色，保证白字可读（见 LiquidGlassDefaults）。
     */
    fun softFallback() = BlurConfig(
        true,
        blur,
        LiquidGlassDefaults.fallbackBlendColor(blendColor),
    )

    companion object {
        fun default() = MaterialConfig(
            MaterialType.DEFAULT,
            35,
            SoftGlassConfig.default(),
            14,
            16,
            16,
            42,
            243,
            18,
            Color.TRANSPARENT,
            true,
        )
    }
}

internal data class MaterialConfigs(
    val small: MaterialConfig,
    val big: MaterialConfig,
    val expand: MaterialConfig,
) {
    val anyCustom get() = small.isCustomFor(IslandType.SMALL) ||
        big.isCustomFor(IslandType.BIG) ||
        expand.isCustomFor(IslandType.EXPAND)
    val anySoftGlass = small.type == MaterialType.SOFT ||
        big.type == MaterialType.SOFT || expand.type == MaterialType.SOFT

    fun forType(type: IslandType): MaterialConfig = when (type) {
        IslandType.SMALL -> small
        IslandType.BIG -> big
        IslandType.EXPAND -> expand
    }

    companion object {
        fun defaults(): MaterialConfigs {
            val value = MaterialConfig.default()
            return MaterialConfigs(value, value, value)
        }

        fun fromLegacy(configs: BlurConfigs, states: GlassStates): MaterialConfigs {
            fun convert(blur: BlurConfig, glass: GlassState): MaterialConfig {
                if (!blur.isActive) return MaterialConfig.default()
                val type = when {
                    glass.refractionEnabled -> MaterialType.LIQUID
                    glass.enabled -> MaterialType.HIGHLIGHT
                    else -> MaterialType.GAUSSIAN
                }
                return MaterialConfig.default().copy(
                    type = type,
                    blur = blur.radius,
                    blendColor = blur.blendColor,
                )
            }
            return MaterialConfigs(
                convert(configs.small, states.small),
                convert(configs.big, states.big),
                convert(configs.expand, states.expand),
            )
        }
    }
}

internal data class BlurConfigs(
    val small: BlurConfig,
    val big: BlurConfig,
    val expand: BlurConfig,
) {
    fun forType(type: IslandType): BlurConfig = when (type) {
        IslandType.SMALL -> small
        IslandType.BIG -> big
        IslandType.EXPAND -> expand
    }

    companion object {
        fun disabled(): BlurConfigs {
            val disabled = BlurConfig(false, 80, 0x20FFFFFF)
            return BlurConfigs(disabled, disabled, disabled)
        }
    }
}

internal data class GlassState(
    val enabled: Boolean,
    val refractionEnabled: Boolean,
)

internal data class GlassStates(
    val small: GlassState,
    val big: GlassState,
    val expand: GlassState,
) {
    val anyEnabled = small.enabled || big.enabled || expand.enabled
    val anyRefractionEnabled = small.refractionEnabled ||
        big.refractionEnabled || expand.refractionEnabled

    fun forType(type: IslandType): GlassState = when (type) {
        IslandType.SMALL -> small
        IslandType.BIG -> big
        IslandType.EXPAND -> expand
    }

    companion object {
        fun disabled(): GlassStates {
            val disabled = GlassState(false, false)
            return GlassStates(disabled, disabled, disabled)
        }
    }
}
