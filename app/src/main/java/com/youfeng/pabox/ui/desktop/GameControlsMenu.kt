package com.youfeng.pabox.ui.desktop

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.youfeng.pabox.R
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.ui.common.PABoxTheme
import kotlin.math.roundToInt

internal enum class ControlAction {
    TouchTools, ToggleControls, Edit, Gamepad, Keyboard, TogglePan, Resolution, ToggleFps, FrameRate, ToggleFullscreen
}

@Composable
internal fun GameControlsMenu(
    settings: GameSettings,
    mapAvailable: Boolean,
    controlsVisible: Boolean,
    fps: Int?,
    dismiss: () -> Unit,
    onAction: (ControlAction) -> Unit,
) {
    val anchor = settings.settingsPosition
    val placement = Alignment { size, space, _ ->
        // MovableOverlay stores physical fractions of the available travel, including in RTL.
        IntOffset(((space.width - size.width) * anchor.x).roundToInt(),
            ((space.height - size.height) * anchor.y).roundToInt())
    }
    val close by rememberUpdatedState(dismiss)
    Dialog(dismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { close() } })
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().padding(8.dp)) {
                val wide = maxWidth >= 516.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.3f)
                val open = remember { Animatable(0f) }
                LaunchedEffect(Unit) { open.animateTo(1f, spring(dampingRatio = 1f, stiffness = 520f)) }
                Surface(
                    modifier = Modifier.align(placement).widthIn(max = if (wide) 564.dp else 360.dp)
                        .fillMaxWidth().graphicsLayer {
                            transformOrigin = TransformOrigin(anchor.x, anchor.y)
                            scaleX = 0.86f + 0.14f * open.value
                            scaleY = scaleX
                            alpha = open.value
                        },
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    GameControlsPanel(settings, mapAvailable, controlsVisible, fps, wide, dismiss, onAction)
                }
            }
        }
    }
}

@Composable
internal fun GameControlsPanel(
    settings: GameSettings,
    mapAvailable: Boolean,
    controlsVisible: Boolean,
    fps: Int?,
    wide: Boolean,
    dismiss: () -> Unit,
    onAction: (ControlAction) -> Unit,
) {
    fun open(action: ControlAction) {
        dismiss()
        onAction(action)
    }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = 16.dp).padding(top = 4.dp, bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_game_settings), null, Modifier.size(24.dp), tint = colors.primary)
            Text(
                stringResource(R.string.steam_game_controls),
                Modifier.weight(1f).padding(horizontal = 10.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            if (settings.showFps && fps != null && fps >= 0) {
                Surface(shape = CircleShape, color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
                    Text(stringResource(R.string.steam_fps_value, fps), Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelLarge)
                }
            }
            IconButton(dismiss) { Icon(Icons.Filled.Close, stringResource(R.string.game_menu_close)) }
        }
        val controls = @Composable {
            MenuSection(R.string.steam_settings_input) {
                val tools = settings.touchAdaptation && mapAvailable
                val pan = !settings.touchAdaptation
                if (tools) {
                    MenuRow(R.drawable.ic_touch, R.string.map_tools) { open(ControlAction.TouchTools) }
                } else if (pan) {
                    MenuRow(R.drawable.ic_pan_map, R.string.game_menu_pan, checked = settings.dragPan) {
                        onAction(ControlAction.TogglePan)
                    }
                }
                val minHeight = if (tools || pan) 75.dp else 102.dp
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Shortcut(R.string.steam_desktop_keyboard, Modifier.weight(1f).heightIn(min = minHeight),
                        icon = { Icon(painterResource(R.drawable.ic_keyboard), null) }) { open(ControlAction.Keyboard) }
                    Shortcut(R.string.game_menu_keys, Modifier.weight(1f).heightIn(min = minHeight),
                        checked = controlsVisible, icon = { Icon(painterResource(R.drawable.ic_screen_keys), null) }) {
                        onAction(ControlAction.ToggleControls)
                    }
                }
                Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Shortcut(R.string.game_menu_edit, Modifier.weight(1f).heightIn(min = minHeight),
                        icon = { Icon(Icons.Filled.Edit, null) }) { open(ControlAction.Edit) }
                    Shortcut(R.string.gamepad_mapper_title, Modifier.weight(1f).heightIn(min = minHeight),
                        icon = { Icon(painterResource(R.drawable.ic_gamepad), null) }) { open(ControlAction.Gamepad) }
                }
            }
        }
        val display = @Composable {
            MenuSection(R.string.steam_settings_display) {
                MenuRow(R.drawable.ic_resolution, R.string.steam_resolution, value = "${settings.resolutionPercent}%") {
                    open(ControlAction.Resolution)
                }
                MenuRow(R.drawable.ic_speed, R.string.steam_max_fps, value = settings.frameRate.fps.toString()) {
                    open(ControlAction.FrameRate)
                }
                MenuRow(R.drawable.ic_fps, R.string.steam_show_fps, checked = settings.showFps) {
                    onAction(ControlAction.ToggleFps)
                }
                MenuRow(R.drawable.ic_fullscreen, R.string.steam_fullscreen, checked = settings.fullscreen) {
                    onAction(ControlAction.ToggleFullscreen)
                }
            }
        }
        val scroll = Modifier.verticalScroll(rememberScrollState())
        if (wide) {
            Row(scroll, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Box(Modifier.weight(1f)) { controls() }
                Box(Modifier.weight(1f)) { display() }
            }
        } else {
            Column(scroll, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                controls()
                display()
            }
        }
    }
}

