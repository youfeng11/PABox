package com.youfeng.pabox.input

import android.graphics.Canvas
import android.view.MotionEvent

/** A drawable control with coordinates relative to the input overlay. */
abstract class ControlElement protected constructor(
    protected val view: InputControlsView,
    description: ControlElementDescription
) {
    protected var centerXRel = description.centerXRelative
    protected var centerYRel = description.centerYRelative
    var scale = description.scale.coerceIn(MIN_SCALE, MAX_SCALE)
        set(value) { field = value.coerceIn(MIN_SCALE, MAX_SCALE) }
    var alpha = description.alpha.coerceIn(0, 255)
        set(value) { field = value.coerceIn(0, 255) }
    var highlighted = false

    internal fun availableBindings() = Binding.entries.filter {
        it.availableFor(view.touchAdaptation, view.inEscapeMode, direction = this is WasdStickElement)
    }

    fun centerX(): Float = centerXRel * view.width
    fun centerY(): Float = centerYRel * view.height

    fun setCenterPx(x: Float, y: Float) {
        centerXRel = (x / maxOf(1, view.width)).coerceIn(0.02f, 0.98f)
        centerYRel = (y / maxOf(1, view.height)).coerceIn(0.02f, 0.98f)
    }

    fun moveCenterPx(dx: Float, dy: Float) = setCenterPx(centerX() + dx, centerY() + dy)

    protected fun dp(value: Float): Float = value * view.density()

    abstract fun draw(canvas: Canvas)
    abstract fun isPointOver(x: Float, y: Float): Boolean
    abstract fun handleTouch(event: MotionEvent): Boolean
    abstract fun reset()

    /** A fresh gesture can recover a hold whose final touch event never arrived. */
    open fun clearStalePointer() = reset()

    abstract fun describe(): ControlElementDescription
    abstract fun editorLabel(): String

    protected fun baseDescribe(description: ControlElementDescription): ControlElementDescription =
        description.apply {
            centerXRelative = centerXRel
            centerYRelative = centerYRel
            scale = this@ControlElement.scale
            alpha = this@ControlElement.alpha
        }

    companion object {
        const val MIN_TOUCH_RADIUS_DP = 24f
        const val MIN_SCALE = 0.5f
        const val MAX_SCALE = 2.0f
    }
}
