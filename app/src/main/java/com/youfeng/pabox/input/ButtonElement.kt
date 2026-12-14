package com.youfeng.pabox.input

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.youfeng.pabox.R
import kotlin.math.abs

/** A tappable binding that can act as a hold or a toggle. */
class ButtonElement(view: InputControlsView, description: ControlElementDescription) : ControlElement(view, description) {
    enum class Shape { RECT, CIRCLE }

    var shape = if ("CIRCLE".equals(description.shape, ignoreCase = true)) Shape.CIRCLE else Shape.RECT
    private var label = description.text.orEmpty()
    private val placementLabel by lazy { view.context.getString(R.string.steam_place_object) }
    private var icon = description.icon?.takeIf { it.isNotEmpty() }
    var text: String?
        get() = displayLabel()
        set(value) {
            val next = value.orEmpty()
            if (next == displayLabel()) return
            if (next != label) icon = null
            label = next
        }
    var isToggle = description.isToggle
        set(value) {
            reset()
            field = value
        }
    var binding = Binding.fromName(description.bindings?.firstOrNull(), Binding.MOUSE_LEFT)
        set(value) {
            reset()
            field = value
        }

    private var pointerId = -1
    private var holdEventTime = -1L
    private var holdUptime = -1L
    private val needsConfirmation get() = binding == Binding.END_ESCAPE_FIGHT
    private fun guardedTouch() = view.inEscapeMode &&
        (isEscapeAttack() || isEscapeInteraction() || binding == Binding.CYCLE_ESCAPE_TARGET || needsConfirmation)
    private val repeating = description.repeat
    private val repeatPress = object : Runnable {
        override fun run() {
            if (pointerId < 0 || !repeating) return
            if (view.inEscapeMode && isEscapeAttack() && !view.escapeAttackReady()) {
                repeats.postDelayed(this, 50)
                return
            }
            view.tapCursor(binding)
            repeats.postDelayed(this, 180)
        }
    }
    private var toggledOn = false
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val checkPaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = 0.23f
        }
    }
    private val rect = RectF()
    private val iconRect = RectF()

    private fun halfWidth(): Float = dp(if (shape == Shape.RECT) 60f else 46f) * scale
    private fun halfHeight(): Float = dp(if (shape == Shape.RECT) 33f else 46f) * scale

    override fun isPointOver(x: Float, y: Float): Boolean {
        val dx = x - centerX()
        val dy = y - centerY()
        val slop = dp(if (guardedTouch()) 4f else 12f)
        if (shape == Shape.CIRCLE) {
            val radius = halfWidth() + slop
            return dx * dx + dy * dy <= radius * radius
        }
        return abs(dx) <= halfWidth() + slop && abs(dy) <= halfHeight() + slop
    }

    override fun handleTouch(event: MotionEvent): Boolean {
        val index = event.actionIndex
        val id = event.getPointerId(index)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (pointerId >= 0 || !isPointOver(event.getX(index), event.getY(index))) return false
                pointerId = id
                if (needsConfirmation) {
                    holdEventTime = event.eventTime
                    holdUptime = SystemClock.uptimeMillis()
                } else view.maybeHaptic()
                if (needsConfirmation) {
                    view.postInvalidateOnAnimation()
                } else if (repeating) {
                    repeatPress.run()
                } else if (isToggle) {
                    toggledOn = !toggledOn
                    view.inject(binding, toggledOn)
                } else {
                    view.inject(binding, true)
                }
                view.invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (pointerId < 0) return false
                val pointer = event.findPointerIndex(pointerId)
                if (guardedTouch() && (pointer < 0 || !isPointOver(event.getX(pointer), event.getY(pointer)))) {
                    clearStalePointer()
                    view.invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val cancel = event.actionMasked == MotionEvent.ACTION_CANCEL
                if (!cancel && id != pointerId) return false
                val confirm = !cancel && needsConfirmation && holdEventTime >= 0 &&
                    event.eventTime - holdEventTime >= HOLD_CONFIRM_MILLIS && isPointOver(event.getX(index), event.getY(index))
                clearStalePointer()
                if (confirm) {
                    view.maybeHaptic()
                    view.inject(binding, true)
                }
                view.invalidate()
                return !cancel
            }
        }
        return false
    }

    override fun reset() {
        clearStalePointer()
        if (isToggle && toggledOn) {
            view.inject(binding, false)
            toggledOn = false
        }
    }

    /** Release a stale hold and keep an intentional toggle latch across gestures. */
    override fun clearStalePointer() {
        repeats.removeCallbacks(repeatPress)
        if (pointerId >= 0 && !isToggle && !repeating) view.inject(binding, false)
        pointerId = -1
        holdEventTime = -1L
        holdUptime = -1L
    }

    override fun draw(canvas: Canvas) {
        val label = displayLabel()
        val cx = centerX()
        val cy = centerY()
        val halfWidth = halfWidth()
        val halfHeight = halfHeight()
        val active = pointerId >= 0 || (isToggle && toggledOn)
        val fillAlpha = if (active) minOf(255, alpha + 60) else (alpha * 0.35f).toInt()
        fill.color = WHITE or (fillAlpha shl 24)
        stroke.color = if (highlighted) view.selectionColor else WHITE or (minOf(255, alpha + 40) shl 24)
        stroke.strokeWidth = dp(if (highlighted) 3f else 2f)

        if (shape == Shape.CIRCLE) {
            canvas.drawCircle(cx, cy, halfWidth, fill)
            canvas.drawCircle(cx, cy, halfWidth, stroke)
        } else {
            rect.set(cx - halfWidth, cy - halfHeight, cx + halfWidth, cy + halfHeight)
            val radius = dp(10f) * scale
            canvas.drawRoundRect(rect, radius, radius, fill)
            canvas.drawRoundRect(rect, radius, radius, stroke)
        }

        if (needsConfirmation && pointerId >= 0 && holdUptime >= 0) {
            val progress = ((SystemClock.uptimeMillis() - holdUptime).toFloat() / HOLD_CONFIRM_MILLIS).coerceIn(0f, 1f)
            stroke.color = 0xff80ccff.toInt()
            stroke.strokeWidth = dp(3f)
            rect.set(cx - halfWidth, cy - halfHeight, cx + halfWidth, cy + halfHeight)
            canvas.drawArc(rect, -90f, progress * 360f, false, stroke)
            if (progress < 1f) view.postInvalidateOnAnimation()
        }

        val bitmap = icon?.let { ControlIcons.get(view.context, it) }
        val labelAlpha = minOf(255, alpha + 75)
        if (bitmap != null) {
            iconPaint.alpha = labelAlpha
            val half = minOf(halfWidth, halfHeight) * 0.62f
            iconRect.set(cx - half, cy - half, cx + half, cy + half)
            canvas.drawBitmap(bitmap, null, iconRect, iconPaint)
        } else if (label.isEmpty() && binding == Binding.CONFIRM_PLACEMENT) {
            checkPaint.color = WHITE or (labelAlpha shl 24)
            val half = minOf(halfWidth, halfHeight) * 0.62f
            val state = canvas.save()
            canvas.translate(cx, cy)
            canvas.scale(half, half)
            canvas.drawPath(checkMark, checkPaint)
            canvas.restoreToCount(state)
        } else if (needsConfirmation && label.isNotEmpty()) {
            val actionLabel = if (this.label == "@escape_end_fight") view.escapeEndFightLabel() else label
            textPaint.color = WHITE or (labelAlpha shl 24)
            textPaint.textSize = dp(14f)
            val measured = textPaint.measureText(actionLabel)
            val maximum = halfWidth * 1.75f
            if (measured > maximum && measured > 0) textPaint.textSize *= maximum / measured
            canvas.drawText(actionLabel, cx, cy - dp(6f) - (textPaint.descent() + textPaint.ascent()) / 2, textPaint)
            textPaint.textSize = dp(11f)
            canvas.drawText(view.context.getString(R.string.escape_hold_hint), cx,
                cy + dp(13f) - (textPaint.descent() + textPaint.ascent()) / 2, textPaint)
        } else if (label.isNotEmpty()) {
            textPaint.color = WHITE or (labelAlpha shl 24)
            textPaint.textSize = minOf(halfHeight, halfWidth) * 0.7f
            val maximumWidth = halfWidth * if (shape == Shape.CIRCLE) 1.4f else 1.7f
            val labelWidth = textPaint.measureText(label)
            if (labelWidth > maximumWidth && labelWidth > 0) {
                textPaint.textSize *= maximumWidth / labelWidth
            }
            val baseline = cy - (textPaint.descent() + textPaint.ascent()) / 2f
            canvas.drawText(label, cx, baseline, textPaint)
        }
    }

    override fun describe() = baseDescribe(ControlElementDescription().also {
        it.type = "BUTTON"
        it.shape = shape.name
        it.text = label
        it.icon = icon
        it.isToggle = isToggle
        it.repeat = repeating
        it.bindings = arrayOf(binding.name)
    })

    internal fun isEscapeInteraction(): Boolean = label == "@escape_interact"
    internal fun isEscapeAttack(): Boolean = label == "@escape_attack"

    internal fun isRotationButton(): Boolean = binding == Binding.KEY_R && icon == "rotate_right"

    private fun displayLabel(): String = when (label) {
        "@escape_attack" -> view.context.getString(R.string.escape_attack)
        "@escape_floor" -> view.context.getString(R.string.escape_floor_pickup)
        "@escape_interact" -> view.escapeInteractionLabel()
        "@escape_cycle_target" -> view.context.getString(R.string.escape_cycle_target)
        "@escape_end_fight" -> view.context.getString(R.string.escape_hold_action, view.escapeEndFightLabel())
        else -> if (label.isEmpty() && binding == Binding.CONFIRM_PLACEMENT) placementLabel else label
    }

    override fun editorLabel(): String = "Button: " + displayLabel().ifEmpty { binding.label }

    companion object {
        private val repeats = Handler(Looper.getMainLooper())
        private const val WHITE = 0x00FFFFFF
        private const val HOLD_CONFIRM_MILLIS = 500L
        private val checkMark = Path().apply {
            moveTo(-0.72f, 0.02f)
            lineTo(-0.23f, 0.50f)
            lineTo(0.72f, -0.51f)
        }
    }
}
