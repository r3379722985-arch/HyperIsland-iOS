package io.github.hyperisland.screenrecorder

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenRecorderAccessTest {

    private val ownUid = 10_123

    @Test
    fun internalProtocolOnlyAllowsOwnAndRecorder() {
        assertTrue(ScreenRecorderAccess.isAllowedInternal(ownUid, ownUid, emptyList()))
        assertTrue(
            ScreenRecorderAccess.isAllowedInternal(
                10_456,
                ownUid,
                listOf(ScreenRecorderContract.TARGET_PACKAGE),
            ),
        )
        assertFalse(
            ScreenRecorderAccess.isAllowedInternal(
                10_789,
                ownUid,
                listOf(ScreenRecorderAccess.SECURITY_CENTER_PACKAGE),
            ),
        )
        assertFalse(
            ScreenRecorderAccess.isAllowedInternal(10_789, ownUid, listOf("com.example.app")),
        )
    }

    @Test
    fun apiAllowsSecurityCenterAndSignaturePermissionHolders() {
        assertTrue(
            ScreenRecorderAccess.isAllowedApi(
                10_789,
                ownUid,
                listOf(ScreenRecorderAccess.SECURITY_CENTER_PACKAGE),
                hasSignaturePermission = false,
            ),
        )
        assertTrue(
            ScreenRecorderAccess.isAllowedApi(
                10_789,
                ownUid,
                listOf("com.example.same-signature"),
                hasSignaturePermission = true,
            ),
        )
    }

    @Test
    fun apiRejectsOrdinaryThirdPartyApp() {
        assertFalse(
            ScreenRecorderAccess.isAllowedApi(
                10_789,
                ownUid,
                listOf("com.example.app"),
                hasSignaturePermission = false,
            ),
        )
    }

    @Test
    fun invalidUidIsAlwaysRejected() {
        assertFalse(ScreenRecorderAccess.isAllowedInternal(0, ownUid, emptyList()))
        assertFalse(ScreenRecorderAccess.isAllowedInternal(-1, ownUid, emptyList()))
        assertFalse(
            ScreenRecorderAccess.isAllowedApi(
                -1,
                ownUid,
                listOf(ScreenRecorderAccess.SECURITY_CENTER_PACKAGE),
                hasSignaturePermission = true,
            ),
        )
    }
}
