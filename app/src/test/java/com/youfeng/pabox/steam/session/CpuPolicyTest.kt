package com.youfeng.pabox.steam.session

import com.youfeng.pabox.data.settings.CpuTopology
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.ui.settings.SettingChange
import com.youfeng.pabox.ui.settings.SettingsViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CpuPolicyTest {
    private val xaga = CpuTopology((0..7).associateWith { if (it < 4) 266 else 1024 })
    private val auto = GameSettings()

    @Test fun gameAndWorkshopRestoreOnlyChangedThreads() {
        val policy = CpuPolicy(xaga)
        assertNull(policy.update(auto, true, false, false))
        assertEquals(CpuPlan(0x3f, 0, 0xf0), policy.update(auto, true, true, true))
        assertNull(policy.update(auto, true, true, true))
        assertEquals(CpuPlan(0xff, 0, 0xff), policy.update(auto, true, true, false))
        assertEquals(CpuPlan(0x3f, 0, 0xf0), policy.update(auto, true, true, true))
        assertEquals(CpuPlan(0xff, 0, 0), policy.update(auto, true, false, false))
        assertEquals(CpuPlan(0, 0, 0xf0), policy.update(auto, false, true, true))
    }

    @Test fun explicitMasksSurviveWindowSwitchAndCanBeClearedIndependently() {
        val manual = auto.copy(steamCpus = 3, gameCpus = 0x60)
        val policy = CpuPolicy(xaga)
        assertEquals(CpuPlan(3, 0, 0), policy.update(manual, true, false, false))
        assertEquals(CpuPlan(0, 0x60, 0), policy.update(manual, true, true, true))
        assertNull(policy.update(manual, true, true, false))
        assertEquals(CpuPlan(0, 0xff, 0xf0), policy.update(manual.copy(gameCpus = 0), true, true, true))
        assertEquals(CpuPlan(0xff, 0, 0xff), policy.update(auto, true, true, false))
    }

    @Test fun manualLimitsAreReappliedAfterAndroidBackgroundRestrictions() {
        val policy = CpuPolicy(xaga)
        val manual = auto.copy(gameCpus = 0x70, steamCpus = 3)
        val expected = CpuPlan(3, 0x70, 0)
        assertEquals(expected, policy.update(manual, true, true, true, resumed = true))
        assertNull(policy.update(manual, true, true, false, resumed = false))
        assertEquals(CpuPlan(3, 0, 0), policy.update(manual, true, true, false, resumed = true))
        assertEquals(CpuPlan(0, 0x70, 0), policy.update(manual, true, true, true, resumed = true))
        assertNull(policy.update(manual, true, true, true, resumed = true))
    }

    @Test fun automaticRespectsCoreTiersAndSparseIds() {
        val three = CpuTopology(mapOf(0 to 200, 1 to 200, 4 to 600, 6 to 1024))
        assertEquals(0x13L, three.steamBackground)
        assertEquals(0x40L, three.gameMain)
        assertEquals(0x53L, three.custom(0xff))
        assertEquals(0L, three.custom(8))
        assertEquals(3L, CpuTopology(mapOf(0 to 600, 1 to 600, 2 to 1024)).steamBackground)
        assertEquals(3L, CpuTopology(mapOf(0 to 200, 1 to 1024)).steamBackground)
    }

    @Test fun noForcedPolicyWithoutReliableCapacityData() {
        for (map in listOf(emptyMap(), mapOf(0 to 0, 1 to 1024), mapOf(0 to 512, 1 to 512))) {
            assertNull(CpuPolicy(CpuTopology(map)).update(auto, true, true, true))
        }
    }

    @Test fun independentSettingsPropagateThroughViewModel() {
        var saved = auto
        val vm = SettingsViewModel(GameSettingsRepository(auto) { _, next -> saved = next })
        vm.applyChange(SettingChange.SteamCpus(5))
        vm.applyChange(SettingChange.GameCpus(0xff))
        assertEquals(auto.copy(steamCpus = 5, gameCpus = 0xff), saved)
        vm.applyChange(SettingChange.SteamCpus(0))
        assertEquals(auto.copy(gameCpus = 0xff), saved)
    }
}

