package com.youfeng.pabox.ui.launcher

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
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
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.NavDisplay
import com.youfeng.pabox.R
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
    onDesktopBack: () -> Unit, desktopContent: @Composable () -> Unit,
) {
    if (ui.closing) {
        DesktopScreen(
            SteamStatusCard(stringResource(R.string.steam_desktop_shutting_down)),
            gameVisible = false, keyboardEnabled = false, backVisible = false,
            onKeyboard = {}, onSettings = {}, onBack = {},
        ) {}
        return
    }
    if (ui.accountPrompt) {
        AlertDialog(
            onDismissRequest = { onAction(LauncherAction.DismissPrompt) },
            title = { Text(stringResource(R.string.steam_account_required)) },
            text = { Text(stringResource(R.string.steam_account_workshop_required)) },
            confirmButton = { TextButton({ onAction(LauncherAction.Account) }) {
                Text(stringResource(R.string.steam_account_open))
            } },
            dismissButton = { TextButton({ onAction(LauncherAction.DismissPrompt) }) {
                Text(stringResource(android.R.string.cancel))
            } },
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
                    LauncherPage.Home -> latest.installed?.let { installed ->
                        LauncherScreen(
                            installed = installed, accountState = latest.account,
                            onPlay = { onAction(LauncherAction.Play) },
                            onWorkshop = { onAction(LauncherAction.Workshop) },
                            onAccount = { onAction(LauncherAction.Account) },
                            onGitHub = onGitHub,
                            onSettings = { onAction(LauncherAction.Settings) },
                            artwork = remember(latest.artwork) { latest.artwork?.asImageBitmap() },
                        )
                    }
                    LauncherPage.Desktop -> currentDesktop()
                    LauncherPage.Settings -> LauncherSettingsScreen(
                        preferences, { onAction(LauncherAction.Back) }, latest.account,
                        onAccount = { onAction(LauncherAction.Account) }, onChange = onSetting,
                    )
                }
            }
        },
    )
}

@Composable
internal fun LauncherScreen(
    installed: Boolean,
    onPlay: () -> Unit,
    onWorkshop: () -> Unit,
    onGitHub: () -> Unit,
    onSettings: () -> Unit = {},
    artwork: ImageBitmap? = null,
    accountState: SteamAccountState = SteamAccountState.STOPPED,
    onAccount: () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    BoxWithConstraints(
        Modifier.fillMaxSize().background(colors.background)
            .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime)),
    ) {
        val wide = maxWidth >= 720.dp
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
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
                        GameCover(artwork, Modifier.weight(1.2f))
                        LauncherActions(
                            installed, onPlay, onWorkshop, onGitHub, onSettings, accountState, onAccount,
                            Modifier.weight(1f),
                        )
                    }
                } else {
                    GameCover(artwork, Modifier.fillMaxWidth())
                    LauncherActions(installed, onPlay, onWorkshop, onGitHub, onSettings, accountState, onAccount)
                }
            }
        }
    }
}

@Composable
private fun GameCover(artwork: ImageBitmap?, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val gameTitle = stringResource(R.string.steam_game_title)
    Surface(modifier, shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainerLow) {
        Column {
            Crossfade(
                targetState = artwork,
                modifier = Modifier.fillMaxWidth().aspectRatio(460f / 215f).semantics { heading() },
                animationSpec = tween(180),
                label = "Game cover",
            ) { image ->
                if (image != null) {
                    Image(image, gameTitle, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                } else {
                    Box(Modifier.fillMaxSize().background(colors.tertiaryContainer), contentAlignment = Alignment.Center) {
                        Text(gameTitle, Modifier.padding(20.dp),
                            color = colors.onTertiaryContainer, style = MaterialTheme.typography.displaySmall)
                    }
                }
            }
            Row(
                Modifier.padding(horizontal = 17.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_steam), null, Modifier.size(20.dp))
                Text(stringResource(R.string.steam_linux_platform), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun LauncherActions(
    installed: Boolean,
    onPlay: () -> Unit,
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
                    if (installed) {
                        Row(
                            Modifier.padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.CheckCircle, null, Modifier.size(19.dp), tint = colors.secondary)
                            Text(stringResource(R.string.steam_ready), color = colors.onSurfaceVariant,
                                style = MaterialTheme.typography.bodyMedium)
                        }
                    } else {
                        Text(
                            AnnotatedString.fromHtml(
                                stringResource(R.string.steam_first_install_terms),
                                linkStyles = TextLinkStyles(style = SpanStyle(
                                    color = colors.primary, textDecoration = TextDecoration.Underline,
                                )),
                            ),
                            Modifier.padding(horizontal = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                            color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                Button(onPlay, Modifier.fillMaxWidth().heightIn(min = 56.dp), shape = MaterialTheme.shapes.large) {
                    if (installed) {
                        Icon(Icons.Filled.PlayArrow, null, Modifier.size(21.dp))
                    } else {
                        Icon(painterResource(R.drawable.ic_steam), null, Modifier.size(21.dp))
                    }
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(if (installed) R.string.steam_play else R.string.steam_install_consent))
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            AnimatedVisibility(
                visible = accountState != SteamAccountState.OFFLINE,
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
    PABoxTheme { LauncherScreen(false, {}, {}, {}) }
}

@Preview(name = "Library landscape", widthDp = 880, heightDp = 400, uiMode = 0x20)
@Composable
private fun LauncherInstalledPreview() {
    PABoxTheme { LauncherScreen(true, {}, {}, {}) }
}
