package com.youfeng.pabox.ui.desktop

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation3.runtime.NavKey
import com.youfeng.pabox.R
import com.youfeng.pabox.data.LauncherRepository
import com.youfeng.pabox.data.StartupHistory
import com.youfeng.pabox.data.StartupText
import com.youfeng.pabox.diagnostics.DiagnosticAlerts
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.steam.SteamClientPage
import com.youfeng.pabox.steam.install.SteamInstallProgress
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal enum class SteamPage : NavKey { Desktop, Controls, Gamepad }
internal enum class DesktopMenu { Controls, Resolution, FrameRate, TouchTools }
internal enum class StatusAction {
    OpenAccount, SwitchAccount, RetryLicense, PlayOffline, RetryConnection, RetryLaunch,
    KeepWaiting, UseLocalSaves, ReturnHome,
}

internal data class DesktopUiState(
    val page: SteamPage = SteamPage.Desktop,
    val menu: DesktopMenu? = null,
    val controlsVisible: Boolean = true,
    val mapAvailable: Boolean = false,
    val mapTool: MapTool? = null,
    val selectedStaff: Int = 0,
    val staffMultiselect: Boolean = false,
    val canDrawRoutes: Boolean = false,
    val status: SteamStatusCard? = null,
    val gameVisible: Boolean = false,
    val keyboardEnabled: Boolean = false,
    val backVisible: Boolean = false,
    val fps: Int? = null,
) {
    val isDesktop get() = page == SteamPage.Desktop
    val pages get() = if (isDesktop) listOf(page) else listOf(SteamPage.Desktop, page)
}

