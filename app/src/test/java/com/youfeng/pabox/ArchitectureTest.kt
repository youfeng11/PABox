package com.youfeng.pabox

import androidx.lifecycle.SavedStateHandle
import com.youfeng.pabox.data.settings.MobileGLBackend
import com.youfeng.pabox.data.GamepadRepository
import com.youfeng.pabox.data.LauncherRepository
import com.youfeng.pabox.steam.install.GameAvailability
import com.youfeng.pabox.steam.install.SteamCloudSync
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
import com.youfeng.pabox.ui.launcher.LaunchPlan
import com.youfeng.pabox.ui.launcher.LauncherAction
import com.youfeng.pabox.ui.launcher.LauncherPage
import com.youfeng.pabox.ui.launcher.LauncherViewModel
import com.youfeng.pabox.ui.settings.SettingChange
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
    private var files = GameAvailability.REGISTERED
    private var clientInstalled = true
    private var retries = 0
    private val repository = object : LauncherRepository {
        override val account = this@ArchitectureTest.account
        override suspend fun hasSteamClient() = clientInstalled
        override suspend fun availability() = files
        override fun retryLicense() { retries++ }
    }

    @Before fun setUp() { Dispatchers.setMain(UnconfinedTestDispatcher()) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun sessionDirectoriesLeaveRoomForTheChromiumSocket() {
        val cache = java.nio.file.Files.createTempDirectory("pabox-session-test")
        try {
            val first = com.youfeng.pabox.steam.SessionCache.create(cache)
            val second = com.youfeng.pabox.steam.SessionCache.create(cache)
            assertNotEquals(first, second)
            val path = "/data/user/10/com.youfeng.pabox.localcheck/cache/" +
                first.fileName + "/.com.valvesoftware.Steam.XXXXXX/SingletonSocket"
            assertTrue(path.toByteArray().size <= 107)
        } finally {
            cache.toFile().deleteRecursively()
        }
    }

    @Test fun lateClientCheckCannotNavigateAfterBackOrStartTwice() {
        val check = kotlinx.coroutines.CompletableDeferred<Boolean>()
        var requests = 0
        val delayed = object : LauncherRepository by repository {
            override suspend fun hasSteamClient(): Boolean {
                requests++
                return check.await()
            }
        }
        val model = LauncherViewModel(delayed, SavedStateHandle())
        model.dispatch(LauncherAction.Settings)
        model.dispatch(LauncherAction.Account)
        model.dispatch(LauncherAction.Account)
        assertEquals(1, requests)
        model.dispatch(LauncherAction.Back)
        check.complete(true)
        assertNull(model.state.value.desktop)
        assertNull(model.state.value.pendingDownload)
        assertEquals(LauncherPage.Home, model.state.value.page)
    }

    @Test fun onlyExplicitSteamActionsAskForTheClientDownload() {
        clientInstalled = false
        files = GameAvailability.IMPORTED
        val model = LauncherViewModel(repository, SavedStateHandle())
        model.resume()
        assertNull(model.state.value.pendingDownload)
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopDestination.Play, model.state.value.desktop)
        model.leaveDesktop()
        model.dispatch(LauncherAction.Settings)
        model.dispatch(LauncherAction.Account)
        assertNull(model.state.value.desktop)
        assertEquals(DesktopDestination.Account, model.state.value.pendingDownload)
        model.dispatch(LauncherAction.DismissPrompt)
        model.dispatch(LauncherAction.ConfirmDownload)
        assertNull(model.state.value.desktop)
        assertEquals(LauncherPage.Settings, model.state.value.page)
        model.dispatch(LauncherAction.Account)
        model.dispatch(LauncherAction.ConfirmDownload)
        assertEquals(DesktopDestination.Account, model.state.value.desktop)
        assertNull(model.state.value.pendingDownload)
        model.leaveDesktop()
        clientInstalled = true
        model.dispatch(LauncherAction.Account)
        assertEquals(DesktopDestination.Account, model.state.value.desktop)
        assertNull(model.state.value.pendingDownload)
    }

    @Test fun accountAndWorkshopDoNotTriggerPlayAndSettingsAreRestored() {
        val saved = SavedStateHandle()
        val model = LauncherViewModel(repository, saved)
        model.resume()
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

    @Test fun missingGameRequiresAnExplicitInstallAfterLogin() {
        files = GameAvailability.MISSING
        clientInstalled = false
        val model = LauncherViewModel(repository, SavedStateHandle())
        model.resume()
        assertEquals(LaunchPlan.SignIn, model.state.value.plan)
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopDestination.Account, model.state.value.pendingDownload)
        model.dispatch(LauncherAction.ConfirmDownload)
        assertEquals(DesktopDestination.Account, model.state.value.desktop)
        clientInstalled = true
        account.value = SteamAccountState.READY
        model.leaveDesktop()
        assertNull(model.state.value.desktop)
        assertEquals(LaunchPlan.Install, model.state.value.plan)
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopDestination.Install, model.state.value.desktop)
    }

    @Test fun firstLaunchAndInterruptedInstallationHaveDistinctActions() {
        assertEquals(LaunchPlan.Unpack, LaunchPlan.resolve(GameAvailability.BUNDLED, SteamAccountState.STOPPED))
        assertEquals(LaunchPlan.Register, LaunchPlan.resolve(GameAvailability.BUNDLED, SteamAccountState.READY))
        assertEquals(LaunchPlan.Online, LaunchPlan.resolve(GameAvailability.REGISTERED, SteamAccountState.READY))
        assertEquals(LaunchPlan.Resume, LaunchPlan.resolve(GameAvailability.INCOMPLETE, SteamAccountState.READY))
        assertEquals(LaunchPlan.Reconnect, LaunchPlan.resolve(GameAvailability.INCOMPLETE, SteamAccountState.OFFLINE))
        assertEquals(LaunchPlan.Offline, LaunchPlan.resolve(GameAvailability.IMPORTED, SteamAccountState.OFFLINE))
        assertEquals(LaunchPlan.Connecting, LaunchPlan.resolve(GameAvailability.REGISTERED, SteamAccountState.VERIFYING))
    }

    @Test fun failedVerificationRetriesWithoutStartingOrInstallingTheGame() {
        val model = LauncherViewModel(repository, SavedStateHandle())
        model.resume()
        account.value = SteamAccountState.VERIFY_FAILED
        model.dispatch(LauncherAction.Primary)
        assertEquals(1, retries)
        assertNull(model.state.value.desktop)
        account.value = SteamAccountState.REJECTED
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopDestination.Account, model.state.value.desktop)
        val queue = DesktopRequests()
        queue.start(Mode.ACCOUNT, SteamAccountState.REJECTED)
        assertTrue(queue.route.managingAccount)
        assertNull(queue.route.admissionPhase(SteamAccountState.REJECTED))
    }

    @Test fun refreshChangesInstallToPlayAndDuplicateRequestsAreIgnored() {
        account.value = SteamAccountState.READY
        files = GameAvailability.MISSING
        val model = LauncherViewModel(repository, SavedStateHandle())
        model.resume()
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopDestination.Install, model.state.value.desktop)
        model.dispatch(LauncherAction.Account)
        assertEquals(DesktopDestination.Install, model.state.value.desktop)
        model.leaveDesktop()
        files = GameAvailability.REGISTERED
        model.resume()
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopDestination.Play, model.state.value.desktop)
        model.leaveDesktop()
        model.dispatch(LauncherAction.Back)
        model.dispatch(LauncherAction.Primary)
        assertTrue(model.state.value.closing)
        assertNull(model.state.value.desktop)
    }

    @Test fun localPlayDoesNotRequireTheSteamClient() {
        assertFalse(Mode.GAME.selectClient(SteamAccountState.STOPPED, SteamAccountState.STOPPED) { false })
        assertTrue(Mode.GAME.selectClient(SteamAccountState.STOPPED, SteamAccountState.STOPPED) { true })
        assertTrue(Mode.ACCOUNT.selectClient(SteamAccountState.STOPPED, SteamAccountState.STOPPED) { false })
        assertTrue(Mode.INSTALL.selectClient(SteamAccountState.STOPPED, SteamAccountState.STOPPED) { false })
        assertTrue(Mode.INSTALL.runsGame())
    }

    @Test fun signingInReturnsOnceOnlyAfterAdmission() {
        val queue = DesktopRequests()
        queue.start(Mode.ACCOUNT, SteamAccountState.SIGNED_OUT)
        assertEquals(DesktopCommand.Open(SteamClientPage.ACCOUNT), queue.observe("idle", SteamAccountState.SIGNED_OUT))
        for (status in listOf(SteamAccountState.CONNECTING, SteamAccountState.VERIFYING,
                SteamAccountState.REJECTED, SteamAccountState.VERIFY_FAILED)) {
            assertNull(queue.observe("account", status))
            assertEquals(SteamClientPage.ACCOUNT, queue.route.client)
        }
        assertEquals(DesktopCommand.ReturnHome, queue.observe("account", SteamAccountState.READY))
        assertNull(queue.route.client)
        assertNull(queue.observe("account", SteamAccountState.READY))
        assertFalse(queue.awaitingLaunch)
    }

    @Test fun accountManagementStaysOpenUntilAnotherLogin() {
        val queue = DesktopRequests()
        queue.request(Mode.ACCOUNT, SteamAccountState.READY)
        assertEquals(DesktopCommand.Open(SteamClientPage.ACCOUNT), queue.observe("account", SteamAccountState.READY))
        assertNull(queue.observe("account", SteamAccountState.READY))
        assertNull(queue.observe("account", SteamAccountState.SIGNED_OUT))
        assertEquals(DesktopCommand.ReturnHome, queue.observe("account", SteamAccountState.READY))
    }

    @Test fun cancellingLoginPreventsLateReturn() {
        val queue = DesktopRequests()
        queue.start(Mode.ACCOUNT)
        queue.closeClient()
        assertNull(queue.observe("account", SteamAccountState.READY))
    }

    @Test fun coldClientStartsOpenOnlyTheRequestedPageOnce() {
        for ((mode, page) in listOf(Mode.ACCOUNT to SteamClientPage.ACCOUNT, Mode.WORKSHOP to SteamClientPage.WORKSHOP)) {
            val queue = DesktopRequests()
            queue.start(mode, SteamAccountState.READY)
            assertNull(queue.observe("extracting", SteamAccountState.READY))
            assertEquals(DesktopCommand.Open(page), queue.observe("idle", SteamAccountState.READY))
            assertNull(queue.observe("idle", SteamAccountState.READY))
            assertNull(queue.observe(page.phase, SteamAccountState.READY))
        }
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
        assertEquals(DesktopCommand.ReturnHome, queue.observe("account", SteamAccountState.READY))
    }

    @Test fun launchIsConsumedOnceAndClosingTheInGameWorkshopReturnsToGame() {
        val queue = DesktopRequests()
        queue.start(Mode.GAME)
        assertNull(queue.observe("extracting", SteamAccountState.STARTING))
        assertEquals(DesktopCommand.Launch(SteamAccountState.SIGNED_OUT), queue.observe("idle", SteamAccountState.SIGNED_OUT))
        assertNull(queue.observe("idle", SteamAccountState.READY))
        assertNull(queue.observe("game", SteamAccountState.READY))
        val url = "https://steamcommunity.com/workshop/browse?appid=233450&requiredtags%5B%5D=translation"
        queue.workshopFromGame(url)
        assertNull(queue.observe("game", SteamAccountState.STARTING))
        assertEquals(DesktopCommand.Open(SteamClientPage.WORKSHOP, url), queue.observe("game", SteamAccountState.READY))
        assertNull(queue.observe("game", SteamAccountState.READY))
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
        assertEquals(DesktopCommand.ReturnHome, queue.observe("account", SteamAccountState.READY))
        queue.request(Mode.GAME)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("account", SteamAccountState.READY))
        assertNull(queue.observe("account-required", SteamAccountState.VERIFY_FAILED))
        queue.request(Mode.GAME)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("account-required", SteamAccountState.READY))
    }

    @Test fun automaticLoginWaitsForSteamAndCloudThenStartsExactlyOnce() {
        val queue = DesktopRequests()
        queue.start(Mode.GAME)
        for (state in listOf(SteamAccountState.STARTING, SteamAccountState.CONNECTING, SteamAccountState.VERIFYING)) {
            assertNull(queue.observe("idle", state))
        }
        assertNull(queue.observe("idle", SteamAccountState.READY, SteamCloudSync.Status.DOWNLOADING))
        assertEquals("syncing-saves", queue.route.waiting)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("idle", SteamAccountState.READY))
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
        assertEquals(DesktopCommand.ReturnHome, queue.observe("account", SteamAccountState.READY))
        assertFalse(queue.route.gameRequested)
    }

    @Test fun disconnectedSteamCannotSilentlyStartOnlineOrLoseItsLicense() {
        val queue = DesktopRequests()
        queue.start(Mode.GAME)
        assertNull(queue.observe("idle", SteamAccountState.OFFLINE))
        assertEquals("offline-choice", queue.route.waiting)
        queue.playOffline()
        assertEquals(DesktopCommand.Launch(SteamAccountState.OFFLINE), queue.observe("idle", SteamAccountState.OFFLINE))
        assertNull(queue.observe("idle", SteamAccountState.OFFLINE))
    }

    @Test fun importedFilesRequireRegistrationOnlyWhenOnline() {
        files = GameAvailability.IMPORTED
        val model = LauncherViewModel(repository, SavedStateHandle())
        model.resume()
        assertEquals(LaunchPlan.Local, model.state.value.plan)
        account.value = SteamAccountState.READY
        assertEquals(LaunchPlan.Register, model.state.value.plan)
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopDestination.Install, model.state.value.desktop)
        model.leaveDesktop()
        account.value = SteamAccountState.OFFLINE
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopDestination.Play, model.state.value.desktop)
    }

    @Test fun aLateLoginDoesNotImplyInstallationConsent() {
        val queue = DesktopRequests()
        queue.start(Mode.GAME)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("idle", SteamAccountState.READY))
        queue.installationRequired(offline = false)
        assertNull(queue.observe("idle", SteamAccountState.READY))
        assertEquals("install-required", queue.route.waiting)
        queue.cancelPending()
        queue.request(Mode.GAME)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("idle", SteamAccountState.READY))
    }

    @Test fun connectionTimeoutCanBeRetriedWithoutDroppingTheSteamRequest() {
        var time = 0L
        val queue = DesktopRequests { time }
        queue.start(Mode.GAME)
        assertNull(queue.observe("idle", SteamAccountState.CONNECTING))
        time += 30_000_000_000L
        assertNull(queue.observe("idle", SteamAccountState.STARTING))
        assertEquals("connection-timeout", queue.route.waiting)
        queue.retryConnection()
        assertNull(queue.observe("idle", SteamAccountState.CONNECTING))
        assertEquals("connecting", queue.route.waiting)
        assertNull(queue.observe("idle", SteamAccountState.READY, SteamCloudSync.Status.STALLED))
        assertEquals("cloud-stalled", queue.route.waiting)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("idle", SteamAccountState.READY))
        assertNull(queue.observe("game", SteamAccountState.READY))
        assertEquals(DesktopCommand.RecheckSteam, queue.observe("steam-init-failed", SteamAccountState.READY))
        assertNull(queue.observe("steam-init-failed", SteamAccountState.VERIFYING))
        assertNull(queue.observe("steam-init-failed", SteamAccountState.SIGNED_OUT))
        assertEquals("account-required", queue.route.waiting)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("steam-init-failed", SteamAccountState.READY))
        assertNull(queue.observe("game", SteamAccountState.READY))
        assertNull(queue.observe("steam-init-failed", SteamAccountState.READY))
        assertFalse(queue.awaitingLaunch)
        queue.request(Mode.GAME)
        assertEquals(DesktopCommand.Launch(SteamAccountState.READY), queue.observe("steam-init-failed", SteamAccountState.READY))
    }

    @Test fun mobileGLBackendIsIndependentFromRendererPriority() {
        assertEquals(MobileGLBackend.GLES, MobileGLBackend.from(null))
        assertEquals(MobileGLBackend.GLES, MobileGLBackend.from("unknown"))
        var saved: String? = null
        val store = GameSettingsRepository(GameSettings()) { _, next -> saved = next.mobileGLBackend.value }
        val vm = SettingsViewModel(store)
        vm.applyChange(SettingChange.Backend(MobileGLBackend.VULKAN))
        assertEquals(MobileGLBackend.VULKAN, MobileGLBackend.from(saved))
        assertFalse(vm.state.value.preferMobileGL)
        vm.applyChange(SettingChange.PreferMobileGL(true))
        assertEquals(MobileGLBackend.VULKAN, vm.state.value.mobileGLBackend)
    }

    @Test fun mobileGlIsAnOptInPreferenceSharedByGameRequests() {
        val writes = mutableListOf<Boolean>()
        val store = GameSettingsRepository(GameSettings()) { _, next -> writes.add(next.preferMobileGL) }
        val home = SettingsViewModel(store)
        assertFalse(home.state.value.preferMobileGL)
        home.applyChange(SettingChange.PreferMobileGL(true))
        assertTrue(SettingsViewModel(store).state.value.preferMobileGL)
        home.applyChange(SettingChange.PreferMobileGL(true))
        home.applyChange(SettingChange.PreferMobileGL(false))
        assertEquals(listOf(true, false), writes)
    }

    @Test fun fullscreenDefaultsOnAndChangesAreSharedAcrossScreens() {
        val writes = mutableListOf<Boolean>()
        val store = GameSettingsRepository(GameSettings()) { _, next -> writes.add(next.fullscreen) }
        val home = SettingsViewModel(store)
        val game = SettingsViewModel(store)
        assertTrue(home.state.value.fullscreen)
        home.applyChange(SettingChange.Fullscreen(false))
        assertFalse(game.state.value.fullscreen)
        game.applyChange(SettingChange.Fullscreen(false))
        game.applyChange(SettingChange.Fullscreen(true))
        assertTrue(home.state.value.fullscreen)
        assertEquals(listOf(false, true), writes)
    }

    @Test fun gameUiScaleSnapsAndDoesNotChangeResolution() {
        val initial = GameSettings(resolutionPercent = 75)
        val model = SettingsViewModel(GameSettingsRepository(initial) { _, _ -> })
        assertEquals(100, model.state.value.uiScalePercent)
        for ((input, expected) in listOf(0 to 50, 107 to 105, 108 to 110, 200 to 150)) {
            model.applyChange(SettingChange.UiScale(input))
            assertEquals(initial.copy(uiScalePercent = expected), model.state.value)
        }
    }

    @Test fun debugModeIsOptInAndPersistsChangesOnly() {
        val writes = mutableListOf<Boolean>()
        val store = GameSettingsRepository(GameSettings()) { _, next -> writes.add(next.debugMode) }
        val settings = SettingsViewModel(store)
        assertFalse(settings.state.value.debugMode)
        settings.applyChange(SettingChange.DebugMode(true))
        settings.applyChange(SettingChange.DebugMode(true))
        assertTrue(settings.state.value.debugMode)
        settings.applyChange(SettingChange.DebugMode(false))
        assertEquals(listOf(true, false), writes)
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
        val model = SteamDesktopViewModel(text, history, repository, com.youfeng.pabox.diagnostics.DiagnosticAlerts())
        account.value = SteamAccountState.READY
        model.start(Mode.GAME)
        model.request(Mode.GAME, gameRunning = false)
        assertEquals(0, retries)
        model.present(false, false, "cloud-stalled")
        assertEquals(StatusAction.UseLocalSaves, model.state.value.status?.secondaryAction)
        model.present(false, false, "steam-init-failed")
        assertEquals(StatusAction.RetryLaunch, model.state.value.status?.action)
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
