package com.youfeng.pabox.steam.account

import com.youfeng.pabox.domain.launch.SteamAccountState
import org.junit.Assert.*
import org.junit.Test

class SteamAccountAdmissionTest {
    @Test fun cachedLoginWithoutAServerConnectionIsNotOnline() {
        val admission = SteamAccountAdmission()
        val result = SteamAccountAdmission.parseReply("1-1-1 owned-offline", "1-1-1")!!
        admission.complete(1, result)
        assertEquals(SteamAccountState.OFFLINE, admission.state(SteamAccountState.READY, 1))
        assertFalse(admission.state(SteamAccountState.READY, 1).canUseWorkshop)
    }

    @Test fun authenticationAloneIsNotAcceptedAsLogin() {
        val admission = SteamAccountAdmission()
        assertEquals(SteamAccountState.VERIFYING, admission.state(SteamAccountState.READY, 1))
        assertFalse(admission.state(SteamAccountState.READY, 1).canUseWorkshop)
        assertFalse(admission.state(SteamAccountState.READY, 1).hasAcceptedAccount)
        admission.complete(1, SteamLicenseResult.OWNED)
        assertEquals(SteamAccountState.READY, admission.state(SteamAccountState.READY, 1))
        assertTrue(admission.state(SteamAccountState.READY, 1).canUseWorkshop)
        assertTrue(admission.state(SteamAccountState.READY, 1).hasAcceptedAccount)
    }
    @Test fun missingLicenseAndVerificationFailureRemainDistinctAndDenied() {
        val admission = SteamAccountAdmission()
        admission.complete(1, SteamLicenseResult.NOT_OWNED)
        assertEquals(SteamAccountState.REJECTED, admission.state(SteamAccountState.READY, 1))
        assertFalse(admission.state(SteamAccountState.READY, 1).canUseWorkshop)
        admission.complete(1, SteamLicenseResult.UNAVAILABLE)
        assertEquals(SteamAccountState.VERIFY_FAILED, admission.state(SteamAccountState.READY, 1))
    }
    @Test fun aDifferentAccountMustBeVerifiedAgain() {
        val admission = SteamAccountAdmission()
        admission.complete(1, SteamLicenseResult.OWNED)
        assertEquals(SteamAccountState.VERIFYING, admission.state(SteamAccountState.READY, 2))
        admission.complete(2, SteamLicenseResult.NOT_OWNED)
        assertEquals(SteamAccountState.REJECTED, admission.state(SteamAccountState.READY, 2))
        assertEquals(SteamAccountState.SIGNED_OUT, admission.state(SteamAccountState.SIGNED_OUT, 2))
    }
    @Test fun offlineAccountsAlsoRequireARealLicenseVerdict() {
        val admission = SteamAccountAdmission()
        assertEquals(SteamAccountState.VERIFYING, admission.state(SteamAccountState.OFFLINE, 1))
        admission.complete(1, SteamLicenseResult.OWNED)
        assertEquals(SteamAccountState.OFFLINE, admission.state(SteamAccountState.OFFLINE, 1))
        assertFalse(admission.state(SteamAccountState.OFFLINE, 1).canUseWorkshop)
        admission.complete(1, SteamLicenseResult.NOT_OWNED)
        assertEquals(SteamAccountState.REJECTED, admission.state(SteamAccountState.OFFLINE, 1))
    }
    @Test fun staleOrMalformedProbeRepliesCannotGrantAccess() {
        assertNull(SteamAccountAdmission.parseReply("1-1-1 owned", "1-2-2"))
        assertNull(SteamAccountAdmission.parseReply("1-2-2 true", "1-2-2"))
        assertNull(SteamAccountAdmission.parseReply("owned", "1-2-2"))
        assertEquals(SteamLicenseResult.OWNED, SteamAccountAdmission.parseReply("1-2-2 owned\n", "1-2-2"))
        assertEquals(SteamLicenseResult.NOT_OWNED, SteamAccountAdmission.parseReply("1-2-2 not-owned", "1-2-2"))
    }
    @Test fun retryRequiresANewProbeResult() {
        val admission = SteamAccountAdmission()
        admission.complete(1, SteamLicenseResult.UNAVAILABLE)
        admission.retry()
        assertEquals(SteamAccountState.VERIFYING, admission.state(SteamAccountState.READY, 1))
    }
}
