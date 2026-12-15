package com.youfeng.pabox.ui.launcher

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavKey
import com.youfeng.pabox.data.LauncherRepository
import com.youfeng.pabox.steam.SteamDesktopSession
import com.youfeng.pabox.steam.account.SteamAccountState
import com.youfeng.pabox.steam.account.canUseWorkshop
import com.youfeng.pabox.steam.install.GameAvailability
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class LauncherPage : NavKey { Home, Settings, Desktop }
internal enum class LauncherAction { Primary, Workshop, Account, Settings, Back, ConfirmDownload, DismissPrompt }
internal enum class DesktopDestination(val mode: SteamDesktopSession.Mode) {
    Play(SteamDesktopSession.Mode.GAME), Install(SteamDesktopSession.Mode.INSTALL),
    Workshop(SteamDesktopSession.Mode.WORKSHOP), Account(SteamDesktopSession.Mode.ACCOUNT),
}

internal data class LauncherUiState(
    val page: LauncherPage = LauncherPage.Home,
    val desktop: DesktopDestination? = null,
    val files: GameAvailability? = null,
    val account: SteamAccountState = SteamAccountState.STOPPED,
    val accountPrompt: Boolean = false,
    val pendingDownload: DesktopDestination? = null,
    val closing: Boolean = false,
) {
    val plan get() = files?.let { LaunchPlan.resolve(it, account) }
    val pages get() = buildList {
        add(LauncherPage.Home)
        if (page == LauncherPage.Settings) add(page)
        if (desktop != null) add(LauncherPage.Desktop)
    }
}

@HiltViewModel
internal class LauncherViewModel @Inject constructor(
    private val repository: LauncherRepository,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    private val current = MutableStateFlow(LauncherUiState(
        page = if (savedState.get<Boolean>(SETTINGS) == true) LauncherPage.Settings else LauncherPage.Home,
        account = repository.account.value,
    ))
    val state = current.asStateFlow()
    private var refresh: Job? = null
    private var checkingClient: Job? = null

    init {
        viewModelScope.launch {
            repository.account.collect { account ->
                current.update {
                    it.copy(
                        account = account,
                        accountPrompt = it.accountPrompt && !account.canUseWorkshop,
                    )
                }
            }
        }
    }

    fun resume() {
        refresh?.cancel()
        refresh = viewModelScope.launch {
            val files = repository.availability()
            current.update { it.copy(files = files) }
        }
    }

    fun dispatch(action: LauncherAction) {
        val ui = current.value
        if (ui.closing || ui.desktop != null) return
        if (checkingClient?.isActive == true) {
            if (action != LauncherAction.Back && action != LauncherAction.DismissPrompt) return
            checkingClient?.cancel()
        }
        when (action) {
            LauncherAction.Primary -> {
                if (ui.accountPrompt || ui.pendingDownload != null) return
                val plan = ui.plan ?: return
                // An account event may arrive between the displayed action and the tap.
                if (ui.account != repository.account.value) return
                when (val destination = plan.destination) {
                    null -> repository.retryLicense()
                    DesktopDestination.Play -> open(destination)
                    else -> requestSteam(destination)
                }
            }
            LauncherAction.Workshop -> {
                if (repository.account.value.canUseWorkshop) open(DesktopDestination.Workshop)
                else current.update { it.copy(accountPrompt = true) }
            }
            LauncherAction.Account -> requestSteam(DesktopDestination.Account)
            LauncherAction.ConfirmDownload -> ui.pendingDownload?.let { destination ->
                if (destination == DesktopDestination.Install && ui.plan?.destination != destination) dismissPrompt()
                else open(destination)
            }
            LauncherAction.Settings -> navigate(LauncherPage.Settings)
            LauncherAction.DismissPrompt -> dismissPrompt()
            LauncherAction.Back -> when {
                ui.accountPrompt || ui.pendingDownload != null -> dismissPrompt()
                ui.page == LauncherPage.Settings -> navigate(LauncherPage.Home)
                else -> current.update { it.copy(closing = true) }
            }
        }
    }

    private fun requestSteam(destination: DesktopDestination) {
        checkingClient = viewModelScope.launch {
            val installed = repository.hasSteamClient()
            if (destination == DesktopDestination.Install && current.value.plan?.destination != destination) return@launch
            if (installed) open(destination)
            else current.update { it.copy(accountPrompt = false, pendingDownload = destination) }
        }
    }

    private fun dismissPrompt() {
        current.update { it.copy(accountPrompt = false, pendingDownload = null) }
    }

    private fun open(destination: DesktopDestination) {
        current.update { it.copy(desktop = destination, accountPrompt = false, pendingDownload = null) }
    }

    fun leaveDesktop() {
        current.update { it.copy(desktop = null) }
    }

    private fun navigate(page: LauncherPage) {
        savedState[SETTINGS] = page == LauncherPage.Settings
        current.update { it.copy(page = page) }
    }

    private companion object { const val SETTINGS = "launcher_settings_page" }
}
