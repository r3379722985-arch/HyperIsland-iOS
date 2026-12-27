package io.github.hyperisland.homeassistant

import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * HA 的 TLS 校验门：系统证书链 + 主机名校验，失败时再看用户确认过的指纹。
 *
 * 裸 [javax.net.ssl.SSLSocket] 默认只校验证书链、不校验主机名（Android 官方文档明确
 * 要求应用自己做主机名校验），所以这里在握手后、发送任何应用数据（WS 握手与 HA 令牌）
 * 之前统一判定。自定义 TrustManager 只负责记录系统链校验结果与对端证书，
 * 不直接放行：[verify] 返回拒绝时调用方必须立刻关 socket，此时令牌还没发出去。
 * 这不是 trust-all —— 未确认的自签证书拿不到任何应用层数据。
 */
internal class HaTlsGate(private val storedPin: HaCertPin?) {

    @Volatile private var chainValid = false
    @Volatile private var leaf: X509Certificate? = null

    private val defaultTrustManager: X509TrustManager = run {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(null as KeyStore?)
        factory.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private val recordingTrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) {
            defaultTrustManager.checkClientTrusted(chain, authType)
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            leaf = chain.firstOrNull()
            chainValid = try {
                defaultTrustManager.checkServerTrusted(chain, authType)
                true
            } catch (_: CertificateException) {
                false
            }
            // 不在这里抛异常：判定统一走 verify()，以便区分首次确认/变更/过期，
            // 并保证拒绝发生在发送令牌之前。verify() 不通过时调用方关连接。
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> =
            defaultTrustManager.acceptedIssuers
    }

    fun socketFactory(): SSLSocketFactory {
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<TrustManager>(recordingTrustManager), null)
        return context.socketFactory
    }

    /**
     * 握手完成后调用。[session] 用于主机名校验；对端指纹取 TrustManager 记录的叶证书。
     */
    fun verify(host: String, port: Int, session: SSLSession): HaCertPinning.Decision {
        val certificate = leaf
        val hostnameValid = certificate != null &&
            HttpsURLConnection.getDefaultHostnameVerifier().verify(host, session)
        val certValidNow = certificate != null &&
            runCatching { certificate.checkValidity() }.isSuccess
        return HaCertPinning.decide(
            chainValid = chainValid,
            hostnameValid = hostnameValid,
            certValidNow = certValidNow,
            stored = storedPin,
            host = host,
            port = port,
            presentedFingerprint = certificate?.let(HaCertPinning::fingerprintOf),
        )
    }

    /** [verify] 不通过时构造给用户看的挑战信息；拿不到证书时返回 null。 */
    fun challenge(
        host: String,
        port: Int,
        decision: HaCertPinning.Decision,
    ): HaCertChallenge? {
        val certificate = leaf ?: return null
        val fingerprint = HaCertPinning.fingerprintOf(certificate)
        val applicable = storedPin?.takeIf {
            it.host.equals(host, ignoreCase = true) && it.port == port
        }
        return HaCertChallenge(
            host = host,
            port = port,
            fingerprint = fingerprint,
            changed = decision == HaCertPinning.Decision.CHANGED,
            previousFingerprint = applicable?.fingerprint,
            expired = decision == HaCertPinning.Decision.EXPIRED,
        )
    }

    fun isAccepted(decision: HaCertPinning.Decision): Boolean =
        decision == HaCertPinning.Decision.ACCEPT_SYSTEM ||
            decision == HaCertPinning.Decision.ACCEPT_PINNED
}
