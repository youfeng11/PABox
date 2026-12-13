package com.youfeng.pabox.ui.launcher

import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavKey
import com.youfeng.pabox.data.LauncherRepository
import com.youfeng.pabox.steam.SteamDesktopSession
import com.youfeng.pabox.steam.account.SteamAccountState
import com.youfeng.pabox.steam.account.canUseWorkshop
import com.youfeng.pabox.steam.install.GameAvailability
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class LauncherPage : NavKey { Home, Settings, Desktop }
internal enum class LauncherAction { Play, Workshop, Account, Settings, Back, DismissPrompt }
internal enum class DesktopDestination(val mode: SteamDesktopSession.Mode) {
    Play(SteamDesktopSession.Mode.GAME), Install(SteamDesktopSession.Mode.GAME),
    Workshop(SteamDesktopSession.Mode.WORKSHOP), Account(SteamDesktopSession.Mode.ACCOUNT),
}

internal data class LauncherUiState(
    val page: LauncherPage = LauncherPage.Home,
    val desktop: DesktopDestination? = null,
    val installed: Boolean? = null,
    val account: SteamAccountState = SteamAccountState.STOPPED,
    val artwork: Bitmap? = null,
    val accountPrompt: Boolean = false,
    val closing: Boolean = false,
) {
    val pages get() = buildList {
        add(LauncherPage.Home)
        if (page == LauncherPage.Settings) add(page)
        if (desktop != null) add(LauncherPage.Desktop)
    }
}

internal class LauncherViewModel(
    private val repository: LauncherRepository,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    private val current = MutableStateFlow(LauncherUiState(
        page = if (savedState.get<Boolean>(SETTINGS) == true) LauncherPage.Settings else LauncherPage.Home,
        account = repository.account.value,
    ))
    val state = current.asStateFlow()
    private var availability: GameAvailability? = null
    private var refresh: Job? = null
    private var artwork: Job? = null
    private var language: String? = null

    init {
        viewModelScope.launch {
            repository.account.collect { account ->
                current.update {
                    it.copy(
                        account = account, installed = availability?.readyFor(account == SteamAccountState.READY),
                        accountPrompt = it.accountPrompt && !account.canUseWorkshop,
                    )
                }
            }
        }
    }

    fun resume(locale: String) {
        refresh?.cancel()
        refresh = viewModelScope.launch {
            val files = repository.availability()
            availability = files
            current.update { it.copy(installed = files.readyFor(it.account == SteamAccountState.READY)) }
        }
        if (locale == language && (current.value.artwork != null || artwork?.isActive == true)) return
        language = locale
        artwork?.cancel()
        artwork = viewModelScope.launch {
            val cover = repository.cover(locale)
            current.update { it.copy(artwork = cover) }
        }
    }

    fun dispatch(action: LauncherAction) {
        val ui = current.value
        if (ui.closing || ui.desktop != null) return
        when (action) {
            LauncherAction.Play -> when (ui.installed) {
                true -> open(DesktopDestination.Play)
                false -> open(DesktopDestination.Install)
                null -> Unit
            }
            LauncherAction.Workshop -> {
                if (repository.account.value.canUseWorkshop) open(DesktopDestination.Workshop)
                else current.update { it.copy(accountPrompt = true) }
            }
            LauncherAction.Account -> open(DesktopDestination.Account)
            LauncherAction.Settings -> navigate(LauncherPage.Settings)
            LauncherAction.DismissPrompt -> current.update { it.copy(accountPrompt = false) }
            LauncherAction.Back -> when {
                ui.accountPrompt -> current.update { it.copy(accountPrompt = false) }
                ui.page == LauncherPage.Settings -> navigate(LauncherPage.Home)
                else -> current.update { it.copy(closing = true) }
            }
        }
    }

    private fun open(destination: DesktopDestination) {
        current.update { it.copy(desktop = destination, accountPrompt = false) }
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
