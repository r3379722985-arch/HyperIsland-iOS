package io.github.hyperisland.compose.service

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateServiceTest {
    @Test
    fun forkBuildVersionsAreDetectedAndSkipUpstreamUpdateChecks() = runBlocking {
        assertTrue(UpdateService.isForkBuild("3.3.7-ios.4"))
        assertTrue(UpdateService.isForkBuild("3.3.7-custom"))
        assertFalse(UpdateService.isForkBuild("3.3.7"))
        assertFalse(UpdateService.isForkBuild("3.3.9"))

        assertNull(UpdateService.fetchIfNewer("3.3.7-ios.4"))
    }

    @Test
    fun semanticVersionComparisonStillWorksForUpstreamVersions() {
        assertTrue(UpdateService.isNewer("3.3.9", "3.3.7"))
        assertTrue(UpdateService.isNewer("3.4.0", "3.3.9"))
        assertFalse(UpdateService.isNewer("3.3.7", "3.3.7"))
        assertFalse(UpdateService.isNewer("3.3.6", "3.3.7"))
    }
}
