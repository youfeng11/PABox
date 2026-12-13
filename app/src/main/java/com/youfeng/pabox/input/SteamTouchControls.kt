package com.youfeng.pabox.input

import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.youfeng.pabox.input.Binding
import kotlin.math.abs
import kotlin.math.hypot

/** Turns touches on the game surface into camera movement and desktop pointer actions. */
class SteamTouchControls(private val view: View, private val actions: Actions) {
    interface Actions {
        fun canSelectTargets(): Boolean = false
        fun selectTarget(x: Float, y: Float, context: Boolean): Boolean = false
        fun dragTarget(gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float) = Unit
        fun inCharacterMode(): Boolean
        fun canPanDirectly(): Boolean
        fun placementActive(): Boolean
        fun drag(gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float)
        fun pan(dx: Float, dy: Float)
        fun hold(binding: Binding, pressed: Boolean, x: Float, y: Float)
        fun tap(binding: Binding, x: Float, y: Float)
        fun move(x: Float, y: Float)
        fun zoom(scale: Float, x: Float, y: Float): Boolean
        fun scroll(steps: Int, x: Float, y: Float)
        fun confirmRightClick()
    }

    private enum class Gesture { IDLE, PENDING, PAN, MIDDLE_DRAG, LEFT_DRAG, TARGET, PINCH }

    private val touchSlop = ViewConfiguration.get(view.context).scaledTouchSlop
    private var gesture = Gesture.IDLE
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var directPan = false
    private var dragGesture = 0

    private var pinchSpan = 0f
    private var pinchX = 0f
    private var pinchY = 0f
    private var wheelZoom = 0f

    fun onTouch(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val x = event.x
        val y = event.y
        val held = event.eventTime - event.downTime >= LONG_PRESS_MILLIS
        if (action == MotionEvent.ACTION_DOWN) {
            cancel()
            gesture = Gesture.PENDING
            dragGesture++
            downX = x
            downY = y
            lastX = x
            lastY = y
            directPan = actions.canPanDirectly()
            if (!directPan || actions.canSelectTargets()) actions.move(x, y)
        } else if (gesture == Gesture.IDLE) {
            return false
        }

        when (action) {
            MotionEvent.ACTION_POINTER_DOWN -> {
                cancel()
                gesture = Gesture.PINCH
                wheelZoom = 0f
                if (event.pointerCount == 2) {
                    pinchSpan = fingerSpan(event)
                    pinchX = (x + event.getX(1)) / 2
                    pinchY = (y + event.getY(1)) / 2
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (gesture == Gesture.PINCH) movePinch(event)
                pinchSpan = 0f
            }
            MotionEvent.ACTION_MOVE -> {
                if (gesture == Gesture.PINCH) movePinch(event)
                else moveFinger(x, y, held)
            }
            MotionEvent.ACTION_UP -> {
                if (gesture == Gesture.PENDING) {
                    val context = held && !actions.canSelectTargets()
                    if (actions.selectTarget(if (held) downX else x, if (held) downY else y, context)) {
                        if (context) actions.confirmRightClick()
                        view.performClick()
                    } else if (held) {
                        actions.tap(Binding.MOUSE_RIGHT, downX, downY)
                        actions.confirmRightClick()
                    } else {
                        actions.tap(Binding.MOUSE_LEFT, x, y)
                        view.performClick()
                    }
                }
                if (gesture == Gesture.PAN) sendDrag(x, y)
                if (gesture == Gesture.TARGET) sendTargetDrag(x, y)
                lastX = x
                lastY = y
                cancel()
            }
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }

    private fun fingerSpan(event: MotionEvent): Float =
        hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))

    private fun movePinch(event: MotionEvent) {
        if (event.pointerCount != 2) return
        val previousSpan = pinchSpan
        pinchSpan = fingerSpan(event)
        val x = (event.getX(0) + event.getX(1)) / 2
        val y = (event.getY(0) + event.getY(1)) / 2
        if (previousSpan >= 1f && pinchSpan >= 1f) actions.pan(x - pinchX, y - pinchY)
        pinchX = x
        pinchY = y
        if (previousSpan < 1f || pinchSpan < 1f || pinchSpan == previousSpan) return

        val scale = pinchSpan / previousSpan
        if (actions.zoom(scale, x, y)) {
            wheelZoom = 0f
        } else {
            wheelZoom += scale - 1f
            val steps = (wheelZoom / WHEEL_ZOOM_STEP).toInt()
            wheelZoom -= steps * WHEEL_ZOOM_STEP
            if (steps != 0) actions.scroll(steps, x, y)
        }
    }

    private fun moveFinger(x: Float, y: Float, held: Boolean) {
        if (gesture == Gesture.PENDING) {
            if (abs(x - downX) + abs(y - downY) <= touchSlop) return
            gesture = when {
                actions.canSelectTargets() -> Gesture.TARGET
                actions.inCharacterMode() || (held && !actions.placementActive()) -> Gesture.LEFT_DRAG
                directPan -> Gesture.PAN
                else -> Gesture.MIDDLE_DRAG
            }
            pointerButton()?.let { actions.hold(it, true, downX, downY) }
        }

        when (gesture) {
            Gesture.PAN -> sendDrag(x, y)
            Gesture.TARGET -> sendTargetDrag(x, y)
            Gesture.LEFT_DRAG, Gesture.MIDDLE_DRAG -> actions.move(x, y)
            else -> return
        }
        lastX = x
        lastY = y
    }

    private fun sendTargetDrag(x: Float, y: Float) =
        actions.dragTarget(dragGesture, downX, downY, x, y, x - lastX, y - lastY)

    private fun sendDrag(x: Float, y: Float) =
        actions.drag(dragGesture, downX, downY, x, y, x - lastX, y - lastY)

    private fun pointerButton(): Binding? = when (gesture) {
        Gesture.LEFT_DRAG -> Binding.MOUSE_LEFT
        Gesture.MIDDLE_DRAG -> Binding.MOUSE_MIDDLE
        else -> null
    }

    fun cancel() {
        pointerButton()?.let { actions.hold(it, false, lastX, lastY) }
        gesture = Gesture.IDLE
        pinchSpan = 0f
    }

    companion object {
        private const val LONG_PRESS_MILLIS = 350L
        private const val WHEEL_ZOOM_STEP = 0.15f
    }
}
