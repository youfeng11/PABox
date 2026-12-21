package com.youfeng.pabox.ui.launcher

import androidx.lifecycle.SavedStateHandle
import com.youfeng.pabox.data.LauncherRepository
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.domain.launch.GameAvailability
import com.youfeng.pabox.domain.launch.LaunchPlan
import com.youfeng.pabox.domain.launch.SteamAccountState
import com.youfeng.pabox.steam.session.DesktopRequests
import com.youfeng.pabox.testing.MainDispatcherRule
import kotlin.coroutines.Continuation
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class LauncherViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private val account = MutableStateFlow(SteamAccountState.SIGNED_OUT)
    private var files = GameAvailability.REGISTERED
    private var clientInstalled = true
    private var retries = 0
    private val repository = object : LauncherRepository {
        override val account = this@LauncherViewModelTest.account
        override suspend fun hasSteamClient() = clientInstalled
        override suspend fun availability() = files
        override fun retryLicense() { retries++ }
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
        assertNull(model.state.value.prompt)
        assertEquals(LauncherPage.Home, model.state.value.page)
    }

    @Test fun onlyExplicitSteamActionsAskForTheClientDownload() {
        clientInstalled = false
        files = GameAvailability.LOCAL
        val model = LauncherViewModel(repository, SavedStateHandle())
        model.resume()
        assertNull(model.state.value.prompt)
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopMode.GAME, model.state.value.desktop)
        model.leaveDesktop()
        model.dispatch(LauncherAction.Settings)
        model.dispatch(LauncherAction.Account)
        assertNull(model.state.value.desktop)
        assertEquals(LauncherPrompt.Download(DesktopMode.ACCOUNT), model.state.value.prompt)
        model.dispatch(LauncherAction.DismissPrompt)
        model.dispatch(LauncherAction.ConfirmDownload)
        assertNull(model.state.value.desktop)
        assertEquals(LauncherPage.Settings, model.state.value.page)
        model.dispatch(LauncherAction.Account)
        model.dispatch(LauncherAction.ConfirmDownload)
        assertEquals(DesktopMode.ACCOUNT, model.state.value.desktop)
        assertNull(model.state.value.prompt)
        model.leaveDesktop()
        clientInstalled = true
        model.dispatch(LauncherAction.Account)
        assertEquals(DesktopMode.ACCOUNT, model.state.value.desktop)
        assertNull(model.state.value.prompt)
    }

    @Test fun accountAndWorkshopDoNotTriggerPlayAndSettingsAreRestored() {
        val saved = SavedStateHandle()
        val model = LauncherViewModel(repository, saved)
        model.resume()
        model.dispatch(LauncherAction.Workshop)
        assertEquals(LauncherPrompt.AccountRequired, model.state.value.prompt)
        model.dispatch(LauncherAction.Account)
        assertEquals(DesktopMode.ACCOUNT, model.state.value.desktop)
        account.value = SteamAccountState.READY
        assertEquals(DesktopMode.ACCOUNT, model.state.value.desktop)
        model.leaveDesktop()
        model.dispatch(LauncherAction.Workshop)
        assertEquals(DesktopMode.WORKSHOP, model.state.value.desktop)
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
        assertEquals(LauncherPrompt.Download(DesktopMode.ACCOUNT), model.state.value.prompt)
        model.dispatch(LauncherAction.ConfirmDownload)
        assertEquals(DesktopMode.ACCOUNT, model.state.value.desktop)
        clientInstalled = true
        account.value = SteamAccountState.READY
        model.leaveDesktop()
        assertNull(model.state.value.desktop)
        assertEquals(LaunchPlan.Install, model.state.value.plan)
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopMode.INSTALL, model.state.value.desktop)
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
        assertEquals(DesktopMode.ACCOUNT, model.state.value.desktop)
        val queue = DesktopRequests()
        queue.start(DesktopMode.ACCOUNT, SteamAccountState.REJECTED)
        assertTrue(queue.route.managingAccount)
        assertNull(queue.route.admissionPhase(SteamAccountState.REJECTED))
    }

    @Test fun refreshChangesInstallToPlayAndDuplicateRequestsAreIgnored() {
        account.value = SteamAccountState.READY
        files = GameAvailability.MISSING
        val model = LauncherViewModel(repository, SavedStateHandle())
        model.resume()
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopMode.INSTALL, model.state.value.desktop)
        model.dispatch(LauncherAction.Account)
        assertEquals(DesktopMode.INSTALL, model.state.value.desktop)
        model.leaveDesktop()
        files = GameAvailability.REGISTERED
        model.resume()
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopMode.GAME, model.state.value.desktop)
        model.leaveDesktop()
        model.dispatch(LauncherAction.Back)
        model.dispatch(LauncherAction.Primary)
        assertTrue(model.state.value.closing)
        assertNull(model.state.value.desktop)
    }

    @Test fun localFilesRequireRegistrationOnlyWhenOnline() {
        files = GameAvailability.LOCAL
        val model = LauncherViewModel(repository, SavedStateHandle())
        model.resume()
        assertEquals(LaunchPlan.Local, model.state.value.plan)
        account.value = SteamAccountState.READY
        assertEquals(LaunchPlan.Register, model.state.value.plan)
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopMode.INSTALL, model.state.value.desktop)
        model.leaveDesktop()
        account.value = SteamAccountState.OFFLINE
        model.dispatch(LauncherAction.Primary)
        assertEquals(DesktopMode.GAME, model.state.value.desktop)
    }

    @Test fun aLateNonCancellableReadCannotOverrideNewerAvailability() {
        lateinit var old: Continuation<GameAvailability>
        var first = true
        val delayed = object : LauncherRepository by repository {
            override suspend fun availability(): GameAvailability {
                if (!first) return GameAvailability.LOCAL
                first = false
                return suspendCoroutine { old = it }
            }
        }
        val model = LauncherViewModel(delayed, SavedStateHandle())
        model.resume()
        model.resume()
        old.resume(GameAvailability.MISSING)
        assertEquals(LaunchPlan.Local, model.state.value.plan)
    }

    @Test fun signOutWhileDownloadPromptIsVisibleInvalidatesInstallation() {
        account.value = SteamAccountState.READY
        clientInstalled = false
        files = GameAvailability.MISSING
        val model = LauncherViewModel(repository, SavedStateHandle())
        model.resume()
        model.dispatch(LauncherAction.Primary)
        assertEquals(LauncherPrompt.Download(DesktopMode.INSTALL), model.state.value.prompt)
        account.value = SteamAccountState.SIGNED_OUT
        assertNull(model.state.value.prompt)
        model.dispatch(LauncherAction.ConfirmDownload)
        assertNull(model.state.value.desktop)
    }

    @Test fun finishedClientCheckCannotReopenADismissedPrompt() {
        lateinit var old: Continuation<Boolean>
        val delayed = object : LauncherRepository by repository {
            override suspend fun hasSteamClient(): Boolean = suspendCoroutine { old = it }
        }
        val model = LauncherViewModel(delayed, SavedStateHandle())
        model.dispatch(LauncherAction.Workshop)
        model.dispatch(LauncherAction.Account)
        model.dispatch(LauncherAction.DismissPrompt)
        old.resume(true)
        assertNull(model.state.value.prompt)
        assertNull(model.state.value.desktop)
    }
}
