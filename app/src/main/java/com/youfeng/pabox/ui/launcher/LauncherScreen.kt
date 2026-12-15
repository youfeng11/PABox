package com.youfeng.pabox.ui.launcher

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.fromHtml
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import com.youfeng.pabox.R
import com.youfeng.pabox.ui.common.EdgeToEdgePage
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.steam.account.SteamAccountState
import com.youfeng.pabox.steam.account.canUseWorkshop
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.common.popPage
import com.youfeng.pabox.ui.common.pushPage
import com.youfeng.pabox.ui.common.summaryResource
import com.youfeng.pabox.ui.common.touchTarget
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
                    LauncherPage.Home -> latest.plan?.let { plan ->
                        LauncherScreen(
                            plan = plan, accountState = latest.account,
                            onPrimary = { if (latest.plan == plan) onAction(LauncherAction.Primary) },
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

@Composable
internal fun LauncherScreen(
    plan: LaunchPlan,
    onPrimary: () -> Unit,
    onWorkshop: () -> Unit,
    onGitHub: () -> Unit,
    onSettings: () -> Unit = {},
    accountState: SteamAccountState = SteamAccountState.STOPPED,
    onAccount: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    EdgeToEdgePage {
        val wide = maxWidth >= 720.dp
        Column(
            Modifier.widthIn(max = if (wide) 1100.dp else 516.dp).fillMaxWidth()
                .padding(horizontal = if (wide) 32.dp else 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                Modifier.heightIn(min = 40.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(painterResource(R.drawable.pridroid_logo), null, Modifier.size(30.dp))
                Text(stringResource(R.string.app_name), color = colors.onBackground,
                    style = MaterialTheme.typography.titleLarge)
            }
            if (wide) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GameCover(plan, Modifier.weight(1.2f))
                    LauncherActions(
                        plan, onPrimary, onWorkshop, onGitHub, onSettings, accountState, onAccount,
                        Modifier.weight(1f),
                    )
                }
            } else {
                GameCover(plan, Modifier.fillMaxWidth())
                LauncherActions(plan, onPrimary, onWorkshop, onGitHub, onSettings, accountState, onAccount)
            }
        }
    }
}

@Composable
private fun GameCover(plan: LaunchPlan, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val gameTitle = stringResource(R.string.steam_game_title)
    Surface(modifier, shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerLow) {
        Column {
            Image(
                painter = painterResource(R.drawable.game_header),
                contentDescription = gameTitle,
                modifier = Modifier.fillMaxWidth().aspectRatio(460f / 215f).semantics { heading() },
                contentScale = ContentScale.Fit,
            )
            Row(
                Modifier.padding(horizontal = 17.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val local = plan == LaunchPlan.Unpack || plan == LaunchPlan.Local
                if (local) Icon(Icons.Filled.PlayArrow, null, Modifier.size(20.dp))
                else Icon(painterResource(R.drawable.ic_steam), null, Modifier.size(20.dp))
                Text(stringResource(if (local) R.string.launcher_local_game else R.string.steam_linux_platform), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun LauncherActions(
    plan: LaunchPlan,
    onPrimary: () -> Unit,
    onWorkshop: () -> Unit,
    onGitHub: () -> Unit,
    onSettings: () -> Unit,
    accountState: SteamAccountState,
    onAccount: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Surface(
            Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = colors.surfaceContainerLow,
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth().animateContentSize(tween(200))) {
                    if (plan.destination != DesktopDestination.Install) {
                        Row(
                            Modifier.padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (plan.destination == DesktopDestination.Play && plan != LaunchPlan.Connecting) {
                                Icon(Icons.Filled.CheckCircle, null, Modifier.size(19.dp), tint = colors.secondary)
                            }
                            Text(stringResource(plan.detail), color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    } else {
                        Text(
                            AnnotatedString.fromHtml(
                                stringResource(plan.detail),
                                linkStyles = TextLinkStyles(style = SpanStyle(
                                    color = colors.primary, textDecoration = TextDecoration.Underline,
                                )),
                            ),
                            Modifier.padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                Button(onPrimary, Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = MaterialTheme.shapes.large) {
                    if (plan.destination == DesktopDestination.Play) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(21.dp))
                    } else {
                        Icon(painterResource(R.drawable.ic_steam), null, Modifier.size(21.dp))
                    }
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(plan.label))
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AnimatedVisibility(
                visible = accountState.canUseWorkshop || plan.destination == DesktopDestination.Play,
                enter = expandVertically(tween(200)) + fadeIn(tween(160)),
                exit = shrinkVertically(tween(180)) + fadeOut(tween(100)),
            ) {
                // Only change cards when the destination changes, not on each sign-in status update.
                AnimatedContent(
                    targetState = accountState,
                    contentKey = { it.canUseWorkshop },
                    transitionSpec = { fadeIn(tween(160, delayMillis = 70)) togetherWith fadeOut(tween(90)) },
                    label = "Steam shortcut",
                ) { account ->
                    val workshop = account.canUseWorkshop
                    val summary = when (account) {
                        SteamAccountState.READY -> R.string.steam_workshop_summary
                        SteamAccountState.OFFLINE -> R.string.steam_reconnect_summary
                        SteamAccountState.STOPPED, SteamAccountState.SIGNED_OUT -> R.string.steam_sign_in_summary
                        else -> account.summaryResource
                    }
                    LauncherLinkCard(
                        title = stringResource(if (workshop) R.string.steam_workshop_web else R.string.steam_account_title),
                        summary = stringResource(summary),
                        onClick = if (workshop) onWorkshop else onAccount,
                    ) { Icon(painterResource(R.drawable.ic_steam), null, it) }
                }
            }
            LauncherLinkCard(
                title = stringResource(R.string.launcher_settings),
                summary = stringResource(R.string.launcher_settings_summary),
                onClick = onSettings,
            ) { iconModifier ->
                Icon(painterResource(R.drawable.ic_game_settings), null, iconModifier)
            }
            LauncherLinkCard(
                title = stringResource(R.string.launcher_github),
                summary = stringResource(R.string.launcher_github_summary),
                onClick = onGitHub,
            ) { iconModifier ->
                Icon(
                    painterResource(R.drawable.ic_github),
                    contentDescription = null,
                    modifier = iconModifier,
                    tint = if (isSystemInDarkTheme()) Color.White else Color.Black,
                )
            }
        }
    }
}

@Composable
private fun LauncherLinkCard(
    title: String,
    summary: String,
    onClick: () -> Unit,
    icon: @Composable (Modifier) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainer,
    ) {
        ListItem(
            headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
            supportingContent = { Text(summary) },
            leadingContent = {
                Surface(shape = MaterialTheme.shapes.small, color = colors.secondaryContainer) {
                    Box(Modifier.size(39.dp), contentAlignment = Alignment.Center) {
                        icon(Modifier.size(22.dp))
                    }
                }
            },
            trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
            modifier = Modifier.touchTarget().clickable(onClick = onClick, role = Role.Button),
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
    }
}

@Preview(name = "Install", widthDp = 392, heightDp = 820)
@Composable
private fun LauncherInstallPreview() {
    PABoxTheme { LauncherScreen(LaunchPlan.SignIn, {}, {}, {}) }
}

@Preview(name = "Library landscape", widthDp = 880, heightDp = 400, uiMode = 0x20)
@Composable
private fun LauncherInstalledPreview() {
    PABoxTheme { LauncherScreen(LaunchPlan.Local, {}, {}, {}) }
}
