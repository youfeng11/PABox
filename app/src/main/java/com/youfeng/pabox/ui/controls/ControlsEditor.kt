package com.youfeng.pabox.ui.controls

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.safeDrawingPadding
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
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalContext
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.youfeng.pabox.R
import com.youfeng.pabox.input.Binding
import com.youfeng.pabox.input.ButtonElement
import com.youfeng.pabox.input.ControlElement
import com.youfeng.pabox.input.ControlElementDescription
import com.youfeng.pabox.input.InputControlsView
import com.youfeng.pabox.input.MouseStickElement
import com.youfeng.pabox.input.WasdStickElement
import com.youfeng.pabox.ui.common.MinimumTouchTarget
import com.youfeng.pabox.ui.common.MovableOverlay
import com.youfeng.pabox.ui.common.OptionDialog
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.common.touchTarget
import kotlin.math.roundToInt

@Composable
internal fun ControlsEditorRoute(
    model: ControlsEditorViewModel, menuPosition: Offset?, onMenuMoved: (Offset) -> Unit,
    renderScale: Float, onBack: () -> Unit, onControlsSaved: () -> Unit, controlsFactory: InputControlsView.Factory,
) {
    val context = LocalContext.current
    val referenceImage by model.background.collectAsStateWithLifecycle()
    LaunchedEffect(model) { model.load() }
    var selected by remember { mutableStateOf<ControlElement?>(null) }
    var controls by remember { mutableStateOf<InputControlsView?>(null) }
    val pickBackground = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let(model::importImage)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { controls?.saveToPrefs() }

    ControlsEditorScreen(
        menuPosition = menuPosition,
        onMenuMoved = onMenuMoved,
        background = referenceImage,
        selected = selected,
        controlsLayer = {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { viewContext ->
                    controlsFactory.create(viewContext, renderScale).also {
                        controls = it
                        it.setEditMode(true) { element -> selected = element }
                    }
                },
                onRelease = {
                    it.saveToPrefs()
                    onControlsSaved()
                },
            )
        },
        onAdd = { index ->
            val description = when (index) {
                1 -> ControlElementDescription.mouseStick(0.5f, 0.5f)
                2 -> ControlElementDescription.wasdStick(
                    Binding.KEY_W, Binding.KEY_D, Binding.KEY_S, Binding.KEY_A, 0.5f, 0.5f,
                )
                else -> ControlElementDescription.button("BTN", Binding.MOUSE_LEFT, "CIRCLE", 0.5f, 0.5f)
            }
            controls?.addElement(description)
        },
        onDismissPanel = { selected = null },
        onReset = {
            controls?.loadDefault()
            selected = null
        },
        onBackground = { pickBackground.launch("image/*") },
        onClear = model::clear,
        onDone = onBack,
        onDelete = {
            controls?.removeSelected()
            selected = null
        },
        onInvalidate = { controls?.invalidate() },
        onApplyAlpha = {
            controls?.applyAlphaToAll(it)
            Toast.makeText(context, R.string.editor_opacity_applied, Toast.LENGTH_SHORT).show()
        },
    )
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
    Box(Modifier.fillMaxSize().background(colorResource(R.color.pabox_desktop_background))) {
        if (background != null) {
            Image(background.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            EditorGrid()
        }
        controlsLayer()
        // Keep the editable layer in game coordinates and inset just the editor UI.
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val panelWidth = minOf(326.dp, maxWidth * 0.62f)
            val menuInset = 10.dp
            val menuWidth = minOf(216.dp, (maxWidth - menuInset * 2).coerceAtLeast(0.dp))
            // Keep the default menu clear of the editor. An explicit drag position always wins.
            val menuAbovePanel = menuPosition == null && maxWidth < panelWidth + menuWidth + menuInset * 3
            val panelTop = if (menuAbovePanel) EditorMenuHeight + menuInset * 2 else 9.dp
            if (selected != null) {
                key(selected) {
                    EditControlPanel(
                        selected,
                        Modifier.align(Alignment.TopEnd)
                            .padding(top = panelTop, end = 9.dp, bottom = 9.dp).width(panelWidth),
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
            FloatingEditorMenu(
                width = menuWidth,
                inset = menuInset,
                position = menuPosition ?: when {
                    selected == null -> Offset(0.5f, 0.1f)
                    menuAbovePanel -> Offset(0.5f, 0f)
                    else -> Offset(0f, 0.1f)
                },
                onMoved = onMenuMoved,
                hasBackground = background != null,
                onAdd = { dialog = EditorDialog.ADD },
                onBackground = onBackground,
                onClear = onClear,
                onReset = { dialog = EditorDialog.RESET },
                onDone = onDone,
            )
        }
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

private val EditorMenuHeight = 58.dp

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
    MovableOverlay(position, width, EditorMenuHeight, inset, onMoved) { placement, drag ->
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
                        BindingPicker(element, stringResource(R.string.editor_action), element.binding) { element.binding = it }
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
                            BindingPicker(element, stringResource(name), element.getDir(index)) { element.setDir(index, it) }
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
    val state = rememberSliderState(
        value = initial.coerceIn(range).toFloat(),
        trackRange = range.first.toFloat()..range.last.toFloat(),
    )
    Text(
        stringResource(R.string.editor_slider_value, label, state.value.roundToInt()),
        style = MaterialTheme.typography.labelLarge,
    )
    Slider(
        state = state,
        onValueChange = {
            val value = it.roundToInt().coerceIn(range)
            state.value = value.toFloat()
            onChange(value)
        },
        modifier = Modifier.fillMaxWidth().touchTarget(),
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
private fun BindingPicker(
    element: ControlElement, label: String, initial: Binding, onChange: (Binding) -> Unit,
) {
    var binding by remember(element, initial) { mutableStateOf(initial) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelLarge)
        OutlinedButton({ expanded = true }, Modifier.fillMaxWidth().touchTarget()) { Text(binding.label) }
    }
    if (expanded) {
        val bindings = element.availableBindings()
        OptionDialog(
            label, bindings.map { it.label }, { expanded = false },
            onSelect = {
                binding = bindings[it]
                onChange(binding)
                expanded = false
            },
            selected = bindings.indexOf(binding),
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
