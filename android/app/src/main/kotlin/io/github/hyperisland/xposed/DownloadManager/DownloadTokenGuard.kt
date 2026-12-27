package io.github.hyperisland.xposed

import java.security.MessageDigest
import java.security.SecureRandom

/**
 * 下载控制广播令牌（纯 JVM，可单测）。
 *
 * 背景核查：receiver 注册在宿主包进程（DownloadHook 注入的下载管理器进程），
 * 通知按钮 PendingIntent 也在同一宿主包进程创建、由 SystemUI 以创建者身份触发，
 * 因此 receiver 可用 RECEIVER_NOT_EXPORTED + Intent.setPackage(宿主包名) 挡住
 * 其他应用。令牌是第二道防线（同 uid / 宿主自身伪造）。
 *
 * 按钮需要多次点击（暂停→继续→取消、暂停覆盖通知的继续/取消），令牌不能一次性：
 * TTL 内可复用，过期后下一次创建 PendingIntent 时轮换；轮换后旧令牌保留
 * [GRACE_MS] 宽限，避免已发出的通知按钮立刻失效。进程重启后令牌重新生成，
 * 旧通知按钮自然失效，通知重建时换新。
 */
internal class DownloadTokenGuard(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val graceMs: Long = GRACE_MS,
    private val random: SecureRandom = SecureRandom(),
    initialNowMs: Long = System.currentTimeMillis(),
) {
    private var current: String = newToken()
    private var issuedAtMs: Long = initialNowMs
    private var previous: String? = null
    private var previousValidUntilMs: Long = 0L

    /** 取当前令牌（写入 PendingIntent）；过期或时钟回拨则轮换。 */
    @Synchronized
    fun token(nowMs: Long = System.currentTimeMillis()): String {
        if (nowMs < issuedAtMs || nowMs - issuedAtMs > ttlMs) {
            previous = current
            previousValidUntilMs = nowMs + graceMs
            current = newToken()
            issuedAtMs = nowMs
        }
        return current
    }

    /**
     * 常数时间比较；空/缺失令牌永不放行。TTL 内可多次使用（按钮多次点击），
     * 过期令牌（且不在轮换宽限内）拒绝。
     */
    @Synchronized
    fun validate(candidate: String?, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (candidate.isNullOrEmpty()) return false
        if (nowMs >= issuedAtMs && nowMs - issuedAtMs <= ttlMs && constantTimeEquals(candidate, current)) {
            return true
        }
        val prev = previous ?: return false
        return nowMs <= previousValidUntilMs && constantTimeEquals(candidate, prev)
    }

    private fun newToken(): String {
        val bytes = ByteArray(32) // 256 bit
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun constantTimeEquals(a: String, b: String): Boolean =
        MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

    companion object {
        /** 72 小时：覆盖长时间暂停后点继续，又不让令牌无限期有效。 */
        const val DEFAULT_TTL_MS = 72L * 60 * 60 * 1000
        const val GRACE_MS = 60L * 60 * 1000
    }
}
