package com.youfeng.pabox.ui.controls

import android.view.InputDevice
import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.youfeng.pabox.R
import com.youfeng.pabox.input.GamepadMapping
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.common.touchTarget

@Composable
internal fun GamepadMapperRoute(
    model: GamepadViewModel,
    onBack: () -> Unit,
    setKeyHandler: (((KeyEvent) -> Boolean)?) -> Unit,
) {
    val context = LocalContext.current
    val labels = stringArrayResource(R.array.gamepad_mapper_labels)
    val ui by model.state.collectAsStateWithLifecycle()
    val step = ui.step
    val handleKey by rememberUpdatedState<(KeyEvent) -> Boolean> { event ->
        if (!isGamepad(event) || event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) false
        else {
            val result = model.key(event.keyCode)
            when (result) {
                MappingResult.Duplicate -> Toast.makeText(context, R.string.gamepad_mapper_dup, Toast.LENGTH_SHORT).show()
                MappingResult.Complete -> Toast.makeText(context, R.string.gamepad_mapper_done, Toast.LENGTH_SHORT).show()
                else -> Unit
            }
            result != MappingResult.Ignored
        }
    }
    DisposableEffect(Unit) {
        setKeyHandler { handleKey(it) }
        onDispose { setKeyHandler(null) }
    }

    val prompt = when {
        ui.active -> stringResource(R.string.gamepad_mapper_step, labels[step.coerceIn(labels.indices)])
        ui.completed -> stringResource(R.string.gamepad_mapper_done)
        else -> stringResource(R.string.gamepad_mapper_instructions)
    }
    GamepadMapperScreen(
        prompt = prompt,
        mappingActive = ui.active,
        onBack = onBack,
        onStart = model::start,
        onReset = {
            model.reset()
            Toast.makeText(context, R.string.gamepad_mapper_reset_done, Toast.LENGTH_SHORT).show()
        },
        step = step,
    )
}

private fun isGamepad(event: KeyEvent): Boolean =
    event.isFromSource(InputDevice.SOURCE_GAMEPAD) ||
        event.isFromSource(InputDevice.SOURCE_JOYSTICK) || event.isFromSource(InputDevice.SOURCE_DPAD)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GamepadMapperScreen(
    prompt: String,
    mappingActive: Boolean,
    onBack: () -> Unit,
    onStart: () -> Unit,
    onReset: () -> Unit,
    step: Int = 0,
) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = colors.background) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
            TopAppBar(
                title = { Text(stringResource(R.string.gamepad_mapper_title), Modifier.semantics { heading() }) },
                navigationIcon = {
                    IconButton(onBack, Modifier.touchTarget()) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.steam_workshop_back))
                    }
                },
                windowInsets = WindowInsets(0, 0, 0, 0),
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.background),
            )
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val compact = maxWidth < 380.dp
                val scroll = rememberScrollState()
                Column(
                    Modifier.fillMaxSize().verticalScroll(scroll).heightIn(min = maxHeight)
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Surface(
                        Modifier.widthIn(max = 562.dp).fillMaxWidth(),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = colors.surfaceContainer,
                    ) {
                        Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(shape = MaterialTheme.shapes.medium, color = colors.primaryContainer,
                                    contentColor = colors.onPrimaryContainer) {
                                    Icon(Icons.Filled.Build, null, Modifier.size(48.dp).padding(12.dp))
                                }
                                Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                                    val instruction = prompt.substringBefore('\n')
                                    val action = prompt.substringAfter('\n', "")
                                    Text(instruction, style = if (action.isEmpty()) MaterialTheme.typography.bodyLarge
                                    else MaterialTheme.typography.labelLarge)
                                    if (action.isNotEmpty()) {
                                        Text(action, color = colors.primary, style = MaterialTheme.typography.headlineSmall)
                                    }
                                }
                            }

                            if (mappingActive) {
                                val total = GamepadMapping.WIZARD_ORDER.size
                                LinearProgressIndicator(
                                    progress = { step.toFloat() / total }, modifier = Modifier.fillMaxWidth(),
                                )
                                Text(stringResource(R.string.gamepad_mapper_progress, step + 1, total),
                                    color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                            }
                            if (compact && !mappingActive) {
                                Button(onStart, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
                                    Text(stringResource(R.string.gamepad_mapper_start))
                                }
                                OutlinedButton(onReset, Modifier.fillMaxWidth().touchTarget()) {
                                    Text(stringResource(R.string.gamepad_mapper_reset))
                                }
                            } else {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    OutlinedButton(onReset, Modifier.touchTarget()) {
                                        Text(stringResource(R.string.gamepad_mapper_reset))
                                    }
                                    if (!mappingActive) {
                                        Button(onStart, Modifier.heightIn(min = 56.dp)) {
                                            Text(stringResource(R.string.gamepad_mapper_start))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Preview(widthDp = 800, heightDp = 370)
@Composable
private fun MapperPreview() {
    PABoxTheme { GamepadMapperScreen(stringResource(R.string.gamepad_mapper_instructions), false, {}, {}, {}) }
}
