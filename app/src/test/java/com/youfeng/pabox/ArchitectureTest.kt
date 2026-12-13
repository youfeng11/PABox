package com.youfeng.pabox

import androidx.lifecycle.SavedStateHandle
import com.youfeng.pabox.data.GamepadRepository
import com.youfeng.pabox.data.LauncherRepository
import com.youfeng.pabox.data.StartupHistory
import com.youfeng.pabox.data.StartupText
import com.youfeng.pabox.data.settings.FrameRateLimit
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.input.GamepadMapping
import com.youfeng.pabox.steam.SteamClientPage
import com.youfeng.pabox.steam.SteamDesktopSession.Mode
import com.youfeng.pabox.steam.account.SteamAccountState
import com.youfeng.pabox.ui.controls.GamepadViewModel
import com.youfeng.pabox.ui.controls.MappingResult
import com.youfeng.pabox.ui.desktop.DesktopCommand
import com.youfeng.pabox.ui.desktop.DesktopMenu
import com.youfeng.pabox.ui.desktop.DesktopRequests
import com.youfeng.pabox.ui.desktop.StatusAction
import com.youfeng.pabox.ui.desktop.SteamDesktopViewModel
import com.youfeng.pabox.ui.desktop.SteamPage
import com.youfeng.pabox.ui.launcher.DesktopDestination
import com.youfeng.pabox.ui.launcher.LauncherAction
import com.youfeng.pabox.ui.launcher.LauncherPage
import com.youfeng.pabox.ui.launcher.LauncherViewModel
import com.youfeng.pabox.ui.settings.SettingsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ArchitectureTest {
    private val account = MutableStateFlow(SteamAccountState.SIGNED_OUT)
    private var installed = true
    private var retries = 0
    private val repository = object : LauncherRepository {
        override val account = this@ArchitectureTest.account
        override suspend fun installed() = installed
        override suspend fun cover(language: String) = null
        override fun retryLicense() { retries++ }
    }

    @Before fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun accountAndWorkshopDoNotTriggerPlayAndSettingsAreRestored() {
        val saved = SavedStateHandle()
        val model = LauncherViewModel(repository, saved)
        model.resume("zh")
        model.dispatch(LauncherAction.Workshop)
        assertTrue(model.state.value.accountPrompt)
        model.dispatch(LauncherAction.Account)
        assertEquals(DesktopDestination.Account, model.state.value.desktop)
        account.value = SteamAccountState.READY
        assertEquals(DesktopDestination.Account, model.state.value.desktop)
        model.leaveDesktop()
        model.dispatch(LauncherAction.Workshop)
        assertEquals(DesktopDestination.Workshop, model.state.value.desktop)
        model.leaveDesktop()
        model.dispatch(LauncherAction.Settings)
        model.dispatch(LauncherAction.Account)
        model.leaveDesktop()
        assertEquals(LauncherPage.Settings, LauncherViewModel(repository, saved).state.value.page)
        model.dispatch(LauncherAction.Back)
        assertEquals(listOf(LauncherPage.Home), model.state.value.pages)
    }

    @Test fun refreshChangesInstallToPlayAndDuplicateRequestsAreIgnored() {
        installed = false
        val model = LauncherViewModel(repository, SavedStateHandle())
        model.resume("en")
        model.dispatch(LauncherAction.Play)
        assertEquals(DesktopDestination.Install, model.state.value.desktop)
        model.dispatch(LauncherAction.Account)
        assertEquals(DesktopDestination.Install, model.state.value.desktop)
        model.leaveDesktop()
        installed = true
        model.resume("en")
        model.dispatch(LauncherAction.Play)
        assertEquals(DesktopDestination.Play, model.state.value.desktop)
        model.leaveDesktop()
        model.dispatch(LauncherAction.Back)
        model.dispatch(LauncherAction.Play)
        assertTrue(model.state.value.closing)
        assertNull(model.state.value.desktop)
    }

    @Test fun accountSwitchRevokesWorkshopAndARecheckDoesNotReplayTheRequest() {
        val queue = DesktopRequests()
        queue.start(Mode.WORKSHOP)
        assertNull(queue.observe("idle", SteamAccountState.REJECTED))
        assertEquals("account-rejected", queue.route.admissionPhase(SteamAccountState.REJECTED))
        assertNull(queue.observe("idle", SteamAccountState.VERIFYING))
        assertEquals(DesktopCommand.Open(SteamClientPage.WORKSHOP), queue.observe("idle", SteamAccountState.READY))
        assertNull(queue.observe("workshop", SteamAccountState.READY))
        assertEquals("account-required", queue.route.admissionPhase(SteamAccountState.SIGNED_OUT))
        queue.request(Mode.ACCOUNT)
        assertEquals(DesktopCommand.Open(SteamClientPage.ACCOUNT), queue.observe("workshop", SteamAccountState.SIGNED_OUT))
        assertNull(queue.observe("account", SteamAccountState.READY))
    }

    @Test fun launchIsConsumedOnceAndClosingTheInGameWorkshopReturnsToGame() {
        val queue = DesktopRequests()
        queue.start(Mode.GAME)
        assertNull(queue.observe("extracting", SteamAccountState.STARTING))
        assertEquals(DesktopCommand.Launch(false), queue.observe("idle", SteamAccountState.SIGNED_OUT))
        assertNull(queue.observe("idle", SteamAccountState.READY))
        assertNull(queue.observe("game", SteamAccountState.READY))
        queue.workshopFromGame()
        assertEquals(DesktopCommand.Open(SteamClientPage.WORKSHOP), queue.observe("game", SteamAccountState.READY))
        assertTrue(queue.closeClient())
        assertNull(queue.route.client)
        assertEquals(DesktopCommand.ReturnHome, queue.observe("idle", SteamAccountState.READY))
        assertNull(queue.observe("idle", SteamAccountState.READY))
    }

    @Test fun accountNavigationReplacesAPendingLaunchAndRetryStartsOnce() {
        val queue = DesktopRequests()
        queue.start(Mode.GAME)
        queue.request(Mode.ACCOUNT)
        assertEquals(DesktopCommand.Open(SteamClientPage.ACCOUNT), queue.observe("idle", SteamAccountState.SIGNED_OUT))
        assertNull(queue.observe("account", SteamAccountState.READY))
        queue.request(Mode.GAME)
        assertEquals(DesktopCommand.Launch(true), queue.observe("account", SteamAccountState.READY))
        assertNull(queue.observe("account-required", SteamAccountState.VERIFY_FAILED))
        queue.request(Mode.GAME)
        assertEquals(DesktopCommand.Launch(true), queue.observe("account-required", SteamAccountState.READY))
    }

    @Test fun automaticLoginWaitsForSteamAndCloudThenStartsExactlyOnce() {
        val queue = DesktopRequests()
        queue.start(Mode.GAME)
        for (state in listOf(SteamAccountState.STARTING, SteamAccountState.CONNECTING, SteamAccountState.VERIFYING)) {
            assertNull(queue.observe("idle", state))
        }
        assertNull(queue.observe("idle", SteamAccountState.READY, cloudBusy = true))
        assertEquals("syncing-saves", queue.route.waiting)
        assertEquals(DesktopCommand.Launch(true), queue.observe("idle", SteamAccountState.READY))
        assertNull(queue.observe("idle", SteamAccountState.READY))
    }

    @Test fun leavingWhileWaitingCancelsLaunchAndRejectedAccountsCannotSilentlyFallBack() {
        val queue = DesktopRequests()
        queue.start(Mode.GAME)
        assertNull(queue.observe("idle", SteamAccountState.REJECTED))
        assertNull(queue.observe("idle", SteamAccountState.VERIFY_FAILED))
        queue.cancelPending()
        assertNull(queue.observe("idle", SteamAccountState.READY))
    }

    @Test fun switchingAccountAfterRejectionDoesNotStartThePreviouslyRequestedGame() {
        val queue = DesktopRequests()
        queue.start(Mode.GAME)
        assertNull(queue.observe("idle", SteamAccountState.REJECTED))
        queue.switchAccount()
        assertEquals(DesktopCommand.Open(SteamClientPage.ACCOUNT), queue.observe("idle", SteamAccountState.REJECTED))
        assertNull(queue.observe("account", SteamAccountState.READY))
        assertFalse(queue.route.gameRequested)
    }

    @Test fun disconnectedSteamCannotSilentlyStartOnlineOrLoseItsLicense() {
        val queue = DesktopRequests()
        queue.start(Mode.GAME)
        assertNull(queue.observe("idle", SteamAccountState.OFFLINE))
        assertEquals("offline-choice", queue.route.waiting)
        queue.playOffline()
        assertEquals(DesktopCommand.Launch(true), queue.observe("idle", SteamAccountState.OFFLINE))
        assertNull(queue.observe("idle", SteamAccountState.OFFLINE))
    }

    @Test fun sharedSettingsArePersistedOnceAndImmediatelyVisibleAcrossScreens() {
        val writes = mutableListOf<GameSettings>()
        val store = GameSettingsRepository(GameSettings()) { _, next -> writes.add(next) }
        val home = SettingsViewModel(store)
        val game = SettingsViewModel(store)
        home.setFrameRate(FrameRateLimit.FPS_45)
        game.setFrameRate(FrameRateLimit.FPS_45)
        game.setFpsVisible(true)
        assertEquals(FrameRateLimit.FPS_45, game.state.value.frameRate)
        assertTrue(home.state.value.showFps)
        assertEquals(2, writes.size)
    }

    @Test fun mappingRestoresPartialProgressAndSavesOnlyAfterAllKeys() {
        val saved = SavedStateHandle()
        var stored: List<Int>? = null
        val gamepad = object : GamepadRepository {
            override fun keys() = List(GamepadMapping.COUNT) { 0 }
            override fun save(keys: List<Int>) { stored = keys }
            override fun reset() { stored = null }
        }
        val initial = GamepadViewModel(gamepad, saved)
        initial.start()
        initial.key(40)
        assertEquals(MappingResult.Duplicate, initial.key(40))
        assertNull(stored)
        val restored = GamepadViewModel(gamepad, saved)
        assertEquals(1, restored.state.value.step)
        for (i in 1 until GamepadMapping.WIZARD_ORDER.size) restored.key(40 + i)
        assertTrue(restored.state.value.completed)
        assertEquals(40, stored!![GamepadMapping.L_A])
        assertEquals(49, stored!![GamepadMapping.L_R3])
        assertEquals(0, stored!![GamepadMapping.L_GUIDE])
    }

    @Test fun desktopFailureAndRetryKeepControlsAndStatusInSync() {
        val text = object : StartupText {
            override fun getString(id: Int, vararg args: Any) = id.toString()
            override fun quantity(id: Int, count: Int) = count.toString()
            override fun elapsed(seconds: Long) = seconds.toString()
        }
        val history = object : StartupHistory {
            override fun firstLaunch() = false
            override fun markShown() = Unit
            override fun now() = 0L
            override fun typicalDuration(key: String) = 0L
            override fun record(key: String, millis: Long) = Unit
        }
        val model = SteamDesktopViewModel(text, history, repository)
        model.start(Mode.ACCOUNT)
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
    }
}
