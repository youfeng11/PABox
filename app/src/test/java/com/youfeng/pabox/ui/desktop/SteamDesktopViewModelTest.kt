package com.youfeng.pabox.ui.desktop

import com.youfeng.pabox.data.LauncherRepository
import com.youfeng.pabox.data.StartupHistory
import com.youfeng.pabox.data.StartupText
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.domain.launch.GameAvailability
import com.youfeng.pabox.domain.launch.SteamAccountState
import com.youfeng.pabox.testing.MainDispatcherRule
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SteamDesktopViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private var retries = 0
    private val repository = object : LauncherRepository {
        override val account = MutableStateFlow(SteamAccountState.READY)
        override suspend fun hasSteamClient() = true
        override suspend fun availability() = GameAvailability.REGISTERED
        override fun retryLicense() { retries++ }
    }

    @Test fun desktopFailureAndRetryKeepControlsAndStatusInSync() {
        val text = object : StartupText {
            override fun getString(id: Int, vararg args: Any) = id.toString()
            override fun quantity(id: Int, count: Int) = count.toString()
            override fun elapsed(seconds: Long) = seconds.toString()
        }
        var shown = 0
        val history = object : StartupHistory {
            override fun firstLaunch() = shown == 0
            override fun markShown() { shown++ }
            override fun now() = 0L
            override fun typicalDuration(key: String) = 0L
            override fun record(key: String, millis: Long) = Unit
        }
        val model = SteamDesktopViewModel(text, history, repository, com.youfeng.pabox.diagnostics.DiagnosticAlerts())
        model.start(DesktopMode.GAME)
        model.request(DesktopMode.GAME, gameRunning = false)
        assertEquals(0, retries)
        model.present(false, true, "game")
        assertEquals(0, shown)
        model.present(true, true, "game")
        model.present(true, true, "game")
        assertEquals(1, shown)
        model.present(false, false, "cloud-stalled")
        assertEquals(StatusAction.UseLocalSaves, model.state.value.status?.secondaryAction)
        model.present(false, false, "steam-init-failed")
        assertEquals(StatusAction.RetryLaunch, model.state.value.status?.action)
        model.start(DesktopMode.ACCOUNT)
        model.present(false, false, "account-rejected")
        assertEquals(StatusAction.SwitchAccount, model.state.value.status?.action)
        model.present(false, false, "license-failed")
        assertEquals(StatusAction.RetryLicense, model.state.value.status?.action)
        model.retryLicense()
        assertEquals(1, retries)
        model.present(true, false, "account")
        assertNull(model.state.value.status)
        assertTrue(model.state.value.keyboardEnabled)
        model.showMenu(DesktopMenu.Controls)
        model.showPage(SteamPage.Gamepad)
        assertNull(model.state.value.menu)
        assertFalse(model.isDesktop)
        model.setFps(60)
        model.start(DesktopMode.GAME)
        assertEquals(SteamPage.Gamepad, model.state.value.page)
        assertFalse(model.state.value.gameVisible)
        assertNull(model.state.value.fps)
    }
}
