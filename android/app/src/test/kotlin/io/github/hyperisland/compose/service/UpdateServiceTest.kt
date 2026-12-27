package io.github.hyperisland.compose.service

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateServiceTest {
    @Test
    fun forkClassificationDistinguishesIosModFromCustomThirdPartyBuilds() = runBlocking {
        assertTrue(UpdateService.isForkBuild("3.3.9-ios.6"))
        assertTrue(UpdateService.isForkBuild("3.3.7-custom"))
        assertFalse(UpdateService.isForkBuild("3.3.9"))

        assertTrue(UpdateService.isIosModBuild("3.3.9-ios.6"))
        assertTrue(UpdateService.isIosModBuild("v3.3.9-ios.5"))
        assertFalse(UpdateService.isIosModBuild("3.3.9"))
        assertFalse(UpdateService.isIosModBuild("3.3.7-custom"))

        assertTrue(UpdateService.supportsOnlineUpdateCheck("3.3.9-ios.6"))
        assertTrue(UpdateService.supportsOnlineUpdateCheck("3.3.9"))
        assertFalse(UpdateService.supportsOnlineUpdateCheck("3.3.7-custom"))

        // Custom unknown forks still skip online release requests immediately.
        assertNull(UpdateService.fetchIfNewer("3.3.7-custom"))
    }

    @Test
    fun semanticVersionComparisonHandlesUpstreamAndIosModRevisions() {
        assertTrue(UpdateService.isNewer("3.3.9", "3.3.7"))
        assertTrue(UpdateService.isNewer("3.4.0", "3.3.9"))
        assertFalse(UpdateService.isNewer("3.3.7", "3.3.7"))
        assertFalse(UpdateService.isNewer("3.3.6", "3.3.7"))

        // iOS mod revision comparison
        assertTrue(UpdateService.isNewer("3.3.9-ios.6", "3.3.9-ios.5"))
        assertTrue(UpdateService.isNewer("v3.3.9-ios.10", "3.3.9-ios.9"))
        assertTrue(UpdateService.isNewer("3.4.0-ios.1", "3.3.9-ios.6"))
        assertFalse(UpdateService.isNewer("3.3.9-ios.5", "3.3.9-ios.5"))
        assertFalse(UpdateService.isNewer("3.3.9-ios.4", "3.3.9-ios.5"))
        assertFalse(UpdateService.isNewer("3.3.9", "3.3.9-ios.5"))
    }
}