@Composable
private fun MenuSection(@StringRes title: Int, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(title), Modifier.padding(start = 6.dp), color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelLarge)
        content()
    }
}

private fun Modifier.menuAction(checked: Boolean?, onClick: () -> Unit) =
    if (checked == null) clickable(role = Role.Button, onClick = onClick)
    else toggleable(checked, role = Role.Switch) { onClick() }

@Composable
private fun Shortcut(
    @StringRes label: Int,
    modifier: Modifier,
    checked: Boolean? = null,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val active = checked == true
    val background by animateColorAsState(if (active) colors.primaryContainer else colors.surfaceContainerLowest)
    Surface(
        modifier.fillMaxHeight(), shape = MaterialTheme.shapes.large, color = background,
        contentColor = if (active) colors.onPrimaryContainer else colors.onSurface,
    ) {
        Box(Modifier.menuAction(checked, onClick), contentAlignment = Alignment.Center) {
            Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)) {
                icon()
                Text(stringResource(label), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
            }
            if (active) Icon(Icons.Filled.Check, null, Modifier.align(Alignment.TopEnd).padding(6.dp).size(16.dp))
        }
    }
}

@Composable
private fun MenuRow(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    value: String? = null,
    checked: Boolean? = null,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerLowest) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).menuAction(checked, onClick).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(painterResource(icon), null, Modifier.size(22.dp), tint = colors.primary)
            Text(stringResource(label), Modifier.weight(1f).padding(vertical = 6.dp),
                style = MaterialTheme.typography.bodyMedium)
            if (checked != null) {
                Switch(checked, onCheckedChange = null)
            } else {
                if (value != null) Text(value, color = colors.primary, style = MaterialTheme.typography.labelLarge)
                Icon(painterResource(R.drawable.ic_chevron_right), null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Preview(widthDp = 564, heightDp = 312, locale = "zh")
@Preview(widthDp = 564, heightDp = 312, uiMode = 0x20)
@Preview(widthDp = 320, heightDp = 560, uiMode = 0x20, locale = "zh")
@Composable
private fun GameControlsPreview() {
    PABoxTheme {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.extraLarge) {
            BoxWithConstraints {
                GameControlsPanel(
                    settings = GameSettings(showFps = true), mapAvailable = true, controlsVisible = true,
                    fps = 58, wide = maxWidth >= 516.dp, dismiss = {}, onAction = {},
                )
            }
        }
    }
}
