package com.youfeng.pabox.ui.common

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

/** Positions an overlay in the viewport and supplies its drag handle modifier. */
@Composable
internal fun MovableOverlay(
    position: Offset?,
    width: Dp,
    height: Dp,
    inset: Dp,
    onMoved: (Offset) -> Unit,
    saveInterruptedDrag: Boolean = false,
    content: @Composable (Modifier, Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val savePosition by rememberUpdatedState(onMoved)
    var preview by remember { mutableStateOf<Offset?>(null) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val margin = with(density) { inset.roundToPx() }
        val widthPx = with(density) { width.roundToPx() }
        val heightPx = with(density) { height.roundToPx() }
        val travelX = (constraints.maxWidth - widthPx - 2 * margin).coerceAtLeast(0)
        val travelY = (constraints.maxHeight - heightPx - 2 * margin).coerceAtLeast(0)
        val savedPosition by rememberUpdatedState(position ?: Offset(0.5f, 0f))

        val placement = Modifier.absoluteOffset {
            val location = preview ?: savedPosition
            IntOffset(margin + (location.x * travelX).roundToInt(), margin + (location.y * travelY).roundToInt())
        }.size(width, height)
        val drag = Modifier.pointerInput(travelX, travelY, saveInterruptedDrag) {
            fun finishDrag(save: Boolean) {
                val last = preview ?: return
                preview = null
                if (save) savePosition(last)
            }

            try {
                detectDragGestures(
                    onDragEnd = { finishDrag(true) },
                    onDragCancel = { finishDrag(saveInterruptedDrag) },
                ) { change, amount ->
                    change.consume()
                    val start = preview ?: savedPosition
                    val dx = if (travelX > 0) amount.x / travelX else 0f
                    val dy = if (travelY > 0) amount.y / travelY else 0f
                    preview = Offset((start.x + dx).coerceIn(0f, 1f), (start.y + dy).coerceIn(0f, 1f))
                }
            } finally {
                // Resizing or detaching the overlay can cancel pointer input before the up event.
                finishDrag(saveInterruptedDrag)
            }
        }
        content(placement, drag)
    }
}
