package com.youfeng.pabox.ui.desktop

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.withClip
import com.youfeng.pabox.R
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_AREA_PREVIEW
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_AREA_REMOVAL
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_CAN_CONFIRM
import com.youfeng.pabox.gamepatch.GameTouchState
import com.youfeng.pabox.input.InputControlsView

/** Main-thread representation of the latest native construction preview. */
internal class BuildAreaOverlay(private val controlOverlay: InputControlsView) {
    private val context get() = controlOverlay.context
    private val areaHighlight = context.getColor(R.color.pabox_game_highlight)
    private val areaRemoveHighlight = context.getColor(R.color.pabox_game_removal)
    private val areaLabelBackground = context.getColor(R.color.pabox_game_overlay)
    private val areaLabelText = context.getColor(R.color.pabox_on_game_overlay)
    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private var lastPreview = 0L
    private var previewFlags = 0
    private var areaBounds = 0L
    private var areaSize = 0
    private var areaRemoval = false

    fun update(preview: GameTouchState?): Boolean {
        val bounds = preview?.areaBounds ?: 0L
        val confirm = preview?.hasPlacement(PLACE_CAN_CONFIRM) == true
        val rotate = preview?.showsRotationButton() == true
        val flags = (if (confirm) 1 else 0) or (if (rotate) 2 else 0)
        if (lastPreview != bounds || previewFlags != flags) {
            lastPreview = bounds
            previewFlags = flags
            controlOverlay.setBuildPreview(bounds, confirm, rotate)
        }
        val state = preview?.takeIf { it.hasPlacement(PLACE_AREA_PREVIEW) }
        val packed = if (state == null) 0L else bounds
        val size = state?.areaSize ?: 0
        val removal = state?.hasPlacement(PLACE_AREA_REMOVAL) == true
        if (packed == areaBounds && size == areaSize && removal == areaRemoval) return false
        areaSize = size
        areaRemoval = removal
        areaBounds = packed
        return true
    }

    fun draw(canvas: Canvas, bounds: RectF, gameWidth: Int, gameHeight: Int) {
        val packed = areaBounds
        if (packed == 0L) return
        val sx = bounds.width() / gameWidth
        val sy = bounds.height() / gameHeight
        val left = bounds.left + (packed shr 48).toShort() * sx
        val top = bounds.top + (packed shr 32).toShort() * sy
        val right = bounds.left + (packed shr 16).toShort() * sx
        val bottom = bounds.top + packed.toShort() * sy
        if (right <= bounds.left || left >= bounds.right || bottom <= bounds.top || top >= bounds.bottom) return

        val density = controlOverlay.resources.displayMetrics.density
        canvas.withClip(bounds) {
            areaPaint.style = Paint.Style.FILL
            areaPaint.color = if (areaRemoval) areaRemoveHighlight else areaHighlight
            areaPaint.alpha = if (areaRemoval) 68 else 51
            canvas.drawRect(left, top, right, bottom, areaPaint)
            areaPaint.style = Paint.Style.STROKE
            areaPaint.strokeWidth = 2 * density
            areaPaint.alpha = 255
            canvas.drawRect(left, top, right, bottom, areaPaint)
            areaPaint.style = Paint.Style.FILL
            val handle = 4 * density
            canvas.drawCircle(left, top, handle, areaPaint)
            canvas.drawCircle(right, top, handle, areaPaint)
            canvas.drawCircle(right, bottom, handle, areaPaint)
            canvas.drawCircle(left, bottom, handle, areaPaint)
            if (right - left > 64 * density && bottom - top > 64 * density) {
                val midX = (left + right) / 2
                val midY = (top + bottom) / 2
                canvas.drawCircle(left, midY, handle, areaPaint)
                canvas.drawCircle(right, midY, handle, areaPaint)
                canvas.drawCircle(midX, top, handle, areaPaint)
                canvas.drawCircle(midX, bottom, handle, areaPaint)
            }

            val size = areaSize
            if (size != 0) {
                val label = "${size ushr 16} × ${size and 0xffff}"
                areaPaint.textSize = 14 * density
                val half = areaPaint.measureText(label) / 2 + 6 * density
                val labelX = ((left + right) / 2).coerceIn(bounds.left + half, maxOf(bounds.left + half, bounds.right - half))
                val labelY = (top - 8 * density).coerceIn(
                    bounds.top + 22 * density, maxOf(bounds.top + 22 * density, bounds.bottom - 4 * density)
                )
                areaPaint.color = areaLabelBackground
                canvas.drawRoundRect(
                    labelX - half, labelY - 16 * density, labelX + half, labelY + 4 * density,
                    5 * density, 5 * density, areaPaint,
                )
                areaPaint.color = areaLabelText
                canvas.drawText(label, labelX, labelY, areaPaint)
            }
        }
    }
}
