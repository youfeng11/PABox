package com.youfeng.pabox

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.youfeng.pabox.input.Binding
import com.youfeng.pabox.input.ButtonElement
import com.youfeng.pabox.input.ControlElement
import com.youfeng.pabox.input.ControlElementDescription
import com.youfeng.pabox.input.InputControlsView
import com.youfeng.pabox.input.MouseStickElement
import com.youfeng.pabox.input.WasdStickElement
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

class ControlsEditorActivity : AppCompatActivity() {
    private var controls: InputControlsView? = null
    private var selected by mutableStateOf<ControlElement?>(null)
    private var referenceImage by mutableStateOf<Bitmap?>(null)
    private val backgroundFile get() = File(filesDir, "editor_bg.png")
    private val pickBackground = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val image = try {
                contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            } catch (_: IOException) {
                null
            }
            if (image != null) {
                try {
                    backgroundFile.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    referenceImage = image
                } catch (_: IOException) {
                    // The prior editor background may still be in use.
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val instanceName = intent.getStringExtra(EXTRA_INSTANCE_NAME)
        val editorSettings = InstanceSettings(instanceName ?: SteamGameInstallation.DIRECTORY)
        val bounds = windowManager.currentWindowMetrics.bounds
        val width = maxOf(bounds.width(), bounds.height())
        val height = minOf(bounds.width(), bounds.height())
        val renderScale = if (instanceName != null) {
            editorSettings.getEffectiveRenderScale(width, height)
        } else {
            LauncherPreferences.getSingleton()?.getEffectiveRenderScale(width, height) ?: 0.72f
        }
        referenceImage = BitmapFactory.decodeFile(backgroundFile.path)
        val host = ComposeView(this).apply {
            setContent {
                PABoxTheme {
                    var menuPosition by remember { mutableStateOf(editorSettings.getEditorMenuPosition()) }
                    ControlsEditorScreen(
                        menuPosition = menuPosition,
                        onMenuMoved = {
                            menuPosition = it
                            editorSettings.setEditorMenuPosition(it)
                        },
                        background = referenceImage,
                        selected = selected,
                        controlsLayer = {
                            AndroidView(
                                modifier = Modifier.fillMaxSize(),
                                factory = { context ->
                                    InputControlsView(context, renderScale, instanceName).also {
                                        controls = it
                                        it.setEditMode(true) { element -> selected = element }
                                    }
                                },
                            )
                        },
                        onAdd = ::addControl,
                        onDismissPanel = { selected = null },
                        onReset = {
                            controls?.loadDefault()
                            selected = null
                        },
                        onBackground = { pickBackground.launch("image/*") },
                        onClear = {
                            backgroundFile.delete()
                            referenceImage = null
                        },
                        onDone = {
                            controls?.saveToPrefs()
                            finish()
                        },
                        onDelete = {
                            controls?.removeSelected()
                            selected = null
                        },
                        onInvalidate = { controls?.invalidate() },
                        onApplyAlpha = {
                            controls?.applyAlphaToAll(it)
                            Toast.makeText(this@ControlsEditorActivity,
                                R.string.editor_opacity_applied, Toast.LENGTH_SHORT).show()
                        },
                    )
                }
            }
        }
        setContentView(host)
        SteamWindowInsets.prepareFullscreen(window, host)
    }

    private fun addControl(index: Int) {
        val description = when (index) {
            1 -> ControlElementDescription.mouseStick(0.5f, 0.5f)
            2 -> ControlElementDescription.wasdStick(
                Binding.KEY_W, Binding.KEY_D, Binding.KEY_S, Binding.KEY_A, 0.5f, 0.5f,
            )
            else -> ControlElementDescription.button("BTN", Binding.MOUSE_LEFT, "CIRCLE", 0.5f, 0.5f)
        }
        controls?.addElement(description)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) SteamWindowInsets.hideSystemBars(window)
    }

    override fun onPause() {
        controls?.saveToPrefs()
        super.onPause()
    }

    companion object {
        const val EXTRA_INSTANCE_NAME = "instance_name"
    }
}

private enum class EditorDialog { ADD, RESET }

