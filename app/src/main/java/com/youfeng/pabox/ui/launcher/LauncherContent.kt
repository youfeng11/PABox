package com.youfeng.pabox.ui.launcher

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import com.youfeng.pabox.R
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.ui.common.popPage
import com.youfeng.pabox.ui.common.pushPage
import com.youfeng.pabox.ui.desktop.DesktopScreen
import com.youfeng.pabox.ui.desktop.SteamStatusCard
import com.youfeng.pabox.ui.settings.LauncherSettingsScreen
import com.youfeng.pabox.ui.settings.SettingChange

@Composable
internal fun LauncherContent(
    ui: LauncherUiState, settings: GameSettings, onAction: (LauncherAction) -> Unit,
    onSetting: (SettingChange) -> Unit, onGitHub: () -> Unit,
    onDesktopBack: () -> Unit, onReport: () -> Unit, desktopContent: @Composable () -> Unit,
) {
    if (ui.closing) {
        DesktopScreen(
            SteamStatusCard(stringResource(R.string.launcher_closing)),
            gameVisible = false, keyboardEnabled = false, backVisible = false,
            onKeyboard = {}, onSettings = {}, onBack = {},
        ) {}
        return
    }
    if (ui.accountPrompt || ui.pendingDownload != null) {
        val download = ui.pendingDownload != null
        val dismiss = { onAction(LauncherAction.DismissPrompt) }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(if (download) R.string.steam_download_title else R.string.steam_account_required)) },
            text = { Text(stringResource(if (download) R.string.steam_download_notice else R.string.steam_account_workshop_required)) },
            confirmButton = {
                TextButton({ onAction(if (download) LauncherAction.ConfirmDownload else LauncherAction.Account) }) {
                    Text(stringResource(if (download) R.string.steam_download_confirm else R.string.steam_account_open))
                }
            },
            dismissButton = { TextButton(dismiss) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
    // Navigation 3 keeps entries while the stack is unchanged. Read live values inside each entry.
    val latest by rememberUpdatedState(ui)
    val preferences by rememberUpdatedState(settings)
    val currentDesktop by rememberUpdatedState(desktopContent)
    NavDisplay(
        backStack = ui.pages,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        onBack = { if (ui.desktop != null) onDesktopBack() else onAction(LauncherAction.Back) },
        // Rotation and SurfaceView attachment belong to the desktop. Never slide the live surface
        // or preview the launcher when a back gesture is being forwarded to the game as Escape.
        transitionSpec = {
            if (targetState.entries.lastOrNull()?.contentKey == LauncherPage.Desktop.name) {
                EnterTransition.None togetherWith ExitTransition.None
            } else pushPage()
        },
        popTransitionSpec = {
            if (initialState.entries.lastOrNull()?.contentKey == LauncherPage.Desktop.name) {
                fadeIn(tween(160)) togetherWith ExitTransition.None
            } else popPage()
        },
        predictivePopTransitionSpec = {
            if (initialState.entries.lastOrNull()?.contentKey == LauncherPage.Desktop.name) {
                EnterTransition.None togetherWith ExitTransition.None
            } else popPage()
        },
        entryProvider = { page ->
            NavEntry(page, contentKey = page.name) {
                when (page) {
                    LauncherPage.Home -> {
                        val plan = latest.plan
                        LauncherScreen(
                            plan = plan, accountState = latest.account, settings = preferences,
                            onPrimary = { if (plan != null && latest.plan == plan) onAction(LauncherAction.Primary) },
                            onWorkshop = { onAction(LauncherAction.Workshop) },
                            onAccount = { onAction(LauncherAction.Account) },
                            onGitHub = onGitHub,
                            onSettings = { onAction(LauncherAction.Settings) },
                        )
                    }
                    LauncherPage.Desktop -> currentDesktop()
                    LauncherPage.Settings -> LauncherSettingsScreen(
                        preferences, { onAction(LauncherAction.Back) }, latest.account,
                        onAccount = { onAction(LauncherAction.Account) }, onReport = onReport, onChange = onSetting,
                    )
                }
            }
        },
    )
}
