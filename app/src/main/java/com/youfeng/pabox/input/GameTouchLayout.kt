package com.youfeng.pabox.input

import android.content.Context
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout

/** Keeps each finger with the controls or game surface that it initially touched. */
class GameTouchLayout(context: Context) : FrameLayout(context) {
    private var controls: InputControlsView? = null
    private var surface: View? = null
    private var enabled: () -> Boolean = { false }
    private var controlPointers = 0
    private var surfacePointers = 0
    private var controlDown = 0L
    private var surfaceDown = 0L
    private var previous: MotionEvent? = null

    fun routeControls(controls: InputControlsView, surface: View, enabled: () -> Boolean) {
        this.controls = controls
        this.surface = surface
        this.enabled = enabled
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // A pinch can land on the newly shown confirmation row. Keep both fingers on the
        // original target until release, except in character, classic and editor layouts.
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            isMotionEventSplittingEnabled = controls?.groupMapTouches != true
        }
        if (!enabled() || !event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)) {
            cancelRoutes()
            return super.dispatchTouchEvent(event)
        }
        val overlay = controls ?: return super.dispatchTouchEvent(event)
        val game = surface ?: return super.dispatchTouchEvent(event)
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_DOWN) cancelRoutes()
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val index = event.actionIndex
            val bit = 1 shl event.getPointerId(index)
            if (overlay.isControlAt(event.getX(index) - overlay.left, event.getY(index) - overlay.top)) {
                if (controlPointers == 0) controlDown = event.eventTime
                controlPointers = controlPointers or bit
            } else {
                if (surfacePointers == 0) surfaceDown = event.eventTime
                surfacePointers = surfacePointers or bit
            }
        }
        dispatchTo(overlay, event, controlPointers, controlDown)
        dispatchTo(game, event, surfacePointers, surfaceDown)
        previous?.recycle()
        previous = MotionEvent.obtain(event)
        if (action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_UP) {
            val bit = (1 shl event.getPointerId(event.actionIndex)).inv()
            controlPointers = controlPointers and bit
            surfacePointers = surfacePointers and bit
        }
        if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) clearRoutes()
        return true
    }

    private fun dispatchTo(target: View, event: MotionEvent, mask: Int, downTime: Long) {
        val indices = (0 until event.pointerCount).filter { mask and (1 shl event.getPointerId(it)) != 0 }
        if (indices.isEmpty()) return
        val properties = indices.map { index -> MotionEvent.PointerProperties().also {
            event.getPointerProperties(index, it)
        } }.toTypedArray()
        val coordinates = indices.map { index -> MotionEvent.PointerCoords().also {
            event.getPointerCoords(index, it)
            it.x -= target.left
            it.y -= target.top
        } }.toTypedArray()
        val changed = indices.indexOf(event.actionIndex)
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_DOWN -> when {
                changed < 0 -> MotionEvent.ACTION_MOVE
                indices.size == 1 -> MotionEvent.ACTION_DOWN
                else -> MotionEvent.ACTION_POINTER_DOWN or (changed shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> when {
                changed < 0 -> MotionEvent.ACTION_MOVE
                indices.size == 1 -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_POINTER_UP or (changed shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            }
            else -> event.actionMasked
        }
        val split = MotionEvent.obtain(downTime, event.eventTime, action, indices.size, properties, coordinates,
            event.metaState, event.buttonState, event.xPrecision, event.yPrecision, event.deviceId,
            event.edgeFlags, event.source, event.flags)
        try { target.dispatchTouchEvent(split) } finally { split.recycle() }
    }

    fun cancelTouches() = cancelRoutes()

    private fun clearRoutes() {
        controlPointers = 0
        surfacePointers = 0
        previous?.recycle()
        previous = null
    }

    private fun cancelRoutes() {
        previous?.let { event ->
            val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
            try {
                controls?.let { dispatchTo(it, cancel, controlPointers, controlDown) }
                surface?.let { dispatchTo(it, cancel, surfacePointers, surfaceDown) }
            } finally { cancel.recycle() }
        }
        clearRoutes()
    }

    override fun onDetachedFromWindow() {
        cancelRoutes()
        super.onDetachedFromWindow()
    }
}
