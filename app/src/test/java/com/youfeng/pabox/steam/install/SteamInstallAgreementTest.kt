package com.youfeng.pabox.steam.install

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
    @Test
    fun findsInstallFooterAfterTheDialogIsClampedToAShortScreen() {
        fun dialog(x: Int, y: Int): Int = when {
            y !in 763..821 -> 0x25282e
            x in 199..559 -> 0x357ee4
            x in 585..944 -> 0x3d4450
            else -> 0x25282e
        }
        assertEquals(SteamAgreementButton(379, 792), steamInstallButton(974, 865, 1.594f, ::dialog))
        assertNull(steamInstallButton(974, 865, 1.594f) { _, _ -> 0x25282e })
        assertNull(steamInstallButton(974, 865, 1.594f) { x, y ->
            if (x >= 585) 0x25282e else dialog(x, y)
        })
        // A wide blue drive-selection row has no matching Cancel button.
        assertNull(steamInstallButton(974, 865, 1.594f) { x, y ->
            if (x in 45..944 && y in 763..821) 0x357ee4 else 0x25282e
        })
    }

}
