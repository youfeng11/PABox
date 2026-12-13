package com.youfeng.pabox

import android.content.Context
import android.view.KeyEvent
import android.view.View
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.ui.NavDisplay
import java.util.function.IntConsumer

data class SteamStatusCard(
    val title: String,
    val detail: String? = null,
    val hint: String? = null,
    val progress: Float? = null,
    val waiting: Boolean = true,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    val secondaryActionLabel: String? = null,
    val onSecondaryAction: (() -> Unit)? = null,
)

internal enum class SteamPage : NavKey { Desktop, Controls, Gamepad }

/** Keeps Compose chrome separate from the native Steam and game frame surfaces. */
internal class SteamDesktopUi {
    private data class Options(
        val title: String,
        val labels: List<String>,
        val selected: Int?,
        val sections: Map<Int, String>,
        val action: IntConsumer,
    )

    private var startupStatus by mutableStateOf<SteamStatusCard?>(null)
    private var gameVisible by mutableStateOf(false)
    private var keyboardEnabled by mutableStateOf(false)
    private var backVisible by mutableStateOf(false)
    private var displayedFps by mutableStateOf<Int?>(null)
    private var options by mutableStateOf<Options?>(null)
    private val backStack = mutableStateListOf(SteamPage.Desktop)
    private var mapperKeyHandler: ((KeyEvent) -> Boolean)? = null

    val page: SteamPage get() = backStack.last()
    val isDesktop: Boolean get() = page == SteamPage.Desktop

    fun showPage(destination: SteamPage) {
        if (page == destination) return
        if (!isDesktop) backStack.removeAt(backStack.lastIndex)
        options = null
        if (destination != SteamPage.Desktop) backStack.add(destination)
    }

    fun handleToolKey(event: KeyEvent): Boolean =
        page == SteamPage.Gamepad && mapperKeyHandler?.invoke(event) == true

    fun setStatus(value: SteamStatusCard?) { startupStatus = value }
    fun setFps(value: Int?) { displayedFps = value }

    fun setControls(gameVisible: Boolean, keyboardEnabled: Boolean, backVisible: Boolean) {
        this.gameVisible = gameVisible
        this.keyboardEnabled = keyboardEnabled
        this.backVisible = backVisible
    }

    fun showOptions(
        title: String, labels: Array<String>, selected: Int,
        sections: Map<Int, String> = emptyMap(), action: IntConsumer,
    ) {
        options = Options(title, labels.toList(), selected.takeIf { it >= 0 }, sections, action)
    }

    fun create(
        context: Context, screen: View, keyboard: Runnable, settings: Runnable, back: Runnable,
        preferences: InstanceSettings,
        onToolBack: () -> Unit,
        onControlsSaved: () -> Unit,
    ): ComposeView =
        ComposeView(context).apply {
            setContent {
                PABoxTheme {
                    var settingsPosition by remember { mutableStateOf(preferences.getSettingsButtonPosition()) }
                    var fpsPosition by remember { mutableStateOf(preferences.getFpsPosition()) }
                    Box(Modifier.fillMaxSize()) {
                        // Keep the render surface attached while navigating through the tools.
                        DesktopScreen(
                            startupStatus.takeIf { isDesktop },
                            gameVisible && isDesktop, keyboardEnabled && isDesktop, backVisible && isDesktop,
                            keyboard::run, settings::run, back::run,
                            settingsPosition = settingsPosition,
                            onSettingsMoved = {
                                settingsPosition = it
                                preferences.setSettingsButtonPosition(it)
                            },
                            fps = displayedFps,
                            fpsPosition = fpsPosition,
                            onFpsMoved = {
                                fpsPosition = it
                                preferences.setFpsPosition(it)
                            },
                        ) {
                            AndroidView(factory = { screen }, modifier = Modifier.fillMaxSize())
                        }
                        NavDisplay(
                            backStack = backStack,
                            onBack = onToolBack,
                            modifier = Modifier.fillMaxSize(),
                            transitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
                            popTransitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
                            predictivePopTransitionSpec = { EnterTransition.None togetherWith ExitTransition.None },
                            entryProvider = { route ->
                                NavEntry(route) {
                                    when (route) {
                                        SteamPage.Desktop -> Unit
                                        SteamPage.Controls -> ControlsEditorRoute(onToolBack, onControlsSaved)
                                        SteamPage.Gamepad -> GamepadMapperRoute(onToolBack) { mapperKeyHandler = it }
                                    }
                                }
                            },
                        )
                        if (isDesktop) options?.let { shown ->
                            key(shown.title) {
                                OptionDialog(
                                    shown.title, shown.labels, { options = null },
                                    onSelect = { index ->
                                        options = null
                                        shown.action.accept(index)
                                    },
                                    selected = shown.selected,
                                    sections = shown.sections,
                                )
                            }
                        }
                    }
                }
            }
        }
}

