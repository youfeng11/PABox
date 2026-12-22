package com.youfeng.pabox.ui.settings

import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.youfeng.pabox.R
import com.youfeng.pabox.data.settings.CpuTopology
import com.youfeng.pabox.data.settings.FrameRateLimit
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.data.settings.GameUiScale
import com.youfeng.pabox.data.settings.MobileGLBackend
import com.youfeng.pabox.data.settings.ResolutionScale
import com.youfeng.pabox.domain.launch.SteamAccountState
import com.youfeng.pabox.ui.common.EdgeToEdgePage
import com.youfeng.pabox.ui.common.OptionDialog
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.common.summaryResource
import com.youfeng.pabox.ui.common.touchTarget
import kotlin.math.roundToInt

internal enum class DisplayPicker { Resolution, UiScale, FrameRate, Backend, SteamCpus, GameCpus }

@Composable
internal fun LauncherSettingsScreen(
    settings: GameSettings,
    onBack: () -> Unit,
    accountState: SteamAccountState = SteamAccountState.STOPPED,
    onAccount: () -> Unit,
    onReport: () -> Unit,
    onChange: (SettingChange) -> Unit,
) {
    var picker by rememberSaveable { mutableStateOf<DisplayPicker?>(null) }
    EdgeToEdgePage(stringResource(R.string.launcher_settings), onBack) {
        val fontScale = LocalDensity.current.fontScale
        val wide = maxWidth >= 720.dp * fontScale.coerceAtLeast(1f)
        val margin = if (wide) 24.dp else 16.dp
        val body = Modifier.widthIn(max = if (wide) 1120.dp else 600.dp)
            .fillMaxWidth().padding(start = margin, end = margin, top = 8.dp, bottom = 24.dp)
        val gaps = Arrangement.spacedBy(20.dp)
        if (wide) {
            Row(body, horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = gaps) {
                    GraphicsSettings(settings, { picker = it }, onChange)
                }
                Column(Modifier.weight(1f), verticalArrangement = gaps) {
                    AccountSettings(accountState, onAccount)
                    ControlsAndDiagnostics(settings, onReport, onChange)
                }
            }
        } else {
            Column(body, verticalArrangement = gaps) {
                AccountSettings(accountState, onAccount)
                GraphicsSettings(settings, { picker = it }, onChange)
                ControlsAndDiagnostics(settings, onReport, onChange)
            }
        }
    }
    DisplayPickerDialog(picker, settings, { picker = null }, onChange)
}

@Composable
private fun AccountSettings(state: SteamAccountState, onClick: () -> Unit) {
    SettingsGroup(R.string.settings_group_account) {
        val colors = MaterialTheme.colorScheme
        SegmentedListItem(
            verticalAlignment = Alignment.CenterVertically,
            shapes = ListItemDefaults.segmentedShapes(0, 1),
            colors = settingsRowColors(),
            onClick = onClick,
            modifier = Modifier.touchTarget(),
            leadingContent = {
                Surface(shape = CircleShape, color = colors.secondaryContainer) {
                    Icon(painterResource(R.drawable.ic_steam), null, Modifier.padding(10.dp).size(24.dp))
                }
            },
            supportingContent = { Text(stringResource(state.summaryResource)) },
            trailingContent = { Arrow() },
        ) { Text(stringResource(R.string.steam_account_title), style = MaterialTheme.typography.titleMedium) }
    }
}

@Composable
private fun GraphicsSettings(
    settings: GameSettings,
    select: (DisplayPicker) -> Unit,
    onChange: (SettingChange) -> Unit,
) {
    SettingsGroup(R.string.settings_group_display) {
        ValueRow(0, 5, R.drawable.ic_resolution, R.string.steam_resolution, "${settings.resolutionPercent}%") {
            select(DisplayPicker.Resolution)
        }
        ValueRow(
            1, 5, R.drawable.ic_ui_scale, R.string.game_ui_scale, "${settings.uiScalePercent}%",
        ) { select(DisplayPicker.UiScale) }
        ValueRow(
            2, 5, R.drawable.ic_speed, R.string.steam_max_fps,
            stringResource(R.string.steam_fps_value, settings.frameRate.fps),
        ) { select(DisplayPicker.FrameRate) }
        ToggleRow(
            ListItemDefaults.segmentedShapes(3, 5), R.drawable.ic_fps, R.string.steam_show_fps, settings.showFps,
        ) {
            onChange(SettingChange.FpsVisible(it))
        }
        ToggleRow(
            ListItemDefaults.segmentedShapes(4, 5), R.drawable.ic_fullscreen, R.string.steam_fullscreen, settings.fullscreen,
            R.string.steam_fullscreen_summary,
        ) { onChange(SettingChange.Fullscreen(it)) }
    }
    SettingsGroup(R.string.settings_group_cpu) {
        ValueRow(0, 2, R.drawable.ic_game_settings, R.string.cpu_game, cpuLabel(settings.gameCpus), stacked = true) {
            select(DisplayPicker.GameCpus)
        }
        ValueRow(1, 2, R.drawable.ic_steam, R.string.cpu_steam, cpuLabel(settings.steamCpus), stacked = true) {
            select(DisplayPicker.SteamCpus)
        }
    }
    SettingsGroup(R.string.settings_group_renderer) {
        val motion = MaterialTheme.motionScheme
        // Keep one shape set so Material can morph the corners without replacing the active ripple.
        val rendererShapes = ListItemDefaults.segmentedShapes(0, 1).copy(
            selectedShape = ListItemDefaults.segmentedShapes(0, 2).shape,
        )
        ToggleRow(
            rendererShapes, R.drawable.ic_layers, R.string.prefer_mobilegl,
            settings.preferMobileGL, R.string.prefer_mobilegl_summary,
        ) { onChange(SettingChange.PreferMobileGL(it)) }
        AnimatedVisibility(
            visible = settings.preferMobileGL,
            enter = expandVertically(motion.defaultSpatialSpec(), expandFrom = Alignment.Top) +
                fadeIn(motion.defaultEffectsSpec()),
            exit = shrinkVertically(motion.fastSpatialSpec(), shrinkTowards = Alignment.Top) +
                fadeOut(motion.fastEffectsSpec()),
        ) {
            ValueRow(
                1, 2, R.drawable.ic_backend, R.string.mobilegl_backend,
                stringResource(backendLabel(settings.mobileGLBackend)), stacked = true,
                enabled = settings.preferMobileGL,
            ) { select(DisplayPicker.Backend) }
        }
    }
}

