package com.youfeng.pabox.ui.desktop

import android.view.KeyEvent
import android.view.View
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import com.youfeng.pabox.R
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.data.settings.OverlayPosition
import com.youfeng.pabox.input.InputControlsView
import com.youfeng.pabox.ui.common.MinimumTouchTarget
import com.youfeng.pabox.ui.common.MovableOverlay
import com.youfeng.pabox.ui.common.OptionDialog
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.common.popPage
import com.youfeng.pabox.ui.common.pushPage
import com.youfeng.pabox.ui.common.touchTarget
import com.youfeng.pabox.ui.controls.ControlsEditorRoute
import com.youfeng.pabox.ui.controls.ControlsEditorViewModel
import com.youfeng.pabox.ui.controls.GamepadMapperRoute
import com.youfeng.pabox.ui.controls.GamepadViewModel
import com.youfeng.pabox.ui.settings.DisplayPicker
import com.youfeng.pabox.ui.settings.DisplayPickerDialog
import com.youfeng.pabox.ui.settings.SettingChange
import com.youfeng.pabox.ui.settings.SettingsViewModel

private fun OverlayPosition.toOffset() = Offset(x, y)

internal data class SteamStatusCard(
    val title: String,
    val detail: String? = null,
    val hint: String? = null,
    val progress: Float? = null,
    val waiting: Boolean = true,
    val actionLabel: String? = null,
    val action: StatusAction? = null,
    val secondaryActionLabel: String? = null,
    val secondaryAction: StatusAction? = null,
    val progressStage: SteamStartupStatus.Stage? = null,
)

/** The X11 surface and the key callback live only as long as this view. */
internal class SteamDesktopUi(private val controlsFactory: InputControlsView.Factory) {
    private var mapperKeyHandler: ((KeyEvent) -> Boolean)? = null
    fun handleToolKey(event: KeyEvent): Boolean = mapperKeyHandler?.invoke(event) == true

    @Composable
    fun Content(
        screen: View, keyboard: Runnable, settings: Runnable, back: Runnable,
        desktop: SteamDesktopViewModel,
        preferences: SettingsViewModel,
        mapper: GamepadViewModel, editor: ControlsEditorViewModel,
        onStatusAction: (StatusAction) -> Unit,
        onMenuAction: (ControlAction) -> Unit,
        onMapTool: (MapTool?) -> Unit,
        onToolBack: () -> Unit,
        onControlsSaved: () -> Unit,
    ) {
        val ui by desktop.state.collectAsStateWithLifecycle()
        val values by preferences.state.collectAsStateWithLifecycle()
        val editorSettings by rememberUpdatedState(values)
        val insets = if (values.fullscreen) {
            WindowInsets.ime
        } else {
            WindowInsets.ime.union(WindowInsets.displayCutout)
        }
        Box(Modifier.fillMaxSize().windowInsetsPadding(insets)) {
            // Keep the render surface attached while navigating through the tools.
            DesktopScreen(
                ui.status.takeIf { ui.isDesktop },
                ui.gameVisible && ui.isDesktop, ui.keyboardEnabled && ui.isDesktop, ui.backVisible && ui.isDesktop,
                keyboard::run, settings::run, back::run,
                settingsPosition = values.settingsPosition.toOffset(),
                onSettingsMoved = preferences::moveSettings,
                fps = ui.fps,
                onStatusAction = onStatusAction,
            ) {
                key(screen) {
                    AndroidView(factory = { screen }, modifier = Modifier.fillMaxSize())
                }
            }
            if (ui.isDesktop && ui.gameVisible && ui.menu == null && values.touchAdaptation) {
                ui.mapTool?.let { tool ->
                    MapToolHint(tool, ui.selectedStaff, ui.staffMultiselect, onMapTool, Modifier.align(Alignment.TopCenter)
                        .padding(top = 26.dp, start = 12.dp, end = 12.dp).widthIn(max = 370.dp))
                }
            }
            NavDisplay(
                backStack = ui.pages,
                onBack = onToolBack,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = { pushPage() },
                popTransitionSpec = { popPage() },
                predictivePopTransitionSpec = { popPage() },
                entryProvider = { route ->
                    NavEntry(route) {
                        when (route) {
                            SteamPage.Desktop -> Unit
                            SteamPage.Controls -> ControlsEditorRoute(
                                editor, editorSettings.editorPosition?.toOffset(), preferences::moveEditor,
                                editorSettings.editorScale, onToolBack, onControlsSaved, controlsFactory,
                            )
                            SteamPage.Gamepad -> GamepadMapperRoute(mapper, onToolBack) { mapperKeyHandler = it }
                        }
                    }
                },
            )
            if (ui.isDesktop) ui.menu?.let { menu ->
                DesktopOptions(menu, values, desktop::showMenu, preferences::applyChange, onMenuAction,
                    ui.mapAvailable, ui.canDrawRoutes, onMapTool)
            }
        }
    }
}

internal enum class ControlAction { TouchTools, ToggleControls, Edit, Gamepad, Keyboard, TogglePan, Resolution, ToggleFps, FrameRate, ToggleFullscreen }

