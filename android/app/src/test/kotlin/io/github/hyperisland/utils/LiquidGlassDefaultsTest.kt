package io.github.hyperisland.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiquidGlassDefaultsTest {

    // ── 对比度（白底最不利情况，softDarker 不计入） ─────────────────────────

    @Test fun defaultOpacityMeetsWhiteTextContrast() {
        val contrast = LiquidGlassDefaults.whiteTextContrastOnTint(0x101014, 60)
        // 未取整的理论值约 4.97:1，整数通道合成后约 4.94:1。
        assertEquals(4.94, contrast, 0.02)
        assertTrue(contrast >= 4.5)
    }

    @Test fun subtitleAlphaFloorImprovesContrast() {
        val background = LiquidGlassDefaults.compositeOver(0x101014, 0.60, 0xFFFFFF)
        val at85 = LiquidGlassDefaults.translucentTextContrast(0xFFFFFF, 217, background)
        val at90 = LiquidGlassDefaults.translucentTextContrast(
            0xFFFFFF,
            LiquidGlassDefaults.SUBTITLE_ALPHA_ON_DARK,
            background,
        )
        assertEquals(4.11, at85, 0.03)
        assertEquals(4.39, at90, 0.03)
        assertTrue(at90 > at85)
        assertEquals(230, LiquidGlassDefaults.subtitleAlpha(191, onDarkBackground = true))
        assertEquals(217, LiquidGlassDefaults.subtitleAlpha(166, onDarkBackground = false))
        assertEquals(240, LiquidGlassDefaults.subtitleAlpha(240, onDarkBackground = true))
    }

    @Test fun warningThresholdContrastIsLow() {
        assertTrue(LiquidGlassDefaults.whiteTextContrastOnTint(0x101014, 45) < 4.5)
        assertTrue(LiquidGlassDefaults.blendOpacityNeedsWarning(44))
        assertFalse(LiquidGlassDefaults.blendOpacityNeedsWarning(45))
        assertFalse(LiquidGlassDefaults.blendOpacityNeedsWarning(60))
    }

    // ── clamp ───────────────────────────────────────────────────────────────

    @Test fun blendOpacityClampsToRange() {
        assertEquals(0, LiquidGlassDefaults.clampBlendOpacity(-5))
        assertEquals(100, LiquidGlassDefaults.clampBlendOpacity(140))
        assertEquals(60, LiquidGlassDefaults.clampBlendOpacity(60))
        assertEquals(0, LiquidGlassDefaults.clampBlendOpacity(-1f))
        assertEquals(100, LiquidGlassDefaults.clampBlendOpacity(101f))
        assertEquals(60, LiquidGlassDefaults.clampBlendOpacity(Float.NaN))
    }

    // ── softFallback 兜底 ───────────────────────────────────────────────────

    @Test fun fallbackRaisesAlphaTo85Percent() {
        val fallback = LiquidGlassDefaults.fallbackBlendColor(0x99101014.toInt())
        assertEquals(217, (fallback ushr 24) and 0xFF)
        assertEquals(0x101014, fallback and 0xFFFFFF)
    }

    @Test fun fallbackDarkensLightTint() {
        // 旧浅粉白 tint 拉到 85% 白字仍看不清，必须换深色。
        val fallback = LiquidGlassDefaults.fallbackBlendColor(0x08FFE7DE)
        assertEquals(217, (fallback ushr 24) and 0xFF)
        assertEquals(0x101014, fallback and 0xFFFFFF)
        val background = LiquidGlassDefaults.compositeOver(
            fallback and 0xFFFFFF,
            ((fallback ushr 24) and 0xFF) / 255.0,
            0xFFFFFF,
        )
        assertTrue(LiquidGlassDefaults.contrastRatio(0xFFFFFF, background) >= 4.5)
    }

    @Test fun fallbackKeepsHigherAlphaAndReadableTint() {
        val fallback = LiquidGlassDefaults.fallbackBlendColor(0xFF101014.toInt())
        assertEquals(255, (fallback ushr 24) and 0xFF)
        assertEquals(0x101014, fallback and 0xFFFFFF)
    }

    // ── 可见性门控 ──────────────────────────────────────────────────────────

    @Test fun glassRunsOnlyWhenVisibleAttachedAndScreenOn() {
        assertTrue(LiquidGlassDefaults.shouldRunGlass(true, true, true))
        assertFalse(LiquidGlassDefaults.shouldRunGlass(false, true, true))
        assertFalse(LiquidGlassDefaults.shouldRunGlass(true, false, true))
        assertFalse(LiquidGlassDefaults.shouldRunGlass(true, true, false))
    }

    // ── 旧默认组合判定 ──────────────────────────────────────────────────────

    private fun oldMaterial(): MutableMap<String, Any?> = mutableMapOf(
        "type" to "soft_glass",
        "blur" to 6,
        "softSchema" to 3,
        "softLight" to 0,
        "saturation" to 0,
        "brightness" to 0,
        "softDarker" to 0,
        "transparency" to -0.57,
        "burn" to 0,
        "softRefraction" to 0,
        "softEdgeThickness" to 0.8,
        "softShapeEdgeWidth" to 0,
        "softShapeEdgePower" to 0,
        "softReflectionLighten" to 0,
        "softReflection" to 0,
        "directionalLightIntensity" to 1,
        "backgroundSaturation" to 0,
        "backgroundBrightness" to 0.04,
        "refraction" to 16,
        "depthEffect" to 100,
        "edgeThickness" to 16,
        "reflectionStrength" to 42,
        "darker" to 14,
        "lightDirection" to 243,
        "dispersion" to 18,
        "blendColor" to "#FFE7DE",
        "blendOpacity" to 3,
        "highlight" to true,
    )

    private fun oldOutline(): MutableMap<String, Any?> = mutableMapOf(
        "pref_island_outline_mode" to "hide",
        "pref_focus_outline_mode" to "hide",
        "pref_island_outline_style" to "default",
        "pref_island_outline_width_tenths" to 10L,
        "pref_island_outline_alpha" to 25L,
        "pref_outer_glow_single_color" to false,
    )

    private fun oldSnapshot(
        material: Map<String, Any?> = oldMaterial(),
        outline: Map<String, Any?> = oldOutline(),
        blurEnabled: Boolean? = true,
        blurRadius: Long? = 6L,
        blurColor: String? = "#FFFFFF",
        smallFollowBig: Boolean? = false,
        expandFollowBig: Boolean? = false,
    ): LiquidGlassSnapshot = LiquidGlassSnapshot(
        states = List(3) {
            LiquidGlassStateSnapshot(material, blurEnabled, blurRadius, blurColor)
        },
        smallFollowBig = smallFollowBig,
        expandFollowBig = expandFollowBig,
        outline = outline,
    )

    @Test fun exactOldDefaultIsDetected() {
        assertTrue(LiquidGlassDefaults.isOldLiquidGlassDefault(oldSnapshot()))
        // 材质页保存后 syncLegacy 改写的 blur 键也是旧默认的确定产物。
        assertTrue(
            LiquidGlassDefaults.isOldLiquidGlassDefault(
                oldSnapshot(blurEnabled = false, blurColor = "#FFE7DE"),
            ),
        )
        // 描边 style/width 选回默认值时键被删除，缺失等同默认。
        val outline = oldOutline().apply {
            remove("pref_island_outline_style")
            remove("pref_island_outline_width_tenths")
        }
        assertTrue(LiquidGlassDefaults.isOldLiquidGlassDefault(oldSnapshot(outline = outline)))
    }

    @Test fun customMaterialIsNotMigrated() {
        val tweakedOpacity = oldMaterial().apply { put("blendOpacity", 30) }
        assertFalse(
            LiquidGlassDefaults.isOldLiquidGlassDefault(oldSnapshot(material = tweakedOpacity)),
        )
        val tweakedDarker = oldMaterial().apply { put("softDarker", 18) }
        assertFalse(
            LiquidGlassDefaults.isOldLiquidGlassDefault(oldSnapshot(material = tweakedDarker)),
        )
        val syncEnabled = oldMaterial().apply { put("syncHyperLight", true) }
        assertFalse(
            LiquidGlassDefaults.isOldLiquidGlassDefault(oldSnapshot(material = syncEnabled)),
        )
        val missingField = oldMaterial().apply { remove("softDarker") }
        assertFalse(
            LiquidGlassDefaults.isOldLiquidGlassDefault(oldSnapshot(material = missingField)),
        )
    }

    @Test fun customOutlineOrBlurIsNotMigrated() {
        val shownOutline = oldOutline().apply { put("pref_island_outline_mode", "show") }
        assertFalse(
            LiquidGlassDefaults.isOldLiquidGlassDefault(oldSnapshot(outline = shownOutline)),
        )
        assertFalse(
            LiquidGlassDefaults.isOldLiquidGlassDefault(oldSnapshot(blurRadius = 24L)),
        )
        assertFalse(
            LiquidGlassDefaults.isOldLiquidGlassDefault(oldSnapshot(blurColor = "#101014")),
        )
        assertFalse(
            LiquidGlassDefaults.isOldLiquidGlassDefault(oldSnapshot(smallFollowBig = true)),
        )
        assertFalse(
            LiquidGlassDefaults.isOldLiquidGlassDefault(oldSnapshot(expandFollowBig = null)),
        )
    }

    @Test fun newDefaultIsNotOldDefault() {
        val upgraded = oldMaterial().apply {
            put("blur", 24)
            put("softDarker", 18)
            put("blendColor", "#101014")
            put("blendOpacity", 60)
        }
        assertFalse(LiquidGlassDefaults.isOldLiquidGlassMaterial(upgraded))
        val newOutline = oldOutline().apply {
            put("pref_island_outline_mode", "show")
            put("pref_island_outline_style", "subtle_light")
            put("pref_island_outline_width_tenths", 8L)
            put("pref_island_outline_alpha", 40L)
        }
        assertFalse(LiquidGlassDefaults.isOldLiquidGlassOutline(newOutline))
    }
}