@Composable
private fun ControlsAndDiagnostics(settings: GameSettings, onReport: () -> Unit, onChange: (SettingChange) -> Unit) {
    SettingsGroup(R.string.settings_group_controls) {
        ToggleRow(
            ListItemDefaults.segmentedShapes(0, 1), R.drawable.ic_touch, R.string.launcher_touch_adaptation,
            settings.touchAdaptation, R.string.launcher_touch_adaptation_summary,
        ) { onChange(SettingChange.TouchAdaptation(it)) }
    }
    SettingsGroup(R.string.report_group) {
        ToggleRow(
            ListItemDefaults.segmentedShapes(0, 2), R.drawable.ic_debug, R.string.debug_mode, settings.debugMode, R.string.debug_mode_summary,
        ) { onChange(SettingChange.DebugMode(it)) }
        ValueRow(
            1, 2, R.drawable.ic_logs, R.string.report_logs, stringResource(R.string.report_summary),
            stacked = true, onClick = onReport,
        )
    }
}

@Composable
private fun SettingsGroup(@StringRes title: Int, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            stringResource(title),
            modifier = Modifier.padding(start = 16.dp, bottom = 6.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        content()
    }
}

@Composable
private fun settingsRowColors() = with(MaterialTheme.colorScheme) {
    ListItemDefaults.segmentedColors(
        containerColor = surfaceContainer,
        selectedContainerColor = surfaceContainer,
        selectedContentColor = onSurface,
        selectedSupportingContentColor = onSurfaceVariant,
    )
}

@Composable
private fun SettingIcon(@DrawableRes id: Int, active: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Icon(painterResource(id), null, Modifier.size(24.dp), tint = if (active) colors.primary else colors.onSurfaceVariant)
}

@Composable
private fun Arrow() {
    Icon(painterResource(R.drawable.ic_chevron_right), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun ValueRow(
    index: Int, count: Int, @DrawableRes icon: Int, @StringRes title: Int, value: String,
    stacked: Boolean = false, enabled: Boolean = true, onClick: () -> Unit,
) {
    val below = stacked || LocalDensity.current.fontScale > 1.25f
    SegmentedListItem(
        verticalAlignment = Alignment.CenterVertically,
        shapes = ListItemDefaults.segmentedShapes(index, count),
        colors = settingsRowColors(),
        modifier = Modifier.touchTarget(),
        onClick = onClick,
        enabled = enabled,
        leadingContent = { SettingIcon(icon) },
        supportingContent = if (below) ({ Text(value) }) else null,
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!below) Text(value, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall)
                Arrow()
            }
        },
    ) { Text(stringResource(title)) }
}

@Composable
private fun ToggleRow(
    shapes: ListItemShapes, @DrawableRes icon: Int, @StringRes title: Int,
    checked: Boolean, @StringRes summary: Int? = null, onChange: (Boolean) -> Unit,
) {
    SegmentedListItem(
        verticalAlignment = Alignment.CenterVertically,
        shapes = shapes,
        colors = settingsRowColors(),
        modifier = Modifier.touchTarget().semantics { role = Role.Switch },
        checked = checked,
        onCheckedChange = onChange,
        leadingContent = { SettingIcon(icon, active = checked) },
        supportingContent = if (summary != null) ({ Text(stringResource(summary)) }) else null,
        trailingContent = { Switch(checked, onCheckedChange = null) },
    ) { Text(stringResource(title)) }
}