@Composable
internal fun ControlsEditorScreen(
    background: Bitmap?,
    selected: ControlElement?,
    controlsLayer: @Composable () -> Unit,
    onAdd: (Int) -> Unit,
    onDismissPanel: () -> Unit,
    onReset: () -> Unit,
    onBackground: () -> Unit,
    onClear: () -> Unit,
    onDone: () -> Unit,
    onDelete: () -> Unit,
    onInvalidate: () -> Unit,
    onApplyAlpha: (Int) -> Unit,
    menuPosition: Offset? = null,
    onMenuMoved: (Offset) -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    var dialog by rememberSaveable { mutableStateOf<EditorDialog?>(null) }
    BoxWithConstraints(Modifier.fillMaxSize().background(colorResource(R.color.pabox_desktop_background))) {
        val panelWidth = minOf(326.dp, maxWidth * 0.62f)
        if (background != null) {
            Image(background.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            EditorGrid()
        }
        controlsLayer()
        if (selected != null) {
            key(selected) {
                EditControlPanel(
                    selected,
                    Modifier.align(Alignment.TopEnd)
                        .padding(top = 9.dp, end = 9.dp, bottom = 9.dp).width(panelWidth),
                    onDismissPanel, onDelete, onInvalidate, onApplyAlpha,
                )
            }
        } else {
            Surface(
                Modifier.align(Alignment.BottomStart).padding(12.dp),
                shape = MaterialTheme.shapes.small, color = colors.inverseSurface,
                contentColor = colors.inverseOnSurface,
            ) {
                Text(
                    stringResource(R.string.editor_preview_hint),
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        val menuInset = 10.dp
        FloatingEditorMenu(
            width = minOf(216.dp, (maxWidth - menuInset * 2).coerceAtLeast(0.dp)),
            inset = menuInset,
            position = menuPosition ?: Offset(0.5f, 0.1f),
            onMoved = onMenuMoved,
            hasBackground = background != null,
            onAdd = { dialog = EditorDialog.ADD },
            onBackground = onBackground,
            onClear = onClear,
            onReset = { dialog = EditorDialog.RESET },
            onDone = onDone,
        )
    }
    when (dialog) {
        EditorDialog.ADD -> OptionDialog(
            stringResource(R.string.editor_add),
            listOf(stringResource(R.string.editor_button), stringResource(R.string.editor_mouse_stick),
                stringResource(R.string.editor_camera_stick)),
            onDismiss = { dialog = null },
            onSelect = { dialog = null; onAdd(it) },
        )
        EditorDialog.RESET -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.editor_reset)) },
            text = { Text(stringResource(R.string.editor_reset_confirm)) },
            confirmButton = {
                Button({ dialog = null; onReset() }, Modifier.touchTarget()) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = { TextButton({ dialog = null }, Modifier.touchTarget()) { Text(stringResource(android.R.string.cancel)) } },
        )
        null -> Unit
    }
}

@Composable
private fun FloatingEditorMenu(
    width: Dp,
    inset: Dp,
    position: Offset,
    onMoved: (Offset) -> Unit,
    hasBackground: Boolean,
    onAdd: () -> Unit,
    onBackground: () -> Unit,
    onClear: () -> Unit,
    onReset: () -> Unit,
    onDone: () -> Unit,
) {
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val dragLabel = stringResource(R.string.editor_move_menu)
    MovableOverlay(position, width, 58.dp, inset, onMoved) { placement, drag ->
        Surface(
            modifier = placement,
            shape = MaterialTheme.shapes.large,
            color = colors.surfaceContainerHigh,
            shadowElevation = 4.dp,
        ) {
            Row(
                Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(MinimumTouchTarget).then(drag)
                        .semantics { contentDescription = dragLabel },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(18.dp)) {
                        val radius = 1.6.dp.toPx()
                        val spacing = 5.dp.toPx()
                        for (row in -1..1) {
                            val y = center.y + row * spacing
                            drawCircle(colors.onSurfaceVariant, radius, Offset(center.x - spacing / 2, y))
                            drawCircle(colors.onSurfaceVariant, radius, Offset(center.x + spacing / 2, y))
                        }
                    }
                }
                IconButton(onAdd, Modifier.touchTarget()) {
                    Icon(Icons.Filled.Add, stringResource(R.string.editor_add))
                }
                Box {
                    IconButton({ menuOpen = true }, Modifier.touchTarget()) {
                        Icon(Icons.Filled.MoreVert, stringResource(R.string.editor_more))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.editor_bg_set)) },
                            onClick = {
                                menuOpen = false
                                onBackground()
                            },
                        )
                        if (hasBackground) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.editor_bg_clear)) },
                                onClick = {
                                    menuOpen = false
                                    onClear()
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.editor_reset)) },
                            onClick = {
                                menuOpen = false
                                onReset()
                            },
                        )
                    }
                }
                FilledIconButton(onDone, Modifier.touchTarget()) {
                    Icon(Icons.Filled.Done, stringResource(R.string.editor_done))
                }
            }
        }
    }
}

@Composable
private fun EditorGrid() {
    Canvas(Modifier.fillMaxSize()) {
        val spacing = 28.dp.toPx()
        val color = Color.White.copy(alpha = 0.055f)
        for (column in 1..(size.width / spacing).toInt()) {
            val x = column * spacing
            drawLine(color, Offset(x, 0f), Offset(x, size.height))
        }
        for (row in 1..(size.height / spacing).toInt()) {
            val y = row * spacing
            drawLine(color, Offset(0f, y), Offset(size.width, y))
        }
    }
}