@Composable
private fun DesktopOptions(
    menu: DesktopMenu, values: GameSettings, showMenu: (DesktopMenu?) -> Unit,
    change: (SettingChange) -> Unit, onAction: (ControlAction) -> Unit,
    mapAvailable: Boolean, canDrawRoutes: Boolean, onMapTool: (MapTool?) -> Unit,
) {
    val dismiss = { showMenu(null) }
    when (menu) {
        DesktopMenu.Controls -> {
            val actions = ControlAction.entries.filter {
                when (it) {
                    ControlAction.TogglePan -> !values.touchAdaptation
                    ControlAction.TouchTools -> values.touchAdaptation && mapAvailable
                    else -> true
                }
            }
            val labels = actions.map {
                when (it) {
                    ControlAction.TouchTools -> stringResource(R.string.map_tools)
                    ControlAction.ToggleControls -> stringResource(R.string.steam_toggle_controls)
                    ControlAction.Edit -> stringResource(R.string.steam_edit_controls)
                    ControlAction.Gamepad -> stringResource(R.string.gamepad_mapper_title)
                    ControlAction.Keyboard -> stringResource(R.string.steam_desktop_keyboard)
                    ControlAction.TogglePan -> stringResource(if (values.dragPan) R.string.steam_drag_to_build else R.string.steam_drag_to_pan)
                    ControlAction.Resolution -> stringResource(R.string.steam_resolution)
                    ControlAction.ToggleFps -> stringResource(if (values.showFps) R.string.steam_hide_fps else R.string.steam_show_fps)
                    ControlAction.ToggleFullscreen -> stringResource(
                        if (values.fullscreen) R.string.steam_exit_fullscreen else R.string.steam_enter_fullscreen
                    )
                    ControlAction.FrameRate -> stringResource(R.string.steam_max_fps_value, values.frameRate.fps)
                }
            }
            OptionDialog(
                stringResource(R.string.steam_game_controls), labels, dismiss,
                onSelect = { dismiss(); onAction(actions[it]) },
                sections = mapOf(
                    0 to stringResource(R.string.steam_settings_input),
                    actions.indexOf(ControlAction.Resolution) to stringResource(R.string.steam_settings_display),
                ),
            )
        }
        DesktopMenu.TouchTools -> MapToolPicker(canDrawRoutes, onMapTool, dismiss)
        DesktopMenu.Resolution -> DisplayPickerDialog(DisplayPicker.Resolution, values, dismiss, change)
        DesktopMenu.FrameRate -> DisplayPickerDialog(DisplayPicker.FrameRate, values, dismiss, change)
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
    onStatusAction: (StatusAction) -> Unit = {},
    overlayInsets: WindowInsets = WindowInsets.safeDrawing,
    screen: @Composable () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(colorResource(R.color.pabox_desktop_background))) {
        screen()
        // Only the controls avoid cutouts in fullscreen. Parent padding is already consumed.
        val safeControls = Modifier.windowInsetsPadding(overlayInsets)
        // Cover the previous native window immediately. Only fade the cover out after the first frame.
        AnimatedVisibility(
            visible = status != null,
            enter = EnterTransition.None,
            exit = fadeOut(tween(150)),
        ) {
            Box(Modifier.fillMaxSize().background(colorResource(R.color.pabox_desktop_background)).then(safeControls)) {
                if (status != null) StartupCard(status, onStatusAction, Modifier.align(Alignment.Center).padding(18.dp))
            }
        }
        if (gameVisible) {
            Box(Modifier.fillMaxSize().then(safeControls)) {
                MovableSettingsButton(settingsPosition, fps, onSettingsMoved, onSettings)
            }
        } else if (keyboardEnabled || backVisible) {
            Row(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().then(safeControls)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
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
private fun MovableSettingsButton(
    position: Offset,
    fps: Int?,
    onMoved: (Offset) -> Unit,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.steam_game_controls)
    MovableOverlay(
        position, MinimumTouchTarget, MinimumTouchTarget, 9.dp, onMoved, saveInterruptedDrag = true,
    ) { modifier, drag ->
        FilledTonalIconButton(
            onClick, modifier.then(drag).semantics { contentDescription = label },
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = colors.secondaryFixed.copy(alpha = 0.95f),
                contentColor = colors.onSecondaryFixed,
            ),
        ) {
            if (fps == null) {
                Icon(painterResource(R.drawable.ic_game_settings), null, Modifier.size(23.dp))
            } else {
                // Keep three digits inside the same circle at every system font scale.
                val density = LocalDensity.current
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        if (fps >= 0) fps.toString() else "--",
                        fontSize = with(density) { 16.dp.toSp() },
                        lineHeight = with(density) { 18.dp.toSp() },
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                    Text(
                        "FPS",
                        fontSize = with(density) { 9.dp.toSp() },
                        lineHeight = with(density) { 10.dp.toSp() },
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun StartupCard(status: SteamStatusCard, onStatusAction: (StatusAction) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier.widthIn(max = 384.dp).fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainer,
    ) {
        Column(
            Modifier.animateContentSize(tween(180)).verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (status.waiting || status.action != null) colors.primaryContainer else colors.errorContainer,
                    contentColor = if (status.waiting || status.action != null) colors.onPrimaryContainer else colors.onErrorContainer,
                ) {
                    Box(Modifier.size(42.dp), contentAlignment = Alignment.Center) {
                        if (status.waiting || status.action != null) Icon(painterResource(R.drawable.ic_steam), null, Modifier.size(24.dp))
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
                    // A new stage starts its own counter. Never animate from the last stage's percentage.
                    key(status.progressStage) {
                        val fraction = animateFloatAsState(progress, tween(200), label = "Installation progress")
                        LinearProgressIndicator(progress = { fraction.value }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
            status.detail?.let {
                Text(it, color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            status.hint?.let {
                Text(it, color = colors.primary, style = MaterialTheme.typography.bodyMedium)
            }
            val action = status.action
            if (action != null && status.actionLabel != null) {
                FilledTonalButton({ onStatusAction(action) }) { Text(status.actionLabel) }
            }
            val secondary = status.secondaryAction
            if (secondary != null && status.secondaryActionLabel != null) {
                FilledTonalButton({ onStatusAction(secondary) }) { Text(status.secondaryActionLabel) }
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