private fun backendLabel(value: MobileGLBackend) = when (value) {
    MobileGLBackend.GLES -> R.string.mobilegl_gles
    MobileGLBackend.VULKAN -> R.string.mobilegl_vulkan
}

@Composable
internal fun DisplayPickerDialog(
    picker: DisplayPicker?, settings: GameSettings, dismiss: () -> Unit, onChange: (SettingChange) -> Unit,
) {
    val context = LocalContext.current
    val (resolutionPercent, frameRate) = settings
    when (picker) {
        DisplayPicker.GameCpus -> CpuDialog(
            R.string.cpu_game, R.string.cpu_game_hint, settings.gameCpus, dismiss,
        ) { onChange(SettingChange.GameCpus(it)) }

        DisplayPicker.SteamCpus -> CpuDialog(
            R.string.cpu_steam, R.string.cpu_steam_hint, settings.steamCpus, dismiss,
        ) { onChange(SettingChange.SteamCpus(it)) }

        DisplayPicker.Resolution -> PercentageDialog(
            R.string.steam_resolution, R.string.steam_resolution_restart,
            resolutionPercent, ResolutionScale.MIN..ResolutionScale.MAX, dismiss,
        ) { onChange(SettingChange.Resolution(it)) }

        DisplayPicker.UiScale -> PercentageDialog(
            R.string.game_ui_scale, R.string.game_ui_scale_restart,
            settings.uiScalePercent, GameUiScale.MIN..GameUiScale.MAX step GameUiScale.STEP, dismiss,
        ) { onChange(SettingChange.UiScale(it)) }

        DisplayPicker.Backend -> OptionDialog(
            title = stringResource(R.string.mobilegl_backend),
            options = MobileGLBackend.entries.map { stringResource(backendLabel(it)) },
            selected = settings.mobileGLBackend.ordinal,
            onDismiss = dismiss,
            onSelect = { index ->
                val backend = MobileGLBackend.entries[index]
                if (backend != settings.mobileGLBackend) {
                    onChange(SettingChange.Backend(backend))
                    Toast.makeText(context, R.string.mobilegl_restart, Toast.LENGTH_SHORT).show()
                }
                dismiss()
            },
        )

        DisplayPicker.FrameRate -> OptionDialog(
            title = stringResource(R.string.steam_max_fps),
            options = FrameRateLimit.entries.map { stringResource(R.string.steam_fps_value, it.fps) },
            onDismiss = dismiss,
            selected = frameRate.ordinal,
            onSelect = { index ->
                onChange(SettingChange.FrameRate(FrameRateLimit.entries[index]))
                dismiss()
            },
        )

        null -> Unit
    }
}

@Preview(name = "Portrait", widthDp = 392, heightDp = 900, locale = "zh")
@Preview(name = "Landscape", widthDp = 880, heightDp = 400, locale = "zh", uiMode = 0x20)
@Preview(name = "Large text", widthDp = 320, heightDp = 700, fontScale = 1.5f)
@Composable
private fun SettingsPreview() {
    PABoxTheme {
        LauncherSettingsScreen(GameSettings(preferMobileGL = true), {}, SteamAccountState.READY, {}, {}, {})
    }
}

@Composable
private fun cpuLabel(mask: Long): String {
    val cpu = CpuTopology.device
    return if (cpu.custom(mask) == 0L) stringResource(R.string.cpu_auto)
    else stringResource(R.string.cpu_custom, cpu.label(mask))
}

@Composable
private fun CpuDialog(
    @StringRes title: Int, @StringRes hint: Int, initial: Long, dismiss: () -> Unit, save: (Long) -> Unit,
) {
    val cpu = CpuTopology.device
    var mask by rememberSaveable(title, initial) { mutableLongStateOf(cpu.custom(initial)) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(hint))
                FilterChip(
                    selected = mask == 0L,
                    onClick = { mask = 0L },
                    label = { Text(stringResource(R.string.cpu_auto)) },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (core in cpu.cores) {
                        val bit = 1L shl core
                        FilterChip(
                            selected = (mask and bit) != 0L,
                            onClick = { mask = mask xor bit },
                            label = { Text(stringResource(R.string.cpu_number, core)) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { save(mask); dismiss() }) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
private fun PercentageDialog(
    @StringRes title: Int,
    @StringRes hint: Int,
    initial: Int,
    range: IntProgression,
    dismiss: () -> Unit,
    save: (Int) -> Unit,
) {
    var percent by rememberSaveable(title, initial) { mutableIntStateOf(initial) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(title)) },
        text = {
            Column {
                Text("$percent%", style = MaterialTheme.typography.titleLarge)
                val slider = rememberSliderState(
                    value = percent.toFloat(),
                    steps = (range.last - range.first) / range.step - 1,
                    trackRange = range.first.toFloat()..range.last.toFloat(),
                )
                slider.value = percent.toFloat()
                Slider(state = slider, onValueChange = { percent = it.roundToInt() })
                Text(stringResource(hint))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (percent != initial) save(percent)
                dismiss()
            }) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}