@Composable
internal fun DesktopScreen(
    status: SteamStatusCard?,
    gameVisible: Boolean,
    keyboardEnabled: Boolean,
    backVisible: Boolean,
    onKeyboard: () -> Unit,
    onSettings: () -> Unit,
    onBack: () -> Unit,
    settingsPosition: Offset = Offset(1f, 1f),
    onSettingsMoved: (Offset) -> Unit = {},
    fps: Int? = null,
    fpsPosition: Offset? = null,
    onFpsMoved: (Offset) -> Unit = {},
    screen: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxSize().background(colorResource(R.color.pabox_desktop_background))) {
        screen()
        if (status != null) {
            StartupCard(status, Modifier.align(Alignment.Center).padding(18.dp))
        }
        if (gameVisible) {
            fps?.let { MovableFps(it, fpsPosition, onFpsMoved) }
            MovableSettingsButton(settingsPosition, onSettingsMoved, onSettings)
        } else if (keyboardEnabled || backVisible) {
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = if (backVisible && keyboardEnabled) Arrangement.SpaceBetween
                else if (backVisible) Arrangement.Start else Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (backVisible) {
                    FilledTonalButton(onBack, Modifier.touchTarget()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, null, Modifier.padding(end = 6.dp).size(21.dp))
                        Text(stringResource(R.string.steam_workshop_back))
                    }
                }
                if (keyboardEnabled) {
                    FilledTonalButton(onKeyboard, Modifier.touchTarget()) { Text(stringResource(R.string.steam_desktop_keyboard)) }
                }
            }
        }
    }
}

@Composable
private fun MovableSettingsButton(position: Offset, onMoved: (Offset) -> Unit, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    MovableOverlay(position, MinimumTouchTarget, MinimumTouchTarget, 9.dp, onMoved) { modifier, drag ->
        FilledTonalIconButton(
            onClick, modifier.then(drag),
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = colors.inverseSurface.copy(alpha = 0.92f),
                contentColor = colors.inverseOnSurface,
            ),
        ) {
            Icon(painterResource(R.drawable.ic_game_settings), stringResource(R.string.steam_game_controls),
                Modifier.size(23.dp))
        }
    }
}

@Composable
private fun MovableFps(fps: Int, position: Offset?, onMoved: (Offset) -> Unit) {
    val density = LocalDensity.current
    val width = maxOf(72.dp, with(density) { 72.sp.toDp() })
    MovableOverlay(position, width, MinimumTouchTarget, 8.dp, onMoved, defaultCenterX = 0.73f) { modifier, drag ->
        Box(modifier.then(drag), contentAlignment = Alignment.TopCenter) {
            Text(
                if (fps >= 0) "FPS: $fps" else "FPS: --",
                color = Color(0xfff49022),
                style = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    shadow = Shadow(Color.Black, blurRadius = with(density) { 2.dp.toPx() }),
                ),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun StartupCard(status: SteamStatusCard, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.widthIn(max = 384.dp).fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainer,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (status.waiting || status.onAction != null) colors.primaryContainer else colors.errorContainer,
                    contentColor = if (status.waiting || status.onAction != null) colors.onPrimaryContainer else colors.onErrorContainer,
                ) {
                    Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                        if (status.waiting || status.onAction != null) Icon(painterResource(R.drawable.ic_steam), null, Modifier.size(24.dp))
                        else Icon(Icons.Filled.Warning, null, Modifier.size(23.dp))
                    }
                }
                Text(
                    status.title, Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            if (status.waiting) {
                val progress = status.progress
                if (progress == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
            }
            status.detail?.let {
                Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            status.hint?.let {
                Text(it, color = colors.primary, style = MaterialTheme.typography.bodyMedium)
            }
            val action = status.onAction
            if (action != null && status.actionLabel != null) {
                FilledTonalButton(action) { Text(status.actionLabel) }
            }
            val secondary = status.onSecondaryAction
            if (secondary != null && status.secondaryActionLabel != null) {
                FilledTonalButton(secondary) { Text(status.secondaryActionLabel) }
            }
        }
    }
}

@Preview(widthDp = 760, heightDp = 360, uiMode = 0x20)
@Composable
private fun DesktopPreview() {
    PABoxTheme {
        DesktopScreen(SteamStatusCard(stringResource(R.string.steam_desktop_starting)), false, false, true,
            {}, {}, {}) {}
    }
}
