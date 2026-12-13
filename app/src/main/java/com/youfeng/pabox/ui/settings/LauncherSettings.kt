package com.youfeng.pabox.ui.settings

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.youfeng.pabox.R
import com.youfeng.pabox.data.settings.FrameRateLimit
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.data.settings.RenderQuality
import com.youfeng.pabox.steam.account.SteamAccountState
import com.youfeng.pabox.ui.common.OptionDialog
import com.youfeng.pabox.ui.common.summaryResource
import com.youfeng.pabox.ui.common.touchTarget

internal enum class DisplayPicker { Quality, FrameRate }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LauncherSettingsScreen(
    settings: GameSettings,
    onBack: () -> Unit,
    accountState: SteamAccountState = SteamAccountState.STOPPED,
    onAccount: () -> Unit,
    onChange: (SettingChange) -> Unit,
) {
    val (quality, frameRate, showFps, touchAdaptation) = settings
    var picker by rememberSaveable { mutableStateOf<DisplayPicker?>(null) }
    val colors = MaterialTheme.colorScheme

    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            TopAppBar(
                title = { Text(stringResource(R.string.launcher_settings)) },
                navigationIcon = {
                    IconButton(onBack, Modifier.touchTarget()) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            stringResource(R.string.steam_workshop_back),
                        )
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
            )
            Box(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                Surface(
                    Modifier.widthIn(max = 516.dp).fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = colors.surfaceContainer,
                ) {
                    Column {
                        DisplaySetting(
                            stringResource(R.string.steam_account_title),
                            stringResource(accountState.summaryResource),
                            onAccount,
                        )
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        DisplaySetting(
                            stringResource(R.string.steam_render_quality),
                            stringResource(quality.label),
                        ) { picker = DisplayPicker.Quality }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        DisplaySetting(
                            stringResource(R.string.steam_max_fps),
                            stringResource(R.string.steam_fps_value, frameRate.fps),
                        ) { picker = DisplayPicker.FrameRate }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        SwitchSetting(stringResource(R.string.steam_show_fps), showFps) {
                            onChange(SettingChange.FpsVisible(it))
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        SwitchSetting(stringResource(R.string.steam_fullscreen), settings.fullscreen) {
                            onChange(SettingChange.Fullscreen(it))
                        }
                        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                        SwitchSetting(
                            stringResource(R.string.launcher_touch_adaptation),
                            touchAdaptation,
                            stringResource(R.string.launcher_touch_adaptation_summary),
                        ) {
                            onChange(SettingChange.TouchAdaptation(it))
                        }
                    }
                }
            }
        }
    }

    DisplayPickerDialog(picker, settings, { picker = null }, onChange)
}

@Composable
internal fun DisplayPickerDialog(
    picker: DisplayPicker?, settings: GameSettings, dismiss: () -> Unit, onChange: (SettingChange) -> Unit,
) {
    val context = LocalContext.current
    val (quality, frameRate) = settings
    when (picker) {
        DisplayPicker.Quality -> OptionDialog(
            title = stringResource(R.string.steam_render_quality),
            options = RenderQuality.entries.map { stringResource(it.label) },
            onDismiss = dismiss,
            selected = quality.ordinal,
            onSelect = { index ->
                val chosen = RenderQuality.entries[index]
                if (quality != chosen) {
                    onChange(SettingChange.Quality(chosen))
                    Toast.makeText(context, R.string.steam_render_restart, Toast.LENGTH_SHORT).show()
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
        headlineContent = { Text(title) },
        supportingContent = { Text(value) },
        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
        modifier = Modifier.touchTarget().clickable(role = Role.Button, onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@Composable
private fun SwitchSetting(
    title: String,
    checked: Boolean,
    summary: String? = null,
    onChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = if (summary == null) null else ({ Text(summary) }),
        trailingContent = { Switch(checked, onCheckedChange = null) },
        modifier = Modifier.touchTarget().toggleable(
            value = checked, role = Role.Switch, onValueChange = onChange,
        ),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
