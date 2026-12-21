package com.youfeng.pabox.domain.launch

import org.junit.Assert.*
import org.junit.Test

class LaunchPlanTest {
    @Test fun firstLaunchAndInterruptedInstallationHaveDistinctActions() {
        assertEquals(LaunchPlan.Unpack, LaunchPlan.resolve(GameAvailability.BUNDLED, SteamAccountState.STOPPED))
        assertEquals(LaunchPlan.Register, LaunchPlan.resolve(GameAvailability.BUNDLED, SteamAccountState.READY))
        assertEquals(LaunchPlan.Online, LaunchPlan.resolve(GameAvailability.REGISTERED, SteamAccountState.READY))
        assertEquals(LaunchPlan.Resume, LaunchPlan.resolve(GameAvailability.INCOMPLETE, SteamAccountState.READY))
        assertEquals(LaunchPlan.Reconnect, LaunchPlan.resolve(GameAvailability.INCOMPLETE, SteamAccountState.OFFLINE))
        assertEquals(LaunchPlan.Offline, LaunchPlan.resolve(GameAvailability.LOCAL, SteamAccountState.OFFLINE))
        assertEquals(LaunchPlan.Connecting, LaunchPlan.resolve(GameAvailability.REGISTERED, SteamAccountState.VERIFYING))
    }

    @Test fun localPlayDoesNotRequireTheSteamClient() {
        assertFalse(DesktopMode.GAME.selectClient(SteamAccountState.STOPPED, SteamAccountState.STOPPED) { false })
        assertTrue(DesktopMode.GAME.selectClient(SteamAccountState.STOPPED, SteamAccountState.STOPPED) { true })
        assertTrue(DesktopMode.ACCOUNT.selectClient(SteamAccountState.STOPPED, SteamAccountState.STOPPED) { false })
        assertTrue(DesktopMode.INSTALL.selectClient(SteamAccountState.STOPPED, SteamAccountState.STOPPED) { false })
        assertTrue(DesktopMode.INSTALL.runsGame())
    }

    @Test fun installAndRegistrationAreNeverOfferedWithoutAnOnlineAccount() {
        for (account in SteamAccountState.entries) for (files in GameAvailability.entries) {
            val plan = LaunchPlan.resolve(files, account)
            if (plan.destination == DesktopMode.INSTALL) assertEquals(SteamAccountState.READY, account)
            assertNotEquals(DesktopMode.IDLE, plan.destination)
            assertNotEquals(DesktopMode.WORKSHOP, plan.destination)
        }
    }
}
