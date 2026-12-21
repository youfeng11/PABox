package com.youfeng.pabox.input

import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import java.util.EnumSet
import kotlin.math.abs
import kotlin.math.sign

/** Maps physical controllers to the same mouse, keyboard and app actions as the touch overlay. */
internal class GamepadHandler(
    private val controls: InputControlsView,
    private val savedKeys: () -> List<Int>,
) {
    private var keys: List<Int> = emptyList()
    private var rightX = 0f
    private var rightY = 0f
    private var leftX = 0f
    private var leftY = 0f
    private var leftTrigger = 0f
    private var rightTrigger = 0f
    private var hatX = 0f
    private var hatY = 0f

    private val buttons = BooleanArray(GamepadMapping.COUNT)
    private var leftTriggerButton = false
    private var rightTriggerButton = false
    private var dpadUp = false
    private var dpadDown = false
    private var dpadLeft = false
    private var dpadRight = false
    private val held = EnumSet.noneOf(Binding::class.java)
    private var zoomElapsed = 0f
    private var pauseEdge = false
    private var startPauseEdge = false
    private var speed1Edge = false
    private var speed2Edge = false
    private var speed3Edge = false
    private var running = false
    private var lastFrameNanos = 0L

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val elapsed = if (lastFrameNanos == 0L) 1f / 60f else (frameTimeNanos - lastFrameNanos) / 1e9f
            lastFrameNanos = frameTimeNanos
            applyFrame(minOf(elapsed, 0.1f))
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun start() {
        if (running) return
        // The mapper is a separate page. Reload its committed mapping when play resumes.
        keys = savedKeys()
        running = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    fun stop() {
        if (!running) return
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        for (binding in EnumSet.copyOf(held)) setHeld(binding, false)
        rightX = 0f
        rightY = 0f
        leftX = 0f
        leftY = 0f
        leftTrigger = 0f
        rightTrigger = 0f
        hatX = 0f
        hatY = 0f
        buttons.fill(false)
        leftTriggerButton = false
        rightTriggerButton = false
        dpadUp = false
        dpadDown = false
        dpadLeft = false
        dpadRight = false
        pauseEdge = false
        startPauseEdge = false
        speed1Edge = false
        speed2Edge = false
        speed3Edge = false
    }

    fun onKey(event: KeyEvent): Boolean {
        if (!isFromGamepad(event.source)) return false
        if (event.repeatCount > 0) return true
        val down = event.action == KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> dpadUp = down
            KeyEvent.KEYCODE_DPAD_DOWN -> dpadDown = down
            KeyEvent.KEYCODE_DPAD_LEFT -> dpadLeft = down
            KeyEvent.KEYCODE_DPAD_RIGHT -> dpadRight = down
            KeyEvent.KEYCODE_DPAD_CENTER -> Unit
            KeyEvent.KEYCODE_BUTTON_L2 -> leftTriggerButton = down
            KeyEvent.KEYCODE_BUTTON_R2 -> rightTriggerButton = down
            KeyEvent.KEYCODE_BACK -> buttons[GamepadMapping.L_B] = down
            else -> {
                val logical = keys.indexOf(event.keyCode)
                if (logical >= 0) buttons[logical] = down
            }
        }
        // Unbound controller buttons should not trigger Android focus or back navigation.
        return true
    }

    fun onMotion(event: MotionEvent): Boolean {
        if (!isFromGamepad(event.source) || event.action != MotionEvent.ACTION_MOVE) return false
        rightX = event.getAxisValue(MotionEvent.AXIS_Z)
        rightY = event.getAxisValue(MotionEvent.AXIS_RZ)
        leftX = event.getAxisValue(MotionEvent.AXIS_X)
        leftY = event.getAxisValue(MotionEvent.AXIS_Y)
        hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
        hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
        leftTrigger = readTrigger(event, LEFT_TRIGGER_AXES)
        rightTrigger = readTrigger(event, RIGHT_TRIGGER_AXES)
        return true
    }

    private fun readTrigger(event: MotionEvent, axes: IntArray): Float {
        val device = event.device
        for (axis in axes) {
            if (device != null && device.getMotionRange(axis, event.source) == null &&
                device.getMotionRange(axis) == null
            ) continue
            val value = minOf(1f, abs(event.getAxisValue(axis)))
            if (value > 0f) return value
        }
        return 0f
    }

    /** Combine physical sources each frame, so buttons and analog triggers can share actions. */
    private fun applyFrame(elapsed: Float) {
        val dx = curve(rightX)
        val dy = curve(rightY)
        if (dx != 0f || dy != 0f) {
            controls.moveCursorBy(dx * CURSOR_SPEED * elapsed, dy * CURSOR_SPEED * elapsed)
        }
        setHeld(Binding.KEY_D, leftX > CAMERA_THRESHOLD)
        setHeld(Binding.KEY_A, leftX < -CAMERA_THRESHOLD)
        setHeld(Binding.KEY_S, leftY > CAMERA_THRESHOLD)
        setHeld(Binding.KEY_W, leftY < -CAMERA_THRESHOLD)

        setHeld(Binding.MOUSE_LEFT, rightTrigger > TRIGGER_THRESHOLD || rightTriggerButton || buttons[GamepadMapping.L_A])
        setHeld(Binding.MOUSE_RIGHT, leftTrigger > TRIGGER_THRESHOLD || leftTriggerButton || buttons[GamepadMapping.L_X])
        setHeld(Binding.KEY_ESCAPE, buttons[GamepadMapping.L_B])
        setHeld(Binding.KEY_R, buttons[GamepadMapping.L_Y])
        setHeld(Binding.KEY_LSHIFT, buttons[GamepadMapping.L_L3])
        setHeld(Binding.TOGGLE_KEYBOARD, buttons[GamepadMapping.L_SELECT])
        setHeld(Binding.TOGGLE_CONTROLS, buttons[GamepadMapping.L_R3])

        zoomElapsed += elapsed
        if (zoomElapsed >= ZOOM_INTERVAL) {
            val zoom = when {
                buttons[GamepadMapping.L_RB] -> Binding.SCROLL_UP
                buttons[GamepadMapping.L_LB] -> Binding.SCROLL_DOWN
                else -> null
            }
            if (zoom == null) {
                zoomElapsed = ZOOM_INTERVAL
            } else {
                controls.inject(zoom, true)
                zoomElapsed = 0f
            }
        }

        speed1Edge = edgeTap(Binding.KEY_1, dpadLeft || hatX < -0.5f, speed1Edge)
        speed2Edge = edgeTap(Binding.KEY_2, dpadUp || hatY < -0.5f, speed2Edge)
        speed3Edge = edgeTap(Binding.KEY_3, dpadRight || hatX > 0.5f, speed3Edge)
        pauseEdge = edgeTap(Binding.KEY_SPACE, dpadDown || hatY > 0.5f, pauseEdge)
        startPauseEdge = edgeTap(Binding.KEY_SPACE, buttons[GamepadMapping.L_START], startPauseEdge)
    }

    private fun setHeld(binding: Binding, down: Boolean) {
        val changed = if (down) held.add(binding) else held.remove(binding)
        if (changed) controls.inject(binding, down)
    }

    private fun edgeTap(binding: Binding, down: Boolean, previous: Boolean): Boolean {
        if (down && !previous) controls.tapCursor(binding)
        return down
    }

    private fun curve(value: Float): Float {
        val magnitude = abs(value)
        if (magnitude < DEAD_ZONE) return 0f
        val adjusted = (magnitude - DEAD_ZONE) / (1f - DEAD_ZONE)
        return value.sign * adjusted * adjusted
    }

    private fun isFromGamepad(source: Int): Boolean =
        source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK ||
            source and InputDevice.SOURCE_DPAD == InputDevice.SOURCE_DPAD

    companion object {
        private const val DEAD_ZONE = 0.15f
        private const val CAMERA_THRESHOLD = 0.50f
        private const val TRIGGER_THRESHOLD = 0.30f
        private const val CURSOR_SPEED = 1400f
        private const val ZOOM_INTERVAL = 0.09f
        private val LEFT_TRIGGER_AXES = intArrayOf(
            MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE, MotionEvent.AXIS_GENERIC_1, MotionEvent.AXIS_GENERIC_3
        )
        private val RIGHT_TRIGGER_AXES = intArrayOf(
            MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS, MotionEvent.AXIS_GENERIC_2, MotionEvent.AXIS_GENERIC_4
        )
    }
}
