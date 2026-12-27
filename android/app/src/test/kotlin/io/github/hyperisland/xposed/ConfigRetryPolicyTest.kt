package io.github.hyperisland.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfigRetryPolicyTest {

    @Test
    fun delayDoublesAndCaps() {
        assertEquals(1_000L, ConfigRetryPolicy.delayMs(0))
        assertEquals(2_000L, ConfigRetryPolicy.delayMs(1))
        assertEquals(4_000L, ConfigRetryPolicy.delayMs(2))
        assertEquals(8_000L, ConfigRetryPolicy.delayMs(3))
        assertEquals(16_000L, ConfigRetryPolicy.delayMs(4))
        assertEquals(30_000L, ConfigRetryPolicy.delayMs(5))
        assertEquals(30_000L, ConfigRetryPolicy.delayMs(100))
        assertEquals(1_000L, ConfigRetryPolicy.delayMs(-3))
    }

    @Test
    fun retriesAreBounded() {
        assertTrue(ConfigRetryPolicy.shouldRetry(0))
        assertTrue(ConfigRetryPolicy.shouldRetry(ConfigRetryPolicy.MAX_ATTEMPTS - 1))
        assertFalse(ConfigRetryPolicy.shouldRetry(ConfigRetryPolicy.MAX_ATTEMPTS))
        assertFalse(ConfigRetryPolicy.shouldRetry(-1))
    }
}
