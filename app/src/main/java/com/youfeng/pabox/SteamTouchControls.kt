package com.youfeng.pabox

import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import com.youfeng.pabox.input.Binding
import java.util.EnumSet
import kotlin.math.abs

/** Handles gestures over the game image after the touch overlay has handled its own controls. */
class SteamTouchControls(private val view: View, private val actions: Actions) {
    interface Actions {
        fun dragPan(): Boolean
        fun hold(binding: Binding, pressed: Boolean, x: Float, y: Float)
        fun tap(binding: Binding, x: Float, y: Float)
        fun move(x: Float, y: Float)
        fun zoom(steps: Int, x: Float, y: Float)
        fun confirmRightClick()
    }

    private val panKeys = EnumSet.noneOf(Binding::class.java)
    private val density = view.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(view.context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var active = false
    private var moved = false
    private var multipleFingers = false
    private var rightClicked = false
    private var leftDragging = false
    private val releasePan = Runnable(::releasePanKeys)
    private val rightClick = Runnable {
        if (!active || moved || multipleFingers) return@Runnable
        rightClicked = true
        actions.tap(Binding.MOUSE_RIGHT, downX, downY)
        actions.confirmRightClick()
    }

    private val scaleDetector = ScaleGestureDetector(
        view.context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            private var zoom = 0f

            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                zoom = 0f
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                zoom += detector.scaleFactor - 1f
                val steps = (zoom / ZOOM_STEP).toInt()
                zoom -= steps * ZOOM_STEP
                if (steps != 0) actions.zoom(steps, detector.focusX, detector.focusY)
                return true
            }
        }
    ).apply {
        isQuickScaleEnabled = false
        isStylusScaleEnabled = false
    }

    fun onTouch(event: MotionEvent): Boolean {
        val action = event.actionMasked
        val x = event.x
        val y = event.y
        if (action == MotionEvent.ACTION_DOWN) {
            cancel()
            active = true
            downX = x
            downY = y
            lastX = x
            lastY = y
            view.postDelayed(rightClick, RIGHT_CLICK_MILLIS)
        } else if (!active) {
            return false
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            multipleFingers = true
            view.removeCallbacks(rightClick)
            releasePanKeys()
            endLeftDrag()
        }
        scaleDetector.onTouchEvent(event)
        when (action) {
            MotionEvent.ACTION_MOVE -> if (!multipleFingers && !rightClicked) moveFinger(x, y)
            MotionEvent.ACTION_UP -> {
                if (!multipleFingers && !moved && !rightClicked) {
                    actions.tap(Binding.MOUSE_LEFT, x, y)
                    view.performClick()
                }
                lastX = x
                lastY = y
                cancel()
            }
            MotionEvent.ACTION_CANCEL -> cancel()
        }
        return true
    }

    private fun moveFinger(x: Float, y: Float) {
        val dx = x - downX
        val dy = y - downY
        val deadZone = if (actions.dragPan()) 22 * density else touchSlop.toFloat()
        if (!moved && abs(dx) + abs(dy) <= deadZone) return
        moved = true
        view.removeCallbacks(rightClick)
        if (!actions.dragPan()) {
            if (!leftDragging) {
                actions.hold(Binding.MOUSE_LEFT, true, downX, downY)
                leftDragging = true
            }
            actions.move(x, y)
        } else {
            if (abs(x - lastX) + abs(y - lastY) <= 2 * density) return
            setPan(Binding.KEY_W, dy > deadZone)
            setPan(Binding.KEY_S, dy < -deadZone)
            setPan(Binding.KEY_A, dx > deadZone)
            setPan(Binding.KEY_D, dx < -deadZone)
            view.removeCallbacks(releasePan)
            view.postDelayed(releasePan, PAN_IDLE_MILLIS)
        }
        lastX = x
        lastY = y
    }

    private fun setPan(binding: Binding, held: Boolean) {
        val changed = if (held) panKeys.add(binding) else panKeys.remove(binding)
        if (changed) actions.hold(binding, held, downX, downY)
    }

    private fun releasePanKeys() {
        view.removeCallbacks(releasePan)
        for (binding in panKeys) actions.hold(binding, false, downX, downY)
        panKeys.clear()
    }

    private fun endLeftDrag() {
        if (leftDragging) actions.hold(Binding.MOUSE_LEFT, false, lastX, lastY)
        leftDragging = false
    }

    fun cancel() {
        view.removeCallbacks(rightClick)
        releasePanKeys()
        endLeftDrag()
        active = false
        moved = false
        multipleFingers = false
        rightClicked = false
    }

    companion object {
        private const val RIGHT_CLICK_MILLIS = 350L
        private const val PAN_IDLE_MILLIS = 90L
        private const val ZOOM_STEP = 0.15f
    }
}
