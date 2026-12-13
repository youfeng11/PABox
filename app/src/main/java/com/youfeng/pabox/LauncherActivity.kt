package com.youfeng.pabox

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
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

private enum class LauncherPage : NavKey { Home, Settings }

class LauncherActivity : AppCompatActivity() {
    private val installation = SteamGameInstallation()
    private val settings = InstanceSettings(SteamGameInstallation.DIRECTORY)
    private val pages = mutableStateListOf(LauncherPage.Home)
    private var installed by mutableStateOf(false)
    private var launchRequested = false
    private var accountPrompt by mutableStateOf(false)
    private var prelaunchLifecycle = false
    private var closingSteam by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState?.getBoolean(SAVED_SETTINGS_PAGE) == true) openSettings()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (pages.last() == LauncherPage.Settings) {
                    closeSettings()
                    return
                }
                if (closingSteam) return
                closingSteam = true
                SteamDesktopActivity.closeActiveSession {
                    if (!isDestroyed && !isFinishing) finishAffinity()
                }
            }
        })
        enableEdgeToEdge()
        SteamWindowInsets.hideStatusBar(window)
        installed = installation.isReady(this)
        setContent {
            PABoxTheme {
                if (closingSteam) {
                    DesktopScreen(
                        SteamStatusCard(stringResource(R.string.steam_desktop_shutting_down)),
                        gameVisible = false, keyboardEnabled = false, backVisible = false,
                        onKeyboard = {}, onSettings = {}, onBack = {},
                    ) {}
                } else {
                    if (accountPrompt) {
                        AlertDialog(
                            onDismissRequest = { accountPrompt = false },
                            title = { Text(stringResource(R.string.steam_account_required)) },
                            text = { Text(stringResource(R.string.steam_account_workshop_required)) },
                            confirmButton = { TextButton({ accountPrompt = false; openSteam(SteamDesktopActivity.EXTRA_ACCOUNT) }) {
                                Text(stringResource(R.string.steam_account_open))
                            } },
                            dismissButton = { TextButton({ accountPrompt = false }) { Text(stringResource(android.R.string.cancel)) } },
                        )
                    }
                    NavDisplay(
                        backStack = pages,
                        modifier = Modifier.fillMaxSize(),
                        onBack = ::closeSettings,
                        entryProvider = { page ->
                            NavEntry(page) {
                                when (page) {
                                    LauncherPage.Home -> {
                                        val artwork by rememberSteamCover()
                                        val accountState by SteamAccountSession.state.collectAsState()
                                        LauncherScreen(
                                            installed = installed,
                                            onPlay = ::launchGame,
                                            onWorkshop = {
                                                if (SteamAccountSession.state.value.canUseWorkshop) openSteam(SteamDesktopActivity.EXTRA_WORKSHOP)
                                                else accountPrompt = true
                                            },
                                            onAccount = { openSteam(SteamDesktopActivity.EXTRA_ACCOUNT) },
                                            accountState = accountState,
                                            onGitHub = ::openGitHub,
                                            onSettings = ::openSettings,
                                            artwork = artwork,
                                        )
                                    }

                                    LauncherPage.Settings -> {
                                        val accountState by SteamAccountSession.state.collectAsState()
                                        LauncherSettingsScreen(settings, ::closeSettings, accountState,
                                            onAccount = { openSteam(SteamDesktopActivity.EXTRA_ACCOUNT) })
                                    }
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        prelaunchLifecycle = true
        SteamPrelaunch.setLauncherStopped(false)
        // A new installation still starts through the explicit install action.
        if (SteamRuntimeProvisioner.isPrepared(SteamRuntimeProvisioner.location(this))) {
            SteamPrelaunch.start(this, SteamDesktopConfig.forLauncher(windowManager.currentWindowMetrics, settings))
        }
    }

    override fun onStop() {
        if (prelaunchLifecycle) SteamPrelaunch.setLauncherStopped(true)
        super.onStop()
    }

    override fun onDestroy() {
        if (prelaunchLifecycle && !isChangingConfigurations) SteamPrelaunch.closeFromLauncher()
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (!isFinishing) installed = installation.isReady(this)
    }

    override fun onRestart() {
        super.onRestart()
        launchRequested = false
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) SteamWindowInsets.hideStatusBar(window)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(SAVED_SETTINGS_PAGE, pages.last() == LauncherPage.Settings)
        super.onSaveInstanceState(outState)
    }

    private fun openSettings() {
        if (pages.last() == LauncherPage.Home) pages.add(LauncherPage.Settings)
    }

    private fun closeSettings() {
        if (pages.last() == LauncherPage.Settings) pages.removeAt(pages.lastIndex)
    }

    private fun openSteam(extra: String? = null) {
        val launch = Intent(this, SteamDesktopActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        if (extra != null) launch.putExtra(extra, true)
        startActivity(launch)
    }

    private fun openGitHub() {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/youfeng11/PABox"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            startActivity(link)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.launcher_github_open_error, Toast.LENGTH_SHORT).show()
        }
    }

    private fun launchGame() {
        if (launchRequested) return
        launchRequested = true
        openSteam(if (installed) null else SteamDesktopActivity.EXTRA_INSTALL_CONSENT)
    }

    private companion object {
        const val SAVED_SETTINGS_PAGE = "launcher_settings_page"
    }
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
            val header = Modifier.fillMaxWidth().aspectRatio(460f / 215f)
            if (artwork != null) {
                Image(
                    artwork, gameTitle, header.semantics { heading() },
                    contentScale = ContentScale.Fit,
                )
            } else {
                Box(header.background(colors.tertiaryContainer), contentAlignment = Alignment.Center) {
                    Text(gameTitle, Modifier.padding(20.dp).semantics { heading() },
                        color = colors.onTertiaryContainer, style = MaterialTheme.typography.displaySmall)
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
            if (!accountState.hasAcceptedAccount) {
                LauncherLinkCard(
                    title = stringResource(R.string.steam_account_title),
                    summary = stringResource(accountState.summaryResource),
                    onClick = onAccount,
                ) { Icon(painterResource(R.drawable.ic_steam), null, it) }
            }
            if (accountState.canUseWorkshop) {
                LauncherLinkCard(
                    title = stringResource(R.string.steam_workshop_web),
                    summary = stringResource(R.string.steam_workshop_summary),
                    onClick = onWorkshop,
                ) { iconModifier ->
                    Icon(painterResource(R.drawable.ic_steam), null, iconModifier)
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