/** Screen state only. Session commands belong to the worker that will consume them. */
@HiltViewModel
internal class SteamDesktopViewModel @Inject constructor(
    private val text: StartupText,
    private val history: StartupHistory,
    private val accounts: LauncherRepository,
    private val alerts: DiagnosticAlerts,
) : ViewModel() {
    private val current = MutableStateFlow(DesktopUiState())
    val state = current.asStateFlow()
    val isDesktop get() = current.value.isDesktop
    private lateinit var startup: SteamStartupStatus

    fun start(mode: DesktopMode) {
        // A new host owns new surfaces. Keep an open editor across Activity recreation.
        current.update { DesktopUiState(page = it.page) }
        resetStartup(mode.runsGame())
        setControls(false, false, !mode.runsGame())
        preparingRuntime(mode.runsGame())
    }

    fun request(mode: DesktopMode, gameRunning: Boolean) {
        showPage(SteamPage.Desktop)
        if (!gameRunning) resetStartup(mode.runsGame())
    }

    private fun resetStartup(play: Boolean) {
        if (::startup.isInitialized) startup.hide()
        startup = SteamStartupStatus(text, history, viewModelScope, ::setStatus, play)
    }

    fun showPage(page: SteamPage) = current.update { it.copy(page = page, menu = null) }
    fun showMapTool(available: Boolean, tool: MapTool?, routes: Boolean, selectedStaff: Int = 0, staffMultiselect: Boolean = false) {
        val state = current.value
        if (state.mapAvailable == available && state.mapTool == tool && state.canDrawRoutes == routes &&
            state.selectedStaff == selectedStaff && state.staffMultiselect == staffMultiselect
        ) return
        current.update {
            it.copy(mapAvailable = available, mapTool = tool, canDrawRoutes = routes, selectedStaff = selectedStaff, staffMultiselect = staffMultiselect,
                menu = it.menu.takeUnless { kind -> !available && kind == DesktopMenu.TouchTools })
        }
    }
    fun showMenu(menu: DesktopMenu?) = current.update { it.copy(menu = menu) }
    fun setControlsVisible(visible: Boolean) = current.update { it.copy(controlsVisible = visible) }
    fun setFps(fps: Int?) = current.update { it.copy(fps = fps) }
    private fun setStatus(status: SteamStatusCard?) = current.update { it.copy(status = status) }
    fun setControls(game: Boolean, keyboard: Boolean, back: Boolean) = current.update {
        it.copy(gameVisible = game, keyboardEnabled = keyboard, backVisible = back, menu = if (game) it.menu else null)
    }

    fun preparingRuntime(launchingGame: Boolean, percent: Int? = null) {
        if (percent == null) startup.show(SteamStartupStatus.Stage.RUNTIME,
            if (launchingGame) R.string.steam_preparing_game else R.string.steam_client_preparing)
        else startup.show(SteamStartupStatus.Stage.RUNTIME, text.getString(R.string.steam_desktop_preparing, percent), percent)
    }

    fun staging() = startup.showMessage(R.string.steam_existing_files_preparing)
    fun startingSteam() = startup.show(SteamStartupStatus.Stage.STEAM, R.string.steam_desktop_starting)
    fun gameFailure() = alerts.show(DiagnosticAlerts.Reason.GAME)

    fun failed(launchingGame: Boolean, clientDownload: Boolean, serious: Boolean) {
        if (!clientDownload && serious) alerts.show(DiagnosticAlerts.Reason.RUNTIME)
        val message = when {
            clientDownload -> R.string.steam_client_download_failed
            launchingGame -> R.string.steam_desktop_game_failed
            else -> R.string.steam_desktop_start_failed
        }
        startup.showMessage(message, waiting = false)
    }
    fun preparingArchive(archive: String) {
        startup.show(
            SteamStartupStatus.Stage.ARCHIVE, text.getString(R.string.steam_preprocessing_archive, archive), -1
        )
    }

    fun retryLicense() = accounts.retryLicense()

    override fun onCleared() {
        if (::startup.isInitialized) startup.hide()
    }

    fun showInstallStatus(status: SteamInstallProgress.Status) {
        when (status.phase) {
            SteamInstallProgress.Phase.VERIFYING ->
                startup.show(SteamStartupStatus.Stage.VERIFY_INSTALL, R.string.steam_install_verifying)
            SteamInstallProgress.Phase.DOWNLOADING -> {
                val stage = if (status.runtimeOnly) SteamStartupStatus.Stage.DOWNLOAD_RUNTIME
                    else SteamStartupStatus.Stage.DOWNLOAD_GAME
                if (status.percent >= 0) {
                    val title = if (status.runtimeOnly) R.string.steam_runtime_downloading else R.string.steam_downloading
                    startup.show(stage, text.getString(title, status.percent), status.percent)
                } else {
                    startup.show(stage, if (status.runtimeOnly) R.string.steam_runtime_download
                        else R.string.steam_desktop_download_game)
                }
            }
            SteamInstallProgress.Phase.STAGING -> {
                val title = when {
                    status.runtimeOnly && status.percent >= 0 -> text.getString(R.string.steam_runtime_writing_percent, status.percent)
                    status.runtimeOnly -> text.getString(R.string.steam_runtime_writing)
                    status.percent >= 0 -> text.getString(R.string.steam_install_writing_percent, status.percent)
                    else -> text.getString(R.string.steam_install_writing)
                }
                startup.show(SteamStartupStatus.Stage.STAGE_INSTALL, title, status.percent, estimate = false)
            }
            SteamInstallProgress.Phase.FINISHING ->
                startup.show(SteamStartupStatus.Stage.FINISH_INSTALL, R.string.steam_install_finishing)
            SteamInstallProgress.Phase.SYNCING_SAVES ->
                startup.show(SteamStartupStatus.Stage.SYNC_SAVES, R.string.steam_install_syncing_saves)
            SteamInstallProgress.Phase.PREPARING ->
                startup.show(SteamStartupStatus.Stage.STAGE_INSTALL, R.string.steam_install_preparing)
        }
    }

    fun present(visible: Boolean, startingGame: Boolean, phase: String, client: SteamClientPage? = null) {
        if (startingGame || phase == "workshop" || phase == "account" || phase == "install" || phase == "install-confirm") {
            startup.complete(SteamStartupStatus.Stage.STEAM)
        }
        if (visible && startingGame) {
            startup.complete(SteamStartupStatus.Stage.GAME)
            startup.gameShown()
        }
        setControls(visible && startingGame, visible, client != null)
        when {
            visible || phase == "idle" -> startup.hide()
            phase == "game-exiting" -> startup.showMessage(R.string.steam_desktop_game_exiting)
            phase == "account" -> startup.showMessage(R.string.steam_account_opening)
            phase == "workshop" -> startup.showMessage(R.string.steam_workshop_opening)
            phase == "shutdown" -> startup.showMessage(R.string.steam_desktop_shutting_down)
            phase == "retrying" -> startup.showMessage(R.string.steam_desktop_retrying)
            phase == "cloud-stalled" -> {
                startup.hide()
                setStatus(SteamStatusCard(
                    text.getString(R.string.steam_cloud_stalled),
                    detail = text.getString(R.string.steam_cloud_stalled_detail), waiting = false,
                    actionLabel = text.getString(R.string.steam_keep_waiting), action = StatusAction.KeepWaiting,
                    secondaryActionLabel = text.getString(R.string.steam_use_local_saves),
                    secondaryAction = StatusAction.UseLocalSaves,
                ))
            }
            phase == "install-required" || phase == "offline-install" -> {
                startup.hide()
                setStatus(SteamStatusCard(
                    text.getString(if (phase == "offline-install") R.string.steam_offline_install_required
                        else R.string.steam_registration_required),
                    waiting = false, actionLabel = text.getString(R.string.steam_return_home),
                    action = StatusAction.ReturnHome,
                ))
            }
            phase == "connection-timeout" || phase == "steam-init-failed" -> {
                startup.hide()
                val timeout = phase == "connection-timeout"
                setStatus(SteamStatusCard(
                    text.getString(if (timeout) R.string.steam_connection_timeout else R.string.steam_api_failed),
                    waiting = false, actionLabel = text.getString(R.string.steam_retry_launch),
                    action = if (timeout) StatusAction.RetryConnection else StatusAction.RetryLaunch,
                    secondaryActionLabel = text.getString(R.string.steam_account_open),
                    secondaryAction = StatusAction.OpenAccount,
                ))
            }
            phase == "offline-choice" -> {
                startup.hide()
                setStatus(SteamStatusCard(
                    text.getString(R.string.steam_account_offline),
                    detail = text.getString(R.string.steam_offline_launch_detail), waiting = false,
                    actionLabel = text.getString(R.string.steam_account_retry), action = StatusAction.RetryLicense,
                    secondaryActionLabel = text.getString(R.string.steam_offline_launch),
                    secondaryAction = StatusAction.PlayOffline,
                ))
            }
            phase == "connecting" -> startup.showMessage(R.string.steam_account_connecting)
            phase == "syncing-saves" -> startup.show(SteamStartupStatus.Stage.SYNC_SAVES, R.string.steam_install_syncing_saves)
            phase == "license-checking" -> startup.showMessage(R.string.steam_account_verifying)
            phase == "account-rejected" || phase == "license-failed" -> {
                startup.hide()
                val rejected = phase == "account-rejected"
                setStatus(SteamStatusCard(
                    text.getString(if (rejected) R.string.steam_account_rejected else R.string.steam_account_verify_failed),
                    detail = text.getString(if (rejected) R.string.steam_account_rejected_detail else R.string.steam_account_verify_failed_detail),
                    waiting = false,
                    actionLabel = text.getString(if (rejected) R.string.steam_account_switch else R.string.steam_account_retry),
                    action = if (rejected) StatusAction.SwitchAccount else StatusAction.RetryLicense,
                    secondaryActionLabel = if (rejected) text.getString(R.string.steam_account_retry) else null,
                    secondaryAction = if (rejected) StatusAction.RetryLicense else null,
                ))
            }
            phase == "account-required" -> {
                startup.hide()
                setStatus(SteamStatusCard(
                    text.getString(R.string.steam_account_required),
                    detail = text.getString(if (client == SteamClientPage.WORKSHOP)
                        R.string.steam_account_workshop_required else R.string.steam_account_install_required), waiting = false,
                    actionLabel = text.getString(R.string.steam_account_open), action = StatusAction.OpenAccount,
                ))
            }
            phase == "game-failed" -> startup.showMessage(R.string.steam_desktop_game_failed, waiting = false)
            startingGame -> startup.show(SteamStartupStatus.Stage.GAME, R.string.steam_desktop_game_starting)
            phase == "install" || phase == "install-confirm" ->
                startup.show(SteamStartupStatus.Stage.STAGE_INSTALL, R.string.steam_install_preparing)
            phase == "preparing" -> startup.show(SteamStartupStatus.Stage.PREPARE_GAME, R.string.steam_preparing_game)
            phase == "extracting" -> startup.show(SteamStartupStatus.Stage.EXTRACT, R.string.steam_desktop_extracting)
            phase.startsWith("update:") -> {
                val percent = phase.removePrefix("update:").toIntOrNull()?.coerceIn(0, 100) ?: return
                startup.show(SteamStartupStatus.Stage.UPDATE,
                    text.getString(R.string.steam_desktop_updating, percent.toString()), percent)
            }
            else -> preparingRuntime(client == null)
        }
    }
}