@Composable
private fun EditControlPanel(
    element: ControlElement,
    modifier: Modifier,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    invalidate: () -> Unit,
    onApplyAlpha: (Int) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val title = when (element) {
        is ButtonElement -> stringResource(R.string.editor_button)
        is MouseStickElement -> stringResource(R.string.editor_mouse_stick)
        is WasdStickElement -> stringResource(R.string.editor_camera_stick)
        else -> element.editorLabel()
    }
    Surface(modifier, shape = MaterialTheme.shapes.large, color = colors.surfaceContainerHigh, shadowElevation = 3.dp) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                IconButton(onDismiss, Modifier.touchTarget()) { Icon(Icons.Filled.Close, stringResource(android.R.string.cancel)) }
            }
            HorizontalDivider(color = colors.outlineVariant)
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                EditorSlider(stringResource(R.string.editor_size), 50..200, (element.scale * 100f).roundToInt()) {
                    element.scale = it / 100f
                    invalidate()
                }
                EditorSlider(stringResource(R.string.editor_opacity), 5..100, (element.alpha / 2.55f).roundToInt()) {
                    element.alpha = (it * 2.55f).roundToInt()
                    invalidate()
                }
                OutlinedButton({ onApplyAlpha(element.alpha) }, Modifier.fillMaxWidth().touchTarget()) {
                    Text(stringResource(R.string.editor_apply_opacity))
                }
                HorizontalDivider(color = colors.outlineVariant)
                when (element) {
                    is ButtonElement -> {
                        BindingPicker(stringResource(R.string.editor_action), element.binding) { element.binding = it }
                        var label by remember { mutableStateOf(element.text.orEmpty()) }
                        OutlinedTextField(
                            label, { label = it; element.text = it; invalidate() }, Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.editor_label)) },
                            singleLine = true,
                        )
                        EditorSwitch(stringResource(R.string.editor_round), element.shape == ButtonElement.Shape.CIRCLE) {
                            element.shape = if (it) ButtonElement.Shape.CIRCLE else ButtonElement.Shape.RECT
                            invalidate()
                        }
                        EditorSwitch(stringResource(R.string.editor_toggle), element.isToggle) { element.isToggle = it }
                    }
                    is MouseStickElement -> EditorSlider(
                        stringResource(R.string.editor_sensitivity), 25..800, (element.sensitivity * 100f).roundToInt(),
                    ) { element.sensitivity = it / 100f }
                    is WasdStickElement -> {
                        val names = listOf(R.string.editor_up, R.string.editor_right, R.string.editor_down, R.string.editor_left)
                        names.forEachIndexed { index, name ->
                            BindingPicker(stringResource(name), element.getDir(index)) { element.setDir(index, it) }
                        }
                    }
                }
                FilledTonalButton(
                    onDelete, Modifier.fillMaxWidth().touchTarget(),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colors.errorContainer, contentColor = colors.onErrorContainer,
                    ),
                ) {
                    Icon(Icons.Filled.Delete, null, Modifier.padding(end = 5.dp).size(21.dp))
                    Text(stringResource(R.string.editor_delete))
                }
            }
        }
    }
}

@Composable
private fun EditorSlider(label: String, range: IntRange, initial: Int, onChange: (Int) -> Unit) {
    var value by remember { mutableStateOf(initial.coerceIn(range)) }
    Text(stringResource(R.string.editor_slider_value, label, value),
        style = MaterialTheme.typography.labelLarge)
    Slider(
        value.toFloat(),
        onValueChange = {
            value = it.roundToInt().coerceIn(range)
            onChange(value)
        },
        modifier = Modifier.fillMaxWidth().touchTarget(),
        valueRange = range.first.toFloat()..range.last.toFloat(),
    )
}

@Composable
private fun EditorSwitch(label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
    var checked by remember { mutableStateOf(initial) }
    Row(
        Modifier.fillMaxWidth().touchTarget().toggleable(
            checked, role = Role.Switch, onValueChange = {
                checked = it
                onChange(it)
            },
        ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun BindingPicker(label: String, initial: Binding, onChange: (Binding) -> Unit) {
    var binding by remember { mutableStateOf(initial) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val placementLabel = stringResource(R.string.steam_place_object)
    fun bindingLabel(value: Binding) = if (value == Binding.CONFIRM_PLACEMENT) placementLabel else value.label
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth().touchTarget()) { Text(bindingLabel(binding)) }
    }
    if (expanded) {
        val bindings = Binding.entries
        OptionDialog(
            label, bindings.map(::bindingLabel), { expanded = false },
            onSelect = {
                binding = bindings[it]
                onChange(binding)
                expanded = false
            },
            selected = binding.ordinal,
        )
    }
}

@Preview(widthDp = 800, heightDp = 400)
@Composable
private fun ControlsEditorPreview() {
    PABoxTheme {
        ControlsEditorScreen(
            background = null, selected = null, controlsLayer = {},
            onAdd = {}, onDismissPanel = {}, onReset = {}, onBackground = {}, onClear = {},
            onDone = {}, onDelete = {}, onInvalidate = {}, onApplyAlpha = {},
        )
    }
}
