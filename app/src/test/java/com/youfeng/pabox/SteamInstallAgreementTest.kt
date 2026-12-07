package com.youfeng.pabox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamInstallAgreementTest {
    @Test
    fun tracksOnlyThePendingPrisonArchitectAgreement() {
        val prompt = "SteamUI: INFO: prompt for eula 233450_eula_0"
        assertTrue(pendingPrisonArchitectAgreement(sequenceOf(prompt)))
        assertFalse(pendingPrisonArchitectAgreement(emptySequence()))
        assertFalse(pendingPrisonArchitectAgreement(sequenceOf(prompt, "SteamUI: INFO: prompt for eula 999_eula_0")))
        assertFalse(pendingPrisonArchitectAgreement(sequenceOf(prompt, "SteamUI: INFO: accepted eula 233450_eula_0")))
    }

    @Test
    fun findsThePrimaryButtonOnlyWhenTheExpectedFooterIsVisible() {
        fun dialog(x: Int, y: Int): Int = when {
            y !in 674..725 -> 0x25282e
            x in 579..769 -> 0x357ee4
            x in 792..984 -> 0x3d4450
            else -> 0x25282e
        }
        assertEquals(SteamAgreementButton(674, 700), steamAgreementButton(1021, 765, 1.594f, ::dialog))
        assertNull(steamAgreementButton(1021, 765, 1.594f) { _, _ -> 0x25282e })
        assertNull(steamAgreementButton(1021, 765, 1.594f) { x, y ->
            if (x in 792..984) 0x25282e else dialog(x, y)
        })
    }
}
