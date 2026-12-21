package com.youfeng.pabox.steam.session

import com.youfeng.pabox.domain.launch.CloudState
import com.youfeng.pabox.steam.SteamClientPage
import com.youfeng.pabox.steam.install.SteamInstallProgress
import org.junit.Assert.*
import org.junit.Test

class DesktopTransitionsTest {
    private var focusChecks = 0
    private var hides = 0
    private var cursorHidden = false
    private var mapped = true
    private val windows = DesktopWindows(
        usesSteam = true,
        foregroundSteam = { focusChecks++; true },
        foregroundGame = { mapped },
        hideSteam = { hides++ },
        hideCursor = { cursorHidden = it },
    )

    @Test fun gameWaitsForFirstFrameAndHidesSteamOnlyOnce() {
        val route = DesktopRoute(gameRequested = true)
        fun tick(gpu: Boolean) = windows.present(0, "game", route, null, false, true, gpu)
        assertFalse(tick(false).visible)
        assertEquals(0, hides)
        assertTrue(tick(true).visible)
        assertTrue(tick(true).visible)
        assertEquals(1, hides)
        mapped = false
        assertEquals("game-exiting", tick(true).phase)
    }

    @Test fun workshopResumesWithFreshFocusAndBlocksUnverifiedAccounts() {
        val route = DesktopRoute(client = SteamClientPage.WORKSHOP)
        fun tick(time: Long, resumed: Boolean = true, admission: String? = null) =
            windows.present(time, "game", route, admission, false, resumed, true)
        assertEquals("workshop", tick(0).phase)
        assertTrue(cursorHidden)
        assertTrue(tick(250).visible)
        assertEquals(1, focusChecks)
        assertFalse(tick(500, resumed = false).visible)
        assertFalse(cursorHidden)
        assertEquals(1, hides)
        assertTrue(tick(750).visible)
        assertEquals(2, focusChecks)
        assertFalse(tick(800, admission = "account-required").visible)
        assertEquals(2, focusChecks)
    }

    @Test fun installWaitsForCloudAndForegroundBeforePreparingOnce() {
        val install = DesktopInstallation(waiting = true)
        val progress = SteamInstallProgress.Status(SteamInstallProgress.Phase.DOWNLOADING, 50)
        assertTrue(install.poll("install", 0) { false })
        assertEquals(DesktopInstallation.Update.Progress(progress), install.update(0, CloudState.IDLE, true) { progress })
        assertFalse(install.poll("install", 250) { error("polled too soon") })
        assertTrue(install.poll("install", 1000) { false })
        assertNull(install.update(1000, CloudState.IDLE, true) { progress })
        assertTrue(install.poll("install", 2000) { true })
        assertTrue(install.syncing("install"))
        assertNull(install.update(2000, CloudState.STALLED, true) { error("stalled") })
        assertTrue(install.update(3000, CloudState.DOWNLOADING, true) { error("registered") } is DesktopInstallation.Update.Progress)
        assertTrue(install.update(4000, CloudState.IDLE, false) { error("background") } is DesktopInstallation.Update.Progress)
        assertEquals(DesktopInstallation.Update.Prepare, install.update(5000, CloudState.IDLE, true) { error("registered") })
        assertFalse(install.poll("install", 6000) { error("duplicate") })
        assertFalse(install.waiting)
    }
}
