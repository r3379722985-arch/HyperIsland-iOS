package io.github.hyperisland.homeassistant

import java.security.MessageDigest
import java.security.cert.X509Certificate

/**
 * Home Assistant 自签证书的单主机指纹锁定（TOFU）。
 *
 * 判定原则：
 * - 系统证书链与主机名都校验通过时直接放行，不依赖指纹（CA 证书正常轮换不受影响）；
 * - 任一校验不通过（自签、主机名不匹配等）时，只有与用户此前确认过的指纹完全一致才放行；
 * - 没有已确认指纹时要求用户首次确认；指纹与已确认的不一致时按「证书已变更」警告；
 * - 证书已过期/未生效时一律拒绝，确认过的指纹也不能放行。
 *
 * 只存一个主机的指纹：换了 HA 地址后旧指纹不适用，会重新走首次确认并覆盖。
 * 存储键故意不用 `pref_` 前缀（见 [HomeAssistantContract.PREF_CERT_PIN]），
 * 这样预设与备份导入都写不进来，攻击者无法借预设/备份把自己的证书钉进来。
 */
internal data class HaCertPin(
    val host: String,
    val port: Int,
    /** SHA-256 指纹，64 位大写十六进制，无分隔符。 */
    val fingerprint: String,
) {
    fun encode(): String = "v1|$host|$port|$fingerprint"

    /** 给人看的冒号分隔形式。 */
    fun displayFingerprint(): String = HaCertPinning.display(fingerprint)

    companion object {
        fun parse(raw: String?): HaCertPin? {
            val parts = raw?.trim()?.split('|') ?: return null
            if (parts.size != 4 || parts[0] != "v1") return null
            val host = parts[1].trim().takeIf { it.isNotEmpty() } ?: return null
            val port = parts[2].toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            val fingerprint = HaCertPinning.normalize(parts[3]) ?: return null
            return HaCertPin(host, port, fingerprint)
        }
    }
}

/** 需要用户确认/知晓的证书事件，由设置页弹窗处理；确认前不会发送 HA 令牌。 */
internal data class HaCertChallenge(
    val host: String,
    val port: Int,
    val fingerprint: String,
    /** true 表示与此前确认过的指纹不一致（证书变更），false 表示首次见到。 */
    val changed: Boolean,
    val previousFingerprint: String? = null,
    /** 证书已过期/未生效：只能拒绝，不提供确认放行。 */
    val expired: Boolean = false,
) {
    fun displayFingerprint(): String = HaCertPinning.display(fingerprint)

    fun toPin(): HaCertPin = HaCertPin(host, port, fingerprint)
}

internal object HaCertPinning {

    enum class Decision {
        /** 系统链 + 主机名校验通过。 */
        ACCEPT_SYSTEM,

        /** 系统校验不通过，但与用户确认过的指纹一致。 */
        ACCEPT_PINNED,

        /** 系统校验不通过且没有已确认指纹，需要用户首次确认。 */
        NEEDS_CONFIRMATION,

        /** 系统校验不通过且指纹与已确认的不一致，证书可能已被替换。 */
        CHANGED,

        /** 证书已过期或尚未生效。 */
        EXPIRED,
    }

    fun decide(
        chainValid: Boolean,
        hostnameValid: Boolean,
        certValidNow: Boolean,
        stored: HaCertPin?,
        host: String,
        port: Int,
        presentedFingerprint: String?,
    ): Decision {
        if (!certValidNow) return Decision.EXPIRED
        if (chainValid && hostnameValid) return Decision.ACCEPT_SYSTEM
        val presented = presentedFingerprint?.let(::normalize) ?: return Decision.NEEDS_CONFIRMATION
        val applicable = stored?.takeIf {
            it.host.equals(host, ignoreCase = true) && it.port == port
        } ?: return Decision.NEEDS_CONFIRMATION
        return if (applicable.fingerprint == presented) {
            Decision.ACCEPT_PINNED
        } else {
            Decision.CHANGED
        }
    }

    fun fingerprintOf(certificate: X509Certificate): String =
        MessageDigest.getInstance("SHA-256")
            .digest(certificate.encoded)
            .joinToString("") { byte -> "%02X".format(byte.toInt() and 0xFF) }

    /** 去掉冒号/空格并转大写；不是 64 位十六进制时返回 null。 */
    fun normalize(raw: String): String? {
        val cleaned = raw.filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
            .uppercase()
        return cleaned.takeIf { it.length == 64 }
    }

    fun display(fingerprint: String): String =
        (normalize(fingerprint) ?: fingerprint).chunked(2).joinToString(":")
}
