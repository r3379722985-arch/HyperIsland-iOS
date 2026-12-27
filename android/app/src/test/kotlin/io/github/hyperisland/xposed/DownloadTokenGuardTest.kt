package io.github.hyperisland.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadTokenGuardTest {
    @Test fun emptyOrMissingTokenNeverPasses() {
        val guard = DownloadTokenGuard()
        assertFalse(guard.validate(null))
        assertFalse(guard.validate(""))
        assertFalse(guard.validate("wrong-token"))
    }

    @Test fun tokenIs256BitAndReusableWithinTtl() {
        val guard = DownloadTokenGuard(ttlMs = 10_000, graceMs = 1_000, initialNowMs = 0L)
        val token = guard.token(nowMs = 0)
        assertEquals(64, token.length) // 32 字节 hex = 256 bit
        // 按钮需多次点击：TTL 内可复用，不是一次性。
        assertTrue(guard.validate(token, nowMs = 100))
        assertTrue(guard.validate(token, nowMs = 200))
        assertTrue(guard.validate(token, nowMs = 9_999))
    }

    @Test fun expiredTokenRejectedAndRotatedWithGrace() {
        val guard = DownloadTokenGuard(ttlMs = 10_000, graceMs = 1_000, initialNowMs = 0L)
        val old = guard.token(nowMs = 0)
        // 过期且未轮换：拒绝。
        assertFalse(guard.validate(old, nowMs = 10_001))
        // 下一次创建 PendingIntent 时轮换，旧令牌宽限期内仍可用，宽限后拒绝。
        val fresh = guard.token(nowMs = 10_001)
        assertFalse(old == fresh)
        assertTrue(guard.validate(fresh, nowMs = 10_002))
        assertTrue(guard.validate(old, nowMs = 10_500))
        assertFalse(guard.validate(old, nowMs = 11_002))
    }
}
