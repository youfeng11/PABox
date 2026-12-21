package com.youfeng.pabox.input

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import androidx.core.graphics.withTranslation
import com.youfeng.pabox.R

/** A preview owns its action row only until the tool changes or the user dismisses it. */
internal class BuildActions(
    private val view: InputControlsView,
    private val dispatch: (Action) -> Unit,
) {
    enum class Action { CANCEL, ROTATE, CONFIRM }

    private val buttons = ArrayList<Action>(3)
    private var confirmEnabled = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val check = Path().apply { moveTo(-9f, 0f); lineTo(-3f, 6f); lineTo(10f, -7f) }
    private val icon = RectF(-13f, -13f, 13f, 13f)
    private val overlay = view.context.getColor(R.color.pabox_game_overlay)
    private val onOverlay = view.context.getColor(R.color.pabox_on_game_overlay)
    private val confirm = view.context.getColor(R.color.pabox_game_confirm)
    private val onConfirm = view.context.getColor(R.color.pabox_on_game_confirm)
    private val density = view.density()
    private val step = 52f * density
    private var firstX = 0f
    private var y = 0f
    private var pointer = -1
    private var pressed: Action? = null

    fun hide() {
        buttons.clear()
        reset()
    }

    fun reset() {
        pressed = null
        pointer = -1
    }

    fun place(left: Float, top: Float, right: Float, bottom: Float,
              rotate: Boolean, enabled: Boolean) {
        buttons.clear()
        buttons.add(Action.CANCEL)
        if (rotate) buttons.add(Action.ROTATE)
        // Preserve the button slot while the current target is already submitted.
        buttons.add(Action.CONFIRM)
        confirmEnabled = enabled
        val span = (buttons.size - 1) * step
        val margin = 30f * density
        val xMax = maxOf(margin, view.width - margin - span)
        firstX = ((left + right - span) / 2).coerceIn(margin, xMax)
        // Leave room for corner handles, the size label and the bottom toolbar.
        val upper = top - 64 * density
        val lower = bottom + 52 * density
        val yMin = 58f * density
        val yMax = maxOf(yMin, view.height - 86 * density)
        y = when {
            upper >= yMin -> upper
            lower <= yMax -> lower
            right + span + 2 * margin + 12 * density < view.width -> {
                firstX = right + margin + 12 * density
                (top + bottom) / 2
            }
            left > span + 2 * margin + 12 * density -> {
                firstX = left - span - margin - 12 * density
                (top + bottom) / 2
            }
            else -> yMin
        }.coerceIn(yMin, yMax)
    }

    fun hit(x: Float, touchY: Float): Action? {
        if (kotlin.math.abs(touchY - y) > step / 2) return null
        for (index in buttons.indices) {
            if (kotlin.math.abs(x - firstX - index * step) <= step / 2) return buttons[index]
        }
        return null
    }

    // Activate on release so sliding away or adding another finger cancels a tap.
    fun touch(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            reset()
            pressed = hit(event.x, event.y) ?: return false
            pointer = event.getPointerId(0)
        } else if (pointer < 0) return false
        val index = event.findPointerIndex(pointer)
        if (index < 0 || event.pointerCount != 1 || hit(event.getX(index), event.getY(index)) != pressed) {
            pressed = null
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_CANCEL -> reset()
            MotionEvent.ACTION_UP -> {
                val action = pressed
                reset()
                if (action != null && (action != Action.CONFIRM || confirmEnabled)) {
                    view.maybeHaptic()
                    dispatch(action)
                }
            }
        }
        view.invalidate()
        return true
    }

    fun draw(canvas: Canvas) {
        for (index in buttons.indices) {
            val action = buttons[index]
            canvas.withTranslation(firstX + index * step, y) {
                scale(this@BuildActions.density, this@BuildActions.density)
                paint.style = Paint.Style.FILL
                val positive = action == Action.CONFIRM && confirmEnabled
                val foreground = if (positive) onConfirm else onOverlay
                paint.color = if (positive) confirm else overlay
                canvas.drawCircle(0f, 0f, 21f, paint)
                if (pressed == action) {
                    paint.color = foreground
                    paint.alpha = 26 // 10% pressed state layer
                    canvas.drawCircle(0f, 0f, 21f, paint)
                }
                paint.color = foreground
                if (action == Action.CONFIRM && !confirmEnabled) paint.alpha = 97
                paint.strokeWidth = 2.6f
                paint.style = Paint.Style.STROKE
                when (action) {
                    Action.CANCEL -> {
                        canvas.drawLine(-7f, -7f, 7f, 7f, paint)
                        canvas.drawLine(-7f, 7f, 7f, -7f, paint)
                    }
                    Action.ROTATE -> ControlIcons.get(view.context, "rotate_right")?.let {
                        canvas.drawBitmap(it, null, icon, null)
                    }
                    Action.CONFIRM -> canvas.drawPath(check, paint)
                }
            }
        }
    }
}
