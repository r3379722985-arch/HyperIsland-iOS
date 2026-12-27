package io.github.hyperisland.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrivacyIslandOptionsTest {
    @Test
    fun previousIndependentSettingsKeepAutoYieldOff() {
        val saved = "hidden|right|left|camera|left|all|independent"
        val options = PrivacyIslandOptions.decode(saved)

        assertEquals(PrivacyIslandMode.INDEPENDENT, options.mode)
        assertEquals(PrivacyIslandSide.LEFT, options.dotSide)
        assertEquals(setOf(PrivacyPermission.CAMERA), options.permissions)
        assertEquals(PrivacyDotScope.ALL_ISLANDS, options.dotScope)
        assertEquals(PrivacyDotGeometry.DEFAULT, options.dotGeometry)
        assertFalse(options.autoYieldEnabled)
        assertEquals(saved, options.encode())
    }

    @Test
    fun switchingModesKeepsTheSettingButOnlyIndependentModeUsesIt() {
        val options = PrivacyIslandOptions(mode = PrivacyIslandMode.INDEPENDENT, autoYield = true)
        val attached = PrivacyIslandOptions.decode(options.copy(mode = PrivacyIslandMode.ATTACHED).encode())

        assertEquals(options, PrivacyIslandOptions.decode(options.encode()))
        assertTrue(options.autoYieldEnabled)
        assertTrue(attached.autoYield)
        assertFalse(attached.autoYieldEnabled)
        assertTrue(attached.copy(mode = PrivacyIslandMode.INDEPENDENT).autoYieldEnabled)
    }

    @Test
    fun signedOffsetsAndSizeRoundTripWithBothAutoYieldSettings() {
        val geometry = PrivacyDotGeometry(offsetXDp = -10, offsetYDp = 5, sizePercent = 30)
        for (autoYield in listOf(false, true)) {
            val options = PrivacyIslandOptions(
                mode = PrivacyIslandMode.INDEPENDENT,
                autoYield = autoYield,
                dotGeometry = geometry,
            )

            assertEquals(options, PrivacyIslandOptions.decode(options.encode()))
        }
    }

    @Test
    fun invalidOrOutOfRangeGeometryUsesDefaultsOrSliderLimits() {
        val saved = PrivacyIslandOptions(autoYield = true).encode()
        val options = PrivacyIslandOptions.decode("$saved|-30,9,160")

        assertEquals(PrivacyDotGeometry(offsetXDp = -10, offsetYDp = 6, sizePercent = 150), options.dotGeometry)
        assertEquals(PrivacyDotGeometry.DEFAULT, PrivacyIslandOptions.decode("$saved|,,").dotGeometry)
    }

    @Test
    fun takeoverDurationRoundTripsAndClampsSafely() {
        val custom = PrivacyIslandOptions(takeoverDurationSeconds = 9)
        val decoded = PrivacyIslandOptions.decode(custom.encode())
        assertEquals(9, decoded.takeoverDurationSeconds)
        assertEquals(9_000L, decoded.takeoverDurationMs)

        val base = PrivacyIslandOptions().encode()
        assertEquals(
            PrivacyIslandOptions.DEFAULT_TAKEOVER_DURATION_SECONDS,
            PrivacyIslandOptions.decode(base).takeoverDurationSeconds,
        )
        assertEquals(
            PrivacyIslandOptions.TAKEOVER_DURATION_RANGE.last,
            PrivacyIslandOptions.decode("$base|false|0,0,100|99").takeoverDurationSeconds,
        )
        assertEquals(
            PrivacyIslandOptions.TAKEOVER_DURATION_RANGE.first,
            PrivacyIslandOptions.decode("$base|false|0,0,100|0").takeoverDurationSeconds,
        )
    }
}
