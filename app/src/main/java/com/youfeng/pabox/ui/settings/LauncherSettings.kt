package com.youfeng.pabox.ui.settings

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Slider
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.TextButton
import kotlin.math.roundToInt
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.youfeng.pabox.data.settings.MobileGLBackend
import com.youfeng.pabox.R
import com.youfeng.pabox.ui.common.EdgeToEdgePage
import com.youfeng.pabox.data.settings.FrameRateLimit
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.data.settings.ResolutionScale
import com.youfeng.pabox.steam.account.SteamAccountState
import com.youfeng.pabox.ui.common.OptionDialog
import com.youfeng.pabox.ui.common.summaryResource
import com.youfeng.pabox.ui.common.touchTarget

internal enum class DisplayPicker { Resolution, FrameRate, Backend }

@Composable
internal fun LauncherSettingsScreen(
    settings: GameSettings,
    onBack: () -> Unit,
    accountState: SteamAccountState = SteamAccountState.STOPPED,
    onAccount: () -> Unit,
    onReport: () -> Unit,
    onChange: (SettingChange) -> Unit,
) {
    val (resolutionPercent, frameRate, showFps, touchAdaptation) = settings
    var picker by rememberSaveable { mutableStateOf<DisplayPicker?>(null) }

    EdgeToEdgePage(stringResource(R.string.launcher_settings), onBack) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).widthIn(max = 516.dp).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SettingsGroup(stringResource(R.string.settings_group_account)) {
                DisplaySetting(
                    stringResource(R.string.steam_account_title),
                    stringResource(accountState.summaryResource),
                    onAccount,
                )
            }
            SettingsGroup(stringResource(R.string.settings_group_display)) {
                DisplaySetting(
                    stringResource(R.string.steam_resolution),
                    "$resolutionPercent%",
                ) { picker = DisplayPicker.Resolution }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                SwitchSetting(
                    stringResource(R.string.steam_fullscreen),
                    settings.fullscreen,
                    stringResource(R.string.steam_fullscreen_summary),
                ) {
                    onChange(SettingChange.Fullscreen(it))
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                DisplaySetting(
                    stringResource(R.string.steam_max_fps),
                    stringResource(R.string.steam_fps_value, frameRate.fps),
                ) { picker = DisplayPicker.FrameRate }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                SwitchSetting(stringResource(R.string.steam_show_fps), showFps) {
                    onChange(SettingChange.FpsVisible(it))
                }
            }
            SettingsGroup(stringResource(R.string.settings_group_renderer)) {
                SwitchSetting(
                    stringResource(R.string.prefer_mobilegl),
                    settings.preferMobileGL,
                    stringResource(R.string.prefer_mobilegl_summary),
                ) { onChange(SettingChange.PreferMobileGL(it)) }
                if (settings.preferMobileGL) {
                    HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                    DisplaySetting(
                        stringResource(R.string.mobilegl_backend),
                        stringResource(backendLabel(settings.mobileGLBackend)),
                    ) { picker = DisplayPicker.Backend }
                }
            }
            SettingsGroup(stringResource(R.string.settings_group_controls)) {
                SwitchSetting(
                    stringResource(R.string.launcher_touch_adaptation),
                    touchAdaptation,
                    stringResource(R.string.launcher_touch_adaptation_summary),
                ) {
                    onChange(SettingChange.TouchAdaptation(it))
                }
            }
            SettingsGroup(stringResource(R.string.report_group)) {
                SwitchSetting(
                    stringResource(R.string.debug_mode),
                    settings.debugMode,
                    stringResource(R.string.debug_mode_summary),
                ) {
                    onChange(SettingChange.DebugMode(it))
                }
                DisplaySetting(
                    stringResource(R.string.report_logs),
                    stringResource(R.string.report_summary),
                    onReport,
                )
            }
        }
    }

    DisplayPickerDialog(picker, settings, { picker = null }, onChange)
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            title,
            modifier = Modifier.padding(horizontal = 16.dp).semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column { content() }
        }
    }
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
        DisplayPicker.Resolution -> {
            var percent by rememberSaveable(resolutionPercent) { mutableStateOf(resolutionPercent) }
            AlertDialog(
                onDismissRequest = dismiss,
                title = { Text(stringResource(R.string.steam_resolution)) },
                text = {
                    Column {
                        Text("$percent%", style = MaterialTheme.typography.titleLarge)
                        val slider = rememberSliderState(
                            value = percent.toFloat(),
                            steps = ResolutionScale.MAX - ResolutionScale.MIN - 1,
                            trackRange = ResolutionScale.MIN.toFloat()..ResolutionScale.MAX.toFloat(),
                        )
                        slider.value = percent.toFloat()
                        Slider(
                            state = slider,
                            onValueChange = { percent = ResolutionScale.clamp(it.roundToInt()) },
                        )
                        Text(stringResource(R.string.steam_resolution_restart))
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        if (percent != resolutionPercent) onChange(SettingChange.Resolution(percent))
                        dismiss()
                    }) { Text(stringResource(android.R.string.ok)) }
                },
                dismissButton = {
                    TextButton(onClick = dismiss) { Text(stringResource(android.R.string.cancel)) }
                },
            )
        }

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

@Composable
private fun DisplaySetting(title: String, value: String, onClick: () -> Unit) {
    ListItem(
        supportingContent = { Text(value) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
        modifier = Modifier.touchTarget().clickable(role = Role.Button, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) { Text(title) }
}

@Composable
private fun SwitchSetting(
    title: String,
    checked: Boolean,
    summary: String? = null,
    onChange: (Boolean) -> Unit,
) {
    ListItem(
        supportingContent = if (summary == null) null else ({ Text(summary) }),
        trailingContent = { Switch(checked, onCheckedChange = null) },
        modifier = Modifier.touchTarget().toggleable(
            value = checked, role = Role.Switch, onValueChange = onChange,
        ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    ) { Text(title) }
}
