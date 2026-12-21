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
    private val floating = description.floating
    private val sprint = description.sprint
    private var sprintPressed = false
    private var sprintRequestedAt = -1L
    private val engageSprint = Runnable {
        if (pointerId >= 0 && sprintRequestedAt >= 0) {
            setSprint(true)
            view.invalidate()
        }
    }
    private var anchorX = 0f
    private var anchorY = 0f
    private var knobX = 0f
    private var knobY = 0f
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    private fun outerRadius(): Float = dp(47f) * scale
    private fun knobRadius(): Float = dp(23f) * scale

    override fun isPointOver(x: Float, y: Float): Boolean {
        val dx = x - centerX()
        val dy = y - centerY()
        val radius = maxOf(outerRadius() + if (floating) dp(20f) else 0f, dp(MIN_TOUCH_RADIUS_DP))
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
                anchorX = if (floating) x else centerX()
                anchorY = if (floating) y else centerY()
                update(x, y, event.eventTime)
                view.invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pointerId < 0) return false
                val pointer = event.findPointerIndex(pointerId)
                if (pointer >= 0) {
                    update(event.getX(pointer), event.getY(pointer), event.eventTime)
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

    private fun update(x: Float, y: Float, time: Long) {
        var dx = x - anchorX
        var dy = y - anchorY
        val maximum = outerRadius() - knobRadius()
        val length = sqrt(dx * dx + dy * dy)
        if (sprint) {
            if (sprintPressed) {
                if (length < outerRadius() * 0.8f) setSprint(false)
            } else if (length >= outerRadius() * 1.15f) {
                if (sprintRequestedAt < 0) {
                    sprintRequestedAt = time
                    view.postDelayed(engageSprint, SPRINT_DWELL_MILLIS)
                } else if (time - sprintRequestedAt >= SPRINT_DWELL_MILLIS) setSprint(true)
            } else {
                sprintRequestedAt = -1L
                view.removeCallbacks(engageSprint)
            }
        }
        if (length > maximum && length > 0.001f) {
            val multiplier = maximum / length
            dx *= multiplier
            dy *= multiplier
        }
        knobX = dx
        knobY = dy
        val nx = if (maximum > 0) dx / maximum else 0f
        val ny = if (maximum > 0) dy / maximum else 0f
        fun threshold(index: Int) = if (floating && pressed[index]) 0.20f else DEAD_ZONE
        updateDirection(0, ny < -threshold(0))
        updateDirection(1, nx > threshold(1))
        updateDirection(2, ny > threshold(2))
        updateDirection(3, nx < -threshold(3))
    }

    private fun updateDirection(index: Int, down: Boolean) {
        if (down == pressed[index]) return
        pressed[index] = down
        view.inject(directions[index], down)
    }

    private fun setSprint(pressed: Boolean) {
        sprintRequestedAt = -1L
        view.removeCallbacks(engageSprint)
        if (sprintPressed == pressed) return
        sprintPressed = pressed
        view.inject(Binding.KEY_LSHIFT, pressed)
    }

    override fun reset() {
        setSprint(false)
        for (index in directions.indices) updateDirection(index, false)
        pointerId = -1
        knobX = 0f
        knobY = 0f
    }

    override fun draw(canvas: Canvas) {
        val cx = if (floating && pointerId >= 0) anchorX else centerX()
        val cy = if (floating && pointerId >= 0) anchorY else centerY()
        fill.color = 0x00FFFFFF or ((alpha * 0.20f).toInt() shl 24)
        stroke.color = when {
            highlighted -> view.selectionColor
            sprintPressed -> view.highlightColor
            else -> 0x00FFFFFF or (minOf(255, alpha + 30) shl 24)
        }
        stroke.strokeWidth = dp(if (highlighted) 3f else 2f)
        canvas.drawCircle(cx, cy, outerRadius(), fill)
        canvas.drawCircle(cx, cy, outerRadius(), stroke)
        canvas.drawCircle(cx + knobX, cy + knobY, knobRadius(), fill)
        canvas.drawCircle(cx + knobX, cy + knobY, knobRadius(), stroke)
    }

    override fun describe() = baseDescribe(ControlElementDescription().also { description ->
        description.type = "WASD_STICK"
        description.floating = floating
        description.sprint = sprint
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
        private const val SPRINT_DWELL_MILLIS = 150L
    }
}
