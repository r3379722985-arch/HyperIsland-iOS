package io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model

import io.github.hyperisland.xposed.hook.SystemUI.SoftGlass.SoftGlassConfig
import io.github.hyperisland.xposed.hook.SystemUI.extensions.SmoothIslandMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandBlurModelsTest {

    private fun testMaterial(
        type: MaterialType = MaterialType.DEFAULT,
        blur: Int = 35,
        blendColor: Int = 0,
    ) = MaterialConfig(
        type = type,
        blur = blur,
        softGlass = SoftGlassConfig(
            blurRadius = blur,
            softLight = 0.0,
            saturation = 0.0,
            brightness = 0.0,
            darker = 0.0,
            transparency = -0.57,
            burn = 0.0,
            refraction = 0.0,
            edgeThickness = 0.8,
            shapeEdgeWidth = 0.0,
            shapeEdgePower = 0.0,
            reflectionLighten = 0.0,
            reflection = 0.0,
            directionalLightIntensity = 1.0,
            backgroundSaturation = 0.0,
            backgroundBrightness = 0.04,
            tintColor = blendColor,
            highlight = true,
            syncHyperLight = false,
        ),
        darker = 14,
        refraction = 16,
        edgeThickness = 16,
        reflectionStrength = 42,
        lightDirection = 243,
        dispersion = 18,
        blendColor = blendColor,
        highlight = true,
    )

    @Test fun defaultMaterialDisablesBlurAndCustomFlag() {
        val cfg = testMaterial()
        assertFalse(cfg.isCustom)
        assertFalse(cfg.toBlurConfig().isActive)
    }

    @Test fun opaqueBlackGaussianDisablesInvisibleSurfaceFlingerBlur() {
        val cfg = testMaterial(
            type = MaterialType.GAUSSIAN,
            blur = 100,
            blendColor = 0xFF000000.toInt(),
        )
        assertFalse(cfg.isCustom)
        assertFalse(cfg.isCustomFor(IslandType.SMALL))
        assertFalse(cfg.isCustomFor(IslandType.BIG))
        val bigBlur = cfg.toBlurConfig(IslandType.BIG)
        assertFalse(bigBlur.isActive)
        assertEquals(0, bigBlur.radius)
    }

    @Test fun opaqueBlackGaussianKeepsZeroBlurOverrideForExpandOnOs4() {
        val cfg = testMaterial(
            type = MaterialType.GAUSSIAN,
            blur = 100,
            blendColor = 0xFF000000.toInt(),
        )
        assertTrue(cfg.isCustomFor(IslandType.EXPAND))
        val expandBlur = cfg.toBlurConfig(IslandType.EXPAND)
        assertTrue(expandBlur.isActive)
        assertEquals(0, expandBlur.radius)
        assertEquals(0xFF000000.toInt(), expandBlur.blendColor)
    }

    @Test fun smoothIslandPreservesOs4RoundRectForExpandedCardsOnly() {
        assertTrue(
            SmoothIslandMath.shouldPreserveOs4RoundRectOutline(
                os4OfficialSmoothMode = true,
                isExpandedTarget = true,
                heightDp = 37f,
            ),
        )
        assertTrue(
            SmoothIslandMath.shouldPreserveOs4RoundRectOutline(
                os4OfficialSmoothMode = true,
                isExpandedTarget = false,
                heightDp = 90f,
            ),
        )
        assertFalse(
            SmoothIslandMath.shouldPreserveOs4RoundRectOutline(
                os4OfficialSmoothMode = true,
                isExpandedTarget = false,
                heightDp = 37f,
            ),
        )
        assertFalse(
            SmoothIslandMath.shouldPreserveOs4RoundRectOutline(
                os4OfficialSmoothMode = false,
                isExpandedTarget = true,
                heightDp = 90f,
            ),
        )
    }

    @Test fun opaqueColoredGaussianKeepsFillColorWithZeroBlurRadius() {
        val cfg = testMaterial(
            type = MaterialType.GAUSSIAN,
            blur = 80,
            blendColor = 0xFF1A1C22.toInt(),
        )
        assertTrue(cfg.isCustom)
        val blur = cfg.toBlurConfig()
        assertTrue(blur.isActive)
        assertEquals(0, blur.radius)
        assertEquals(0xFF1A1C22.toInt(), blur.blendColor)
    }

    @Test fun translucentGaussianPreservesBlurRadius() {
        val cfg = testMaterial(
            type = MaterialType.GAUSSIAN,
            blur = 60,
            blendColor = 0x99000000.toInt(),
        )
        assertTrue(cfg.isCustom)
        val blur = cfg.toBlurConfig()
        assertTrue(blur.isActive)
        assertEquals(60, blur.radius)
    }

    @Test fun highlightAndLiquidGlassAlwaysKeepBlurActive() {
        for (type in listOf(MaterialType.HIGHLIGHT, MaterialType.LIQUID)) {
            val cfg = testMaterial(
                type = type,
                blur = 40,
                blendColor = 0xFF000000.toInt(),
            )
            assertTrue(cfg.isCustom)
            val blur = cfg.toBlurConfig()
            assertTrue(blur.isActive)
            assertEquals(40, blur.radius)
        }
    }
}
