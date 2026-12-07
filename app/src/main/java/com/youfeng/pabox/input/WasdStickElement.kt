package com.youfeng.pabox.input

import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import kotlin.math.sqrt

/** Directional stick with up, right, down and left bindings, in that order. */
class WasdStickElement(view: InputControlsView, description: ControlElementDescription) :
    ControlElement(view, description) {

    private val directions = arrayOf(Binding.KEY_W, Binding.KEY_D, Binding.KEY_S, Binding.KEY_A).also { defaults ->
        for (index in defaults.indices) {
            defaults[index] = Binding.fromName(description.bindings?.getOrNull(index), defaults[index])
        }
    }
    private val pressed = BooleanArray(directions.size)
    private var pointerId = -1
    private var knobX = 0f
    private var knobY = 0f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private fun outerRadius(): Float = dp(47f) * scale
    private fun knobRadius(): Float = dp(23f) * scale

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
                if (!isPointOver(x, y) || (pointerId >= 0 && event.findPointerIndex(pointerId) >= 0)) return false
                pointerId = event.getPointerId(index)
                update(x, y)
                view.invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pointerId < 0) return false
                val pointer = event.findPointerIndex(pointerId)
                if (pointer >= 0) {
                    update(event.getX(pointer), event.getY(pointer))
                    view.invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val cancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                if (!cancel && event.getPointerId(index) != pointerId) return false
                reset()
                view.invalidate()
                return !cancel
            }
        }
        return false
    }

    private fun update(x: Float, y: Float) {
        var dx = x - centerX()
        var dy = y - centerY()
        val maximum = outerRadius() - knobRadius()
        val length = sqrt(dx * dx + dy * dy)
        if (length > maximum && length > 0.001f) {
            val multiplier = maximum / length
            dx *= multiplier
            dy *= multiplier
        }
        knobX = dx
        knobY = dy
        val nx = if (maximum > 0) dx / maximum else 0f
        val ny = if (maximum > 0) dy / maximum else 0f
        updateDirection(0, ny < -DEAD_ZONE)
        updateDirection(1, nx > DEAD_ZONE)
        updateDirection(2, ny > DEAD_ZONE)
        updateDirection(3, nx < -DEAD_ZONE)
    }

    private fun updateDirection(index: Int, down: Boolean) {
        if (down == pressed[index]) return
        pressed[index] = down
        view.inject(directions[index], down)
    }

    override fun reset() {
        for (index in directions.indices) updateDirection(index, false)
        pointerId = -1
        knobX = 0f
        knobY = 0f
    }

    override fun draw(canvas: Canvas) {
        val cx = centerX()
        val cy = centerY()
        fill.color = 0x00FFFFFF or ((alpha * 0.20f).toInt() shl 24)
        stroke.color = if (highlighted) view.selectionColor else 0x00FFFFFF or (minOf(255, alpha + 30) shl 24)
        stroke.strokeWidth = dp(if (highlighted) 3f else 2f)
        canvas.drawCircle(cx, cy, outerRadius(), fill)
        canvas.drawCircle(cx, cy, outerRadius(), stroke)
        canvas.drawCircle(cx + knobX, cy + knobY, knobRadius(), fill)
        canvas.drawCircle(cx + knobX, cy + knobY, knobRadius(), stroke)
    }

    override fun describe() = baseDescribe(ControlElementDescription().also { description ->
        description.type = "WASD_STICK"
        description.bindings = Array(directions.size) { directions[it].name }
    })

    override fun editorLabel(): String = "Camera-stick (keys)"

    fun getDir(index: Int): Binding = directions[index]

    fun setDir(index: Int, binding: Binding) {
        if (index !in directions.indices) return
        updateDirection(index, false)
        directions[index] = binding
    }

    companion object {
        private const val DEAD_ZONE = 0.30f
    }
}
