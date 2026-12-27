package io.github.hyperisland.homeassistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HaCertPinTest {

    private val fingerprint = "AB".repeat(32)
    private val otherFingerprint = "CD".repeat(32)
    private val pin = HaCertPin("ha.local", 8123, fingerprint)

    @Test
    fun systemValidCertificateIsAcceptedWithoutPin() {
        assertEquals(
            HaCertPinning.Decision.ACCEPT_SYSTEM,
            HaCertPinning.decide(
                chainValid = true,
                hostnameValid = true,
                certValidNow = true,
                stored = null,
                host = "ha.local",
                port = 8123,
                presentedFingerprint = otherFingerprint,
            ),
        )
    }

    @Test
    fun hostnameMismatchNeedsConfirmation() {
        assertEquals(
            HaCertPinning.Decision.NEEDS_CONFIRMATION,
            HaCertPinning.decide(
                chainValid = true,
                hostnameValid = false,
                certValidNow = true,
                stored = null,
                host = "ha.local",
                port = 8123,
                presentedFingerprint = fingerprint,
            ),
        )
    }

    @Test
    fun selfSignedWithMatchingPinIsAccepted() {
        assertEquals(
            HaCertPinning.Decision.ACCEPT_PINNED,
            HaCertPinning.decide(
                chainValid = false,
                hostnameValid = false,
                certValidNow = true,
                stored = pin,
                host = "HA.local",
                port = 8123,
                presentedFingerprint = fingerprint.lowercase(),
            ),
        )
    }

    @Test
    fun changedFingerprintIsReportedAsChanged() {
        assertEquals(
            HaCertPinning.Decision.CHANGED,
            HaCertPinning.decide(
                chainValid = false,
                hostnameValid = true,
                certValidNow = true,
                stored = pin,
                host = "ha.local",
                port = 8123,
                presentedFingerprint = otherFingerprint,
            ),
        )
    }

    @Test
    fun pinForAnotherHostOrPortDoesNotApply() {
        assertEquals(
            HaCertPinning.Decision.NEEDS_CONFIRMATION,
            HaCertPinning.decide(
                chainValid = false,
                hostnameValid = false,
                certValidNow = true,
                stored = pin,
                host = "other.local",
                port = 8123,
                presentedFingerprint = fingerprint,
            ),
        )
        assertEquals(
            HaCertPinning.Decision.NEEDS_CONFIRMATION,
            HaCertPinning.decide(
                chainValid = false,
                hostnameValid = false,
                certValidNow = true,
                stored = pin,
                host = "ha.local",
                port = 443,
                presentedFingerprint = fingerprint,
            ),
        )
    }

    @Test
    fun expiredCertificateIsRejectedEvenWhenPinned() {
        assertEquals(
            HaCertPinning.Decision.EXPIRED,
            HaCertPinning.decide(
                chainValid = false,
                hostnameValid = true,
                certValidNow = false,
                stored = pin,
                host = "ha.local",
                port = 8123,
                presentedFingerprint = fingerprint,
            ),
        )
    }

    @Test
    fun encodeParseRoundTripAndRejectsGarbage() {
        assertEquals(pin, HaCertPin.parse(pin.encode()))
        assertNull(HaCertPin.parse(null))
        assertNull(HaCertPin.parse(""))
        assertNull(HaCertPin.parse("v1|ha.local|notaport|$fingerprint"))
        assertNull(HaCertPin.parse("v1|ha.local|8123|XYZ"))
        assertNull(HaCertPin.parse("v2|ha.local|8123|$fingerprint"))
    }

    @Test
    fun normalizeAcceptsColonSeparatedFingerprint() {
        val colon = fingerprint.chunked(2).joinToString(":").lowercase()
        assertEquals(fingerprint, HaCertPinning.normalize(colon))
        assertNull(HaCertPinning.normalize("AB"))
    }
}
