package com.youfeng.pabox.ui.launcher

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavKey
import com.youfeng.pabox.data.LauncherRepository
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.domain.launch.GameAvailability
import com.youfeng.pabox.domain.launch.LaunchPlan
import com.youfeng.pabox.domain.launch.SteamAccountState
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class LauncherPage : NavKey { Home, Settings, Desktop }
internal enum class LauncherAction { Primary, Workshop, Account, Settings, Back, ConfirmDownload, DismissPrompt }

internal sealed interface LauncherPrompt {
    data object AccountRequired : LauncherPrompt
    data class Download(val destination: DesktopMode) : LauncherPrompt
}

internal data class LauncherUiState(
    val page: LauncherPage = LauncherPage.Home,
    val desktop: DesktopMode? = null,
    val files: GameAvailability? = null,
    val account: SteamAccountState = SteamAccountState.STOPPED,
    val prompt: LauncherPrompt? = null,
    val closing: Boolean = false,
) {
    val plan get() = files?.let { LaunchPlan.resolve(it, account) }
    fun withoutStalePrompt(): LauncherUiState = when (prompt) {
        LauncherPrompt.AccountRequired -> if (account.canUseWorkshop) copy(prompt = null) else this
        is LauncherPrompt.Download -> if (prompt.destination == DesktopMode.INSTALL &&
            plan?.destination != DesktopMode.INSTALL
        ) copy(prompt = null) else this
        null -> this
    }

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
                current.update { it.copy(account = account).withoutStalePrompt() }
            }
        }
    }

    fun resume() {
        if (current.value.closing || current.value.desktop != null) return
        refresh?.cancel()
        refresh = viewModelScope.launch {
            val files = repository.availability()
            ensureActive()
            current.update { it.copy(files = files).withoutStalePrompt() }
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
                if (ui.prompt != null) return
                val plan = ui.plan ?: return
                // An account event may arrive between the displayed action and the tap.
                if (ui.account != repository.account.value) return
                when (val destination = plan.destination) {
                    null -> repository.retryLicense()
                    DesktopMode.GAME -> open(destination)
                    else -> requestSteam(destination)
                }
            }
            LauncherAction.Workshop -> {
                if (repository.account.value.canUseWorkshop) open(DesktopMode.WORKSHOP)
                else current.update { it.copy(prompt = LauncherPrompt.AccountRequired) }
            }
            LauncherAction.Account -> requestSteam(DesktopMode.ACCOUNT)
            LauncherAction.ConfirmDownload -> (ui.prompt as? LauncherPrompt.Download)?.destination?.let { destination ->
                if (destination == DesktopMode.INSTALL && !canInstall()) dismissPrompt()
                else open(destination)
            }
            LauncherAction.Settings -> navigate(LauncherPage.Settings)
            LauncherAction.DismissPrompt -> dismissPrompt()
            LauncherAction.Back -> when {
                ui.prompt != null -> dismissPrompt()
                ui.page == LauncherPage.Settings -> navigate(LauncherPage.Home)
                else -> current.update { it.copy(closing = true) }
            }
        }
    }

    private fun canInstall(): Boolean {
        val ui = current.value
        return ui.account == repository.account.value && ui.plan?.destination == DesktopMode.INSTALL
    }

    private fun requestSteam(destination: DesktopMode) {
        checkingClient = viewModelScope.launch {
            val installed = repository.hasSteamClient()
            ensureActive()
            if (destination == DesktopMode.INSTALL && !canInstall()) return@launch
            if (installed) open(destination)
            else current.update { it.copy(prompt = LauncherPrompt.Download(destination)) }
        }
    }

    private fun dismissPrompt() {
        current.update { it.copy(prompt = null) }
    }

    private fun open(destination: DesktopMode) {
        refresh?.cancel()
        current.update { it.copy(desktop = destination, prompt = null) }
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
