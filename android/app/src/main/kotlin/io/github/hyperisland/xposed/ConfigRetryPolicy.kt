package io.github.hyperisland.xposed

/**
 * ConfigManager 初始化/分片加载失败的指数退避策略。
 *
 * 1s → 2s → 4s → 8s → 16s → 30s（封顶），最多重试 [MAX_ATTEMPTS] 次；
 * 仍失败就等 USER_UNLOCKED 广播或下一次 init 触发，不在 SystemUI 里无限重试。
 */
internal object ConfigRetryPolicy {
    const val MAX_ATTEMPTS = 8
    const val BASE_DELAY_MS = 1_000L
    const val MAX_DELAY_MS = 30_000L

    /** 第 [attempt] 次重试（从 0 起）前应等待的毫秒数。 */
    fun delayMs(attempt: Int): Long {
        val shift = attempt.coerceIn(0, 5)
        return minOf(MAX_DELAY_MS, BASE_DELAY_MS shl shift)
    }

    fun shouldRetry(attempt: Int): Boolean = attempt in 0 until MAX_ATTEMPTS
}
