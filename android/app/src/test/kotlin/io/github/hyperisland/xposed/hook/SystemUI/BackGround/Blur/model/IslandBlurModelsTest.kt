package io.github.hyperisland.xposed.hook.SystemUI.BackGround.Blur.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandBlurModelsTest {

    @Test fun defaultMaterialDisablesBlurAndCustomFlag() {
        val cfg = MaterialConfig.default()
        assertFalse(cfg.isCustom)
        assertFalse(cfg.toBlurConfig().isActive)
    }

    @Test fun opaqueBlackGaussianDisablesInvisibleSurfaceFlingerBlur() {
        val cfg = MaterialConfig.default().copy(
            type = MaterialType.GAUSSIAN,
            blur = 100,
            blendColor = 0xFF000000.toInt(),
        )
        assertFalse(cfg.isCustom)
        val blur = cfg.toBlurConfig()
        assertFalse(blur.isActive)
        assertEquals(0, blur.radius)
    }

    @Test fun opaqueColoredGaussianKeepsFillColorWithZeroBlurRadius() {
        val cfg = MaterialConfig.default().copy(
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
        val cfg = MaterialConfig.default().copy(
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
            val cfg = MaterialConfig.default().copy(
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
