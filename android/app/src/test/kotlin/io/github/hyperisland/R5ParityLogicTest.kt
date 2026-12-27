package io.github.hyperisland

import io.github.hyperisland.compose.page.shouldShowOfficialChangelogDownload
import io.github.hyperisland.compose.service.BackupValueSanitizer
import io.github.hyperisland.data.RemotePrefsRouting
import io.github.hyperisland.utils.DuoBatteryRingCache
import io.github.hyperisland.utils.DuoIslandBatteryPolicy
import io.github.hyperisland.xposed.hook.SystemUI.BackGround.NoContentCleanupPolicy
import io.github.hyperisland.xposed.hook.SystemUI.LiqudGlass.LiquidGlassEdgeHighlight
import io.github.hyperisland.xposed.hook.SystemUI.LiqudGlass.Os4LiquidGlassBackdrop
import io.github.hyperisland.xposed.hook.SystemUI.LiqudGlass.PassWindowBlurKeepAlivePolicy
import io.github.hyperisland.xposed.hook.SystemUI.extensions.HotspotClientCountTracker
import io.github.hyperisland.xposed.hook.SystemUI.extensions.HotspotPollingPolicy
import io.github.hyperisland.xposed.hook.SystemUI.extensions.HotspotTrafficParser
import io.github.hyperisland.xposed.hook.SystemUI.extensions.SmoothIslandMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class R5ParityLogicTest {

    @Test
    fun smoothIslandMathSupportsExtendedRangeAndClampsCornerRounding() {
        assertEquals(0f, SmoothIslandMath.clampSmoothing(-0.5f), 0.0001f)
        assertEquals(1.5f, SmoothIslandMath.clampSmoothing(2.5f), 0.0001f)
        assertNull(SmoothIslandMath.computeEffectiveCorner(120f, 40f, 20f, 0f))
        assertNull(SmoothIslandMath.computeEffectiveCorner(120f, 40f, 2f, 1.0f))

        val capsule = SmoothIslandMath.computeEffectiveCorner(120f, 40f, 20f, 1.5f)
        assertNotNull(capsule)
        assertEquals(1.0f, capsule!!.smoothing, 0.0001f)
        assertEquals(20f, capsule.radius, 0.0001f)

        // Outline clipping & background drawing share the exact 0.35*minHalf transition ramp:
        // for height=40 (minHalf=20), transitionFloor=7f -> radius=6f returns null, radius=10f returns valid corner.
        assertNull(SmoothIslandMath.computeEffectiveCorner(120f, 40f, 6f, 1.2f))
        val midTransition = SmoothIslandMath.computeEffectiveCorner(120f, 40f, 13f, 1.4f)
        assertNotNull(midTransition)
        assertTrue(midTransition!!.smoothing in 0f..1f)
        assertTrue(midTransition.radius > 13f && midTransition.radius <= 20f)
    }

    @Test
    fun noContentCleanupPreservesNonSoftGlassBackgroundAndCleansSoftGlass() {
        var releaseCount = 0
        var clearSoftOuterCount = 0
        var deactivateOuterCount = 0

        // Non-SoftGlass (Gaussian / Liquid Glass / default): MUST only deactivate outer blur, never clear drawable.
        NoContentCleanupPolicy.dispatch(
            leavingSoft = false,
            onReleaseSoftGlass = { releaseCount++ },
            onClearSoftOuter = { clearSoftOuterCount++ },
            onDeactivateOuter = { deactivateOuterCount++ },
        )
        assertEquals(0, releaseCount)
        assertEquals(0, clearSoftOuterCount)
        assertEquals(1, deactivateOuterCount)

        // SoftGlass: MUST release concrete SoftGlass and clear outer drawable.
        NoContentCleanupPolicy.dispatch(
            leavingSoft = true,
            onReleaseSoftGlass = { releaseCount++ },
            onClearSoftOuter = { clearSoftOuterCount++ },
            onDeactivateOuter = { deactivateOuterCount++ },
        )
        assertEquals(1, releaseCount)
        assertEquals(1, clearSoftOuterCount)
        assertEquals(1, deactivateOuterCount)

        // SoftGlass fallback: if clearOuterForSoftGlass throws, falls back to deactivateOuterBlur.
        NoContentCleanupPolicy.dispatch(
            leavingSoft = true,
            onReleaseSoftGlass = { releaseCount++ },
            onClearSoftOuter = { throw IllegalStateException("test") },
            onDeactivateOuter = { deactivateOuterCount++ },
        )
        assertEquals(2, releaseCount)
        assertEquals(2, deactivateOuterCount)
    }

    @Test
    fun duoBatteryRingCacheReusesInstanceUntilKeyChanges() {
        val cache = DuoBatteryRingCache<Any>()
        var created = 0
        val first = cache.getOrCreate(80, 0xFFFFFFFF.toInt(), 0x4DFFFFFF) {
            created++
            Any()
        }
        val second = cache.getOrCreate(80, 0xFFFFFFFF.toInt(), 0x4DFFFFFF) {
            created++
            Any()
        }
        assertSame(first, second)
        assertEquals(1, created)

        val levelChanged = cache.getOrCreate(79, 0xFFFFFFFF.toInt(), 0x4DFFFFFF) {
            created++
            Any()
        }
        assertTrue(first !== levelChanged)
        assertEquals(2, created)

        val colorChanged = cache.getOrCreate(79, 0xFF34C759.toInt(), 0x4DFFFFFF) {
            created++
            Any()
        }
        assertTrue(levelChanged !== colorChanged)
        assertEquals(3, created)
    }

    @Test
    fun hotspotTrafficParserReadsHotspotInterfacesAndDegradesSafely() {
        val sample = """
            Inter-|   Receive                                                |  Transmit
             face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
                lo: 1234567     100    0    0    0     0          0         0  1234567     100    0    0    0     0       0          0
             wlan0: 9999999    9000    0    0    0     0          0         0  8888888    8000    0    0    0     0       0          0
               ap0:   10000      50    0    0    0     0          0         0    25000      60    0    0    0     0       0          0
        """.trimIndent()
        assertEquals(35_000L, HotspotTrafficParser.parseHotspotTotalBytes(sample))

        val swlanSample = """
            Inter-|   Receive |  Transmit
             face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed
             wlan0: 50000 1 0 0 0 0 0 0 60000 1 0 0 0 0 0 0
            swlan0: 1024 1 0 0 0 0 0 0 2048 1 0 0 0 0 0 0
        """.trimIndent()
        assertEquals(3_072L, HotspotTrafficParser.parseHotspotTotalBytes(swlanSample))

        val wlan2Sample = """
            Inter-|   Receive |  Transmit
             face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed
             wlan0: 50000 1 0 0 0 0 0 0 60000 1 0 0 0 0 0 0
             wlan2: 4096 2 0 0 0 0 0 0 8192 2 0 0 0 0 0 0
        """.trimIndent()
        assertEquals(12_288L, HotspotTrafficParser.parseHotspotTotalBytes(wlan2Sample))

        // First-tick spike guard: elapsedMs < 500L must not divide into an artificial spike.
        assertEquals(0L, HotspotTrafficParser.computeSpeedBps(deltaBytes = 50_000L, elapsedMs = 10L, previousSpeedBps = null))
        assertEquals(1024L, HotspotTrafficParser.computeSpeedBps(deltaBytes = 50_000L, elapsedMs = 200L, previousSpeedBps = 1024L))
        assertEquals(20_000L, HotspotTrafficParser.computeSpeedBps(deltaBytes = 40_000L, elapsedMs = 2000L, previousSpeedBps = 0L))

        // Signature deduplication stability & sensitivity.
        val sig1 = HotspotTrafficParser.buildSignature(true, "clients", "speed", "2", "12KB/s", "#34C759", true)
        val sig2 = HotspotTrafficParser.buildSignature(true, "clients", "speed", "2", "12KB/s", "#34C759", true)
        val sig3 = HotspotTrafficParser.buildSignature(true, "clients", "speed", "3", "12KB/s", "#34C759", true)
        assertEquals(sig1, sig2)
        assertFalse(sig1 == sig3)

        // No hotspot interface present -> must return null instead of reading wlan0/rmnet0.
        val noHotspot = """
            Inter-|   Receive |  Transmit
             face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed
             wlan0: 50000 1 0 0 0 0 0 0 60000 1 0 0 0 0 0 0
        """.trimIndent()
        assertNull(HotspotTrafficParser.parseHotspotTotalBytes(noHotspot))
        assertEquals("--", HotspotTrafficParser.formatSpeed(null))
        assertEquals("--", HotspotTrafficParser.formatBytes(null))
        assertEquals("2KB/s", HotspotTrafficParser.formatSpeed(2048L))
        assertEquals("1.5MB", HotspotTrafficParser.formatBytes(1572864L))
        assertEquals(35_000L, HotspotTrafficParser.parseHotspotTotalBytes(sample.lineSequence()))

        assertTrue(HotspotPollingPolicy.shouldPoll(featureEnabled = true, hotspotActive = true, screenInteractive = true))
        assertFalse(HotspotPollingPolicy.shouldPoll(featureEnabled = true, hotspotActive = true, screenInteractive = false))
        assertFalse(HotspotPollingPolicy.shouldPoll(featureEnabled = true, hotspotActive = false, screenInteractive = true))
        assertFalse(HotspotPollingPolicy.shouldPoll(featureEnabled = false, hotspotActive = true, screenInteractive = true))
    }

    @Test
    fun hotspotClientCountTrackerHandlesDualBandBridgedSoftAp() {
        val tracker = HotspotClientCountTracker()
        assertEquals(-1, tracker.currentCount())

        // 2-arg-only ROM fallback: sums clients across 2.4GHz + 5GHz SoftAP instances.
        tracker.onInstanceClients("wlan1_2g", 1)
        tracker.onInstanceClients("wlan1_5g", 2)
        assertEquals(3, tracker.currentCount())

        // Removing an instance reduces the sum cleanly.
        tracker.onInstanceRemoved("wlan1_2g")
        assertEquals(2, tracker.currentCount())

        // Once 1-arg aggregate arrives, subsequent 2-arg per-band callbacks must NOT clobber it.
        tracker.onAggregateClients(3)
        tracker.onInstanceClients("wlan1_5g", 1)
        assertEquals(3, tracker.currentCount())

        // Reset clears both streams.
        tracker.reset()
        assertEquals(-1, tracker.currentCount())
    }

    @Test
    fun allSixteenNewPrefKeysRouteToCorePrefs() {
        val newKeys = listOf(
            "pref_hotspot_island",
            "pref_hotspot_show_when_empty",
            "pref_hotspot_left_mode",
            "pref_hotspot_right_mode",
            "pref_hotspot_icon_color",
            "pref_status_bar_hide_all",
            "pref_status_bar_icon_scale",
            "pref_status_bar_icon_offset_x",
            "pref_island_outline_style",
            "pref_island_outline_width_tenths",
            "pref_island_outline_alpha",
            "pref_island_balance_auto_fill",
            "pref_default_app_island_strategy",
            "pref_keep_island_duo_mode",
            "pref_cat_den_outer_glow",
            "pref_cat_den_outer_glow_color",
        )
        newKeys.forEach { key ->
            assertNull("Expected $key in CORE_PREF_KEYS", RemotePrefsRouting.shardIndexForKey(key))
            assertEquals(RemotePrefsRouting.CORE_NAME, RemotePrefsRouting.nameForKey(key))
        }
    }

    @Test
    fun backupValueSanitizerClampsValidValuesAndSkipsCorruptedEntries() {
        assertEquals(1.5, BackupValueSanitizer.sanitizePrimitive("pref_smooth_island_smoothing", 3.0))
        assertNull(BackupValueSanitizer.sanitizePrimitive("pref_smooth_island_smoothing", Double.NaN))
        assertNull(BackupValueSanitizer.sanitizePrimitive("pref_smooth_island_smoothing", "bad"))

        assertEquals(130L, BackupValueSanitizer.sanitizePrimitive("pref_status_bar_icon_scale", 200))
        assertEquals(70L, BackupValueSanitizer.sanitizePrimitive("pref_status_bar_icon_scale", 10))
        assertEquals(-24L, BackupValueSanitizer.sanitizePrimitive("pref_status_bar_icon_offset_x", -50))
        assertEquals(20L, BackupValueSanitizer.sanitizePrimitive("pref_island_outline_width_tenths", 99))
        assertEquals(10L, BackupValueSanitizer.sanitizePrimitive("pref_island_outline_alpha", 2))
        assertNull(BackupValueSanitizer.sanitizePrimitive("pref_status_bar_hide_all", "true"))
        assertNull(BackupValueSanitizer.sanitizePrimitive("any_key", null))
        assertNull(BackupValueSanitizer.sanitizePrimitive("any_key", listOf(1, 2)))

        assertEquals("#34C759", BackupValueSanitizer.sanitizePrimitive("pref_hotspot_icon_color", " #34C759 "))
        assertEquals("", BackupValueSanitizer.sanitizePrimitive("pref_hotspot_icon_color", ""))
        assertNull(BackupValueSanitizer.sanitizePrimitive("pref_hotspot_icon_color", "not-a-color"))
        assertEquals("#FF0096FF", BackupValueSanitizer.sanitizePrimitive("pref_cat_den_outer_glow_color", "#FF0096FF"))
        assertNull(BackupValueSanitizer.sanitizePrimitive("pref_cat_den_outer_glow_color", "#123"))
        assertEquals("messaging_only", BackupValueSanitizer.sanitizePrimitive("pref_default_app_island_strategy", "messaging_only"))
        assertNull(BackupValueSanitizer.sanitizePrimitive("pref_default_app_island_strategy", "unknown"))
        assertEquals("crisp_white", BackupValueSanitizer.sanitizePrimitive("pref_island_outline_style", "crisp_white"))
        assertNull(BackupValueSanitizer.sanitizePrimitive("pref_island_outline_style", "neon"))
    }

    @Test
    fun changelogDownloadHiddenForForkBuildsOnly() {
        assertFalse(shouldShowOfficialChangelogDownload("3.3.9-ios.5"))
        assertFalse(shouldShowOfficialChangelogDownload("3.3.9-ios.4"))
        assertFalse(shouldShowOfficialChangelogDownload("3.3.7-ios.4"))
        assertTrue(shouldShowOfficialChangelogDownload("3.3.9"))
        assertTrue(shouldShowOfficialChangelogDownload("3.3.8"))
    }

    @Test
    fun duoIslandBatteryPolicyHandlesLowBatteryRedRingAndContrast() {
        assertTrue(DuoIslandBatteryPolicy.isLowBattery(9))
        assertTrue(DuoIslandBatteryPolicy.isLowBattery(0))
        assertFalse(DuoIslandBatteryPolicy.isLowBattery(10))
        assertFalse(DuoIslandBatteryPolicy.isLowBattery(85))

        assertEquals(
            DuoIslandBatteryPolicy.COLOR_LOW_BATTERY_RED,
            DuoIslandBatteryPolicy.ringColor(level = 9, isCharging = false, darkBackground = true),
        )
        assertEquals(
            DuoIslandBatteryPolicy.COLOR_LOW_BATTERY_RED,
            DuoIslandBatteryPolicy.ringColor(level = 5, isCharging = true, darkBackground = false),
        )
        assertEquals(
            DuoIslandBatteryPolicy.COLOR_CHARGING_GREEN,
            DuoIslandBatteryPolicy.ringColor(level = 10, isCharging = true, darkBackground = true),
        )
        assertEquals(
            DuoIslandBatteryPolicy.COLOR_ON_DARK,
            DuoIslandBatteryPolicy.ringColor(level = 60, isCharging = false, darkBackground = true),
        )
        assertEquals(
            DuoIslandBatteryPolicy.COLOR_ON_LIGHT,
            DuoIslandBatteryPolicy.ringColor(level = 60, isCharging = false, darkBackground = false),
        )
        assertEquals("09:05", DuoIslandBatteryPolicy.formatTime(9, 5))
        assertEquals(180f, DuoIslandBatteryPolicy.ringSweepAngle(50), 0.001f)

        // Default pure-black stock island MUST stay darkBg=true even on white apps (statusBarTintIsLight=false).
        assertTrue(
            DuoIslandBatteryPolicy.resolveDarkBackground(
                hasCustomSurface = false,
                islandTextColorMode = DuoIslandBatteryPolicy.TEXT_COLOR_FOLLOW_STATUS_BAR,
                statusBarTintIsLight = false,
            ),
        )
        assertFalse(
            DuoIslandBatteryPolicy.usesStatusBarTintAdaptation(
                hasCustomSurface = false,
                islandTextColorMode = DuoIslandBatteryPolicy.TEXT_COLOR_FOLLOW_STATUS_BAR,
            ),
        )
        // Custom glass/background + follow_status_bar on white app -> darkBg=false (dark ring on light glass).
        assertFalse(
            DuoIslandBatteryPolicy.resolveDarkBackground(
                hasCustomSurface = true,
                islandTextColorMode = DuoIslandBatteryPolicy.TEXT_COLOR_FOLLOW_STATUS_BAR,
                statusBarTintIsLight = false,
            ),
        )
        assertTrue(
            DuoIslandBatteryPolicy.usesStatusBarTintAdaptation(
                hasCustomSurface = true,
                islandTextColorMode = DuoIslandBatteryPolicy.TEXT_COLOR_FOLLOW_STATUS_BAR,
            ),
        )
        // Custom surface + explicit black text -> darkBg=false.
        assertFalse(
            DuoIslandBatteryPolicy.resolveDarkBackground(
                hasCustomSurface = true,
                islandTextColorMode = DuoIslandBatteryPolicy.TEXT_COLOR_BLACK,
                statusBarTintIsLight = true,
            ),
        )
        // Custom liquid glass + follow_background on light region -> darkBg=false (dark ring on light glass).
        assertFalse(
            DuoIslandBatteryPolicy.resolveDarkBackground(
                hasCustomSurface = true,
                islandTextColorMode = DuoIslandBatteryPolicy.TEXT_COLOR_FOLLOW_BACKGROUND,
                statusBarTintIsLight = true,
                regionDark = false,
            ),
        )
        assertTrue(
            DuoIslandBatteryPolicy.resolveDarkBackground(
                hasCustomSurface = true,
                islandTextColorMode = DuoIslandBatteryPolicy.TEXT_COLOR_FOLLOW_BACKGROUND,
                statusBarTintIsLight = false,
                regionDark = true,
            ),
        )
        assertTrue(
            DuoIslandBatteryPolicy.usesBackgroundAdaptation(
                hasCustomSurface = true,
                islandTextColorMode = DuoIslandBatteryPolicy.TEXT_COLOR_FOLLOW_BACKGROUND,
            ),
        )
        assertFalse(
            DuoIslandBatteryPolicy.usesBackgroundAdaptation(
                hasCustomSurface = false,
                islandTextColorMode = DuoIslandBatteryPolicy.TEXT_COLOR_FOLLOW_BACKGROUND,
            ),
        )
        // Custom surface + invert_background on dark region -> darkBg=false; on light region -> darkBg=true.
        assertFalse(
            DuoIslandBatteryPolicy.resolveDarkBackground(
                hasCustomSurface = true,
                islandTextColorMode = DuoIslandBatteryPolicy.TEXT_COLOR_INVERT_BACKGROUND,
                statusBarTintIsLight = true,
                regionDark = true,
            ),
        )
        assertTrue(
            DuoIslandBatteryPolicy.resolveDarkBackground(
                hasCustomSurface = true,
                islandTextColorMode = DuoIslandBatteryPolicy.TEXT_COLOR_INVERT_BACKGROUND,
                statusBarTintIsLight = false,
                regionDark = false,
            ),
        )
    }

    @Test
    fun passWindowBlurKeepAliveCoversBothSoftGlassAndOs4LiquidGlassBackdrop() {
        assertTrue(PassWindowBlurKeepAlivePolicy.BACKDROP_HANDOFF_TIMEOUT_MS >= 1000L)

        // SystemUI close requests (requested = false) must be kept alive when either renderer is active.
        assertTrue(
            PassWindowBlurKeepAlivePolicy.shouldKeepPassBlur(
                requested = false,
                hasSoftGlassRendering = true,
                hasLiquidBackdropActive = false,
            ),
        )
        assertTrue(
            PassWindowBlurKeepAlivePolicy.shouldKeepPassBlur(
                requested = false,
                hasSoftGlassRendering = false,
                hasLiquidBackdropActive = true,
            ),
        )
        assertFalse(
            PassWindowBlurKeepAlivePolicy.shouldKeepPassBlur(
                requested = false,
                hasSoftGlassRendering = false,
                hasLiquidBackdropActive = false,
            ),
        )
        // Native enable requests (requested = true) are never rewritten as keep-alive overrides.
        assertFalse(
            PassWindowBlurKeepAlivePolicy.shouldKeepPassBlur(
                requested = true,
                hasSoftGlassRendering = true,
                hasLiquidBackdropActive = true,
            ),
        )

        // External release must wait until neither renderer is active and SystemUI does not own the sampler.
        assertTrue(
            PassWindowBlurKeepAlivePolicy.shouldReleaseRetainedPassBlur(
                hasSoftGlassRendering = false,
                hasLiquidBackdropActive = false,
                isSystemOwned = false,
            ),
        )
        assertFalse(
            PassWindowBlurKeepAlivePolicy.shouldReleaseRetainedPassBlur(
                hasSoftGlassRendering = true,
                hasLiquidBackdropActive = false,
                isSystemOwned = false,
            ),
        )
        assertFalse(
            PassWindowBlurKeepAlivePolicy.shouldReleaseRetainedPassBlur(
                hasSoftGlassRendering = false,
                hasLiquidBackdropActive = true,
                isSystemOwned = false,
            ),
        )
        assertFalse(
            PassWindowBlurKeepAlivePolicy.shouldReleaseRetainedPassBlur(
                hasSoftGlassRendering = false,
                hasLiquidBackdropActive = false,
                isSystemOwned = true,
            ),
        )
    }

    @Test
    fun liquidGlassShadersUnpremultiplyBackdropAlphaAndRenderDarkOppositeShadow() {
        val backdrop = Os4LiquidGlassBackdrop.BACKDROP_SHADER
        assertTrue(backdrop.contains("color.rgb / color.a"))
        assertTrue(backdrop.contains("return half4(tinted, half(1.0));"))

        val edge = LiquidGlassEdgeHighlight.SDR_EDGE_SHADER
        assertFalse(edge.contains("float3(0.92, 0.96, 1.0)"))
        assertTrue(edge.contains("float3(0.04, 0.06, 0.10)"))
    }
}
