package com.youfeng.pabox.input

import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import kotlin.math.abs
import kotlin.math.sqrt

/** Relative cursor pad. A short tap left-clicks at the shared cursor. */
class MouseStickElement(view: InputControlsView, description: ControlElementDescription) :
    ControlElement(view, description) {

    var sensitivity = description.sensitivity.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY)
        set(value) { field = value.coerceIn(MIN_SENSITIVITY, MAX_SENSITIVITY) }

    private var pointerId = -1
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var moved = false
    private var knobX = 0f
    private var knobY = 0f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private fun outerRadius(): Float = dp(47f) * scale
    private fun knobRadius(): Float = dp(40f) * scale

    override fun isPointOver(x: Float, y: Float): Boolean {
        val dx = x - centerX()
        val dy = y - centerY()
        val radius = maxOf(outerRadius(), dp(MIN_TOUCH_RADIUS_DP))
        return dx * dx + dy * dy <= radius * radius
    }

    override fun handleTouch(event: MotionEvent): Boolean {
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = event.getX(index)
                val y = event.getY(index)
                // Recover an ID whose UP was lost, while keeping any finger still on the pad.
                if (!isPointOver(x, y) || (pointerId >= 0 && event.findPointerIndex(pointerId) >= 0)) return false
                pointerId = event.getPointerId(index)
                downX = x
                downY = y
                lastX = x
                lastY = y
                downTime = event.eventTime
                moved = false
                clampKnob(x, y)
                view.invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pointerId < 0) return false
                val pointer = event.findPointerIndex(pointerId)
                if (pointer < 0) return true
                val x = event.getX(pointer)
                val y = event.getY(pointer)
                view.moveCursorBy((x - lastX) * sensitivity, (y - lastY) * sensitivity)
                lastX = x
                lastY = y
                if (abs(x - downX) + abs(y - downY) > dp(12f)) moved = true
                clampKnob(x, y)
                view.invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val cancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                if (!cancel && event.getPointerId(index) != pointerId) return false
                if (!cancel && !moved && event.eventTime - downTime < 250L) {
                    view.revealCursor()
                    view.tapCursor(Binding.MOUSE_LEFT)
                }
                reset()
                view.invalidate()
                return !cancel
            }
        }
        return false
    }

    private fun clampKnob(x: Float, y: Float) {
        val dx = x - centerX()
        val dy = y - centerY()
        val maximum = outerRadius() - knobRadius()
        val length = sqrt(dx * dx + dy * dy)
        val multiplier = if (length > maximum && length > 0.001f) maximum / length else 1f
        knobX = dx * multiplier
        knobY = dy * multiplier
    }

    override fun reset() {
        pointerId = -1
        knobX = 0f
        knobY = 0f
    }

    override fun draw(canvas: Canvas) {
        val cx = centerX()
        val cy = centerY()
        fill.color = 0x00FFFFFF or ((alpha * 0.30f).toInt() shl 24)
        stroke.color = if (highlighted) view.selectionColor else 0x00FFFFFF or (minOf(255, alpha + 30) shl 24)
        stroke.strokeWidth = dp(if (highlighted) 3f else 2f)
        canvas.drawCircle(cx, cy, outerRadius(), fill)
        canvas.drawCircle(cx, cy, outerRadius(), stroke)
        canvas.drawCircle(cx + knobX, cy + knobY, knobRadius(), fill)
        canvas.drawCircle(cx + knobX, cy + knobY, knobRadius(), stroke)
    }

    override fun describe() = baseDescribe(ControlElementDescription().also {
        it.type = "MOUSE_STICK"
        it.sensitivity = sensitivity
    })

    override fun editorLabel(): String = "Mouse-stick (cursor)"

    companion object {
        private const val MIN_SENSITIVITY = 0.25f
        private const val MAX_SENSITIVITY = 8.0f
    }
}
