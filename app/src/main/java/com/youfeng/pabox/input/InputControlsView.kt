package com.youfeng.pabox.input

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import com.youfeng.pabox.R
import com.youfeng.pabox.gamepatch.GameTouchProtocol.AVATAR_ESCAPE
import com.youfeng.pabox.gamepatch.GameTouchProtocol.AVATAR_NONE
import kotlin.math.abs

/** Routes touch to the control layout and lets the editor select and position the same elements. */
class InputControlsView @JvmOverloads constructor(
    context: Context,
    private val renderScale: Float,
    instanceName: String? = null
) : View(context) {
    interface InputSink {
        fun move(x: Int, y: Int)
        fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int)
        fun tap(binding: Binding, x: Int, y: Int)
        fun toggleKeyboard()
        fun confirmPlacement()
        fun cancelPlacement() = Unit
        fun pickUpFloorItem() = Unit
        fun cycleEscapeTarget() = Unit
        fun endEscapeFight() = Unit
    }

    fun interface EditorListener {
        fun onElementSelected(element: ControlElement?)
    }

    val elements = mutableListOf<ControlElement>()
    internal val selectionColor = context.getColor(R.color.pabox_editor_selection)
    private val density = resources.displayMetrics.density
    private var inputSink: InputSink? = null
    private var outputWidth = 0
    private var outputHeight = 0
    private var gameLeft = 0
    private var gameTop = 0
    private var gameWidth = 0
    private var gameHeight = 0

    private var cursorX = -1f
    private var cursorY = -1f
    private var lastCursorMovement = 0L
    private var cursorVisible = false
    private val hideIdleCursor = Runnable(::hideCursorIfIdle)
    private var controlsHidden = false
    private var touchAdaptation = true
    private var showPlacementConfirm = false
    private var showRotation = false
    private var previewBounds = 0L
    private var previewConfirm = false
    private var previewRotate = false
    private var followConfirm = false
    private var followRotate = false
    private val buildActions = BuildActions(this) { action ->
        when (action) {
            BuildActions.Action.CONFIRM -> inputSink?.confirmPlacement()
            BuildActions.Action.CANCEL -> inputSink?.cancelPlacement()
            BuildActions.Action.ROTATE -> inputSink?.tap(Binding.KEY_R, -1, -1)
        }
    }
    private var avatarMode = AVATAR_NONE
    private var escapeContext: EscapeContext? = null
    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xff80ccff.toInt()
        strokeWidth = 2f * density
    }
    val inCharacterMode: Boolean get() = avatarMode != AVATAR_NONE
    val inEscapeMode: Boolean get() = avatarMode == AVATAR_ESCAPE
    internal val groupMapTouches get() = touchAdaptation && !inCharacterMode && !editMode

    private var editMode = false
    private var selectedElement: ControlElement? = null
    private var dragging: ControlElement? = null
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var editDownX = 0f
    private var editDownY = 0f
    private var editDownTime = 0L
    private var editMoved = false
    private var editorListener: EditorListener? = null
    private val ui = Handler(Looper.getMainLooper())

    private val cursorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = 0xFFFFFFFF.toInt()
        alpha = 150
    }
    private val cursorStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = 0xC0000000.toInt()
    }
    private val hapticEnabled: Boolean
    private val layouts = ControlLayoutRepository(context.assets, instanceName)

    init {
        isFocusable = false
        loadFromPrefsOrDefault()
        hapticEnabled = layouts.haptics
    }

    fun setInputSink(sink: InputSink?) {
        inputSink = sink
    }

    fun maybeHaptic() {
        if (!hapticEnabled) return
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                context.getSystemService(Vibrator::class.java)
            }
            if (vibrator == null || !vibrator.hasVibrator()) {
                hapticFallback()
                return
            }
            vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
        } catch (_: Throwable) {
            runCatching { hapticFallback() }
        }
    }

    private fun hapticFallback() = performHapticFeedback(
        HapticFeedbackConstants.VIRTUAL_KEY, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING
    )

    fun toggleControlsHidden() = setControlsHidden(!controlsHidden)

    fun setControlsHidden(hidden: Boolean) {
        if (controlsHidden == hidden) return
        controlsHidden = hidden
        layoutBuildActions()
        resetAll()
        invalidate()
    }

    private fun isControlsToggle(element: ControlElement): Boolean =
        element is ButtonElement && element.binding == Binding.TOGGLE_CONTROLS

    private fun isStick(element: ControlElement): Boolean =
        element is WasdStickElement || element is MouseStickElement

    private fun isRotationButton(element: ControlElement): Boolean =
        element is ButtonElement && element.isRotationButton()

    private fun isVisible(element: ControlElement): Boolean {
        if (controlsHidden && !isControlsToggle(element)) return false
        if (element is ButtonElement && element.binding == Binding.PICK_UP_FLOOR_ITEM) {
            return touchAdaptation && inEscapeMode && escapeContext?.canPickUpFloorItem == true
        }
        if (element is ButtonElement && element.binding == Binding.END_ESCAPE_FIGHT) {
            return touchAdaptation && inEscapeMode && escapeContext?.canEndFight == true
        }
        if (element is ButtonElement && element.binding == Binding.CYCLE_ESCAPE_TARGET) {
            return touchAdaptation && inEscapeMode && escapeContext?.hasAlternatives == true
        }
        if (isPlacementButton(element)) return touchAdaptation && showPlacementConfirm &&
            !(followConfirm && buildActions.visible)
        if (isRotationButton(element) && followRotate && buildActions.visible) return false
        if (touchAdaptation && inEscapeMode && element is ButtonElement) {
            escapeContext?.let { state ->
                if (element.isEscapeInteraction() && state.action == 0) return false
            }
        }
        return !touchAdaptation || ((inCharacterMode || !isStick(element)) &&
            (showRotation || !isRotationButton(element)))
    }

    internal fun isControlAt(x: Float, y: Float): Boolean =
        buildActions.hit(x, y) != null || elements.any { (editMode || isVisible(it)) && it.isPointOver(x, y) }

    private fun isPlacementButton(element: ControlElement): Boolean =
        element is ButtonElement && element.binding == Binding.CONFIRM_PLACEMENT

    fun hasPlacementButton(): Boolean = touchAdaptation && elements.any(::isPlacementButton)

    fun setRotationVisible(visible: Boolean) {
        if (showRotation == visible) return
        showRotation = visible
        if (!visible) elements.filter(::isRotationButton).forEach(ControlElement::reset)
        invalidate()
    }

    internal fun setEscapeFeedback(packed: Long) {
        val next = EscapeContext.decode(packed)
        if (escapeContext == next) return
        if (escapeContext?.action != next?.action && next?.action == 0) {
            elements.filterIsInstance<ButtonElement>().filter { it.isEscapeInteraction() }.forEach(ControlElement::reset)
        }
        if (escapeContext?.canPickUpFloorItem == true && next?.canPickUpFloorItem != true) {
            elements.filterIsInstance<ButtonElement>().filter { it.binding == Binding.PICK_UP_FLOOR_ITEM }
                .forEach(ControlElement::reset)
        }
        // A cooldown is temporary. Only loss of the last target or the escape session ends a hold.
        if ((next?.targetsExhausted == true && escapeContext?.targetsExhausted != true) ||
            (escapeContext != null && next == null)) {
            elements.filterIsInstance<ButtonElement>().filter { it.isEscapeAttack() }.forEach(ControlElement::reset)
        }
        if ((next?.canEndFight != true && escapeContext?.canEndFight == true) ||
            escapeContext?.willSurrender != next?.willSurrender) {
            elements.filterIsInstance<ButtonElement>().filter { it.binding == Binding.END_ESCAPE_FIGHT }
                .forEach(ControlElement::reset)
        }
        escapeContext = next
        invalidate()
    }

    internal fun escapeAttackReady() = escapeContext?.canAttack != false

    internal fun escapeEndFightLabel(): String =
        context.getString(if (escapeContext?.willSurrender == true) R.string.escape_surrender else R.string.escape_end_fight)

    internal fun escapeInteractionLabel(): String =
        context.getString(escapeContext?.actionLabel ?: R.string.escape_interact)


    fun setAvatarMode(mode: Int) {
        if (avatarMode == mode) return
        val wasEscape = inEscapeMode
        resetAll()
        avatarMode = mode
        previewBounds = 0L
        buildActions.hide()
        escapeContext = null
        if (touchAdaptation && wasEscape != inEscapeMode) loadFromPrefsOrDefault()
        invalidate()
    }

    fun setPlacementConfirmVisible(visible: Boolean) {
        if (showPlacementConfirm == visible) return
        showPlacementConfirm = visible
        if (!visible) elements.filter(::isPlacementButton).forEach(ControlElement::reset)
        invalidate()
    }

    internal fun setBuildPreview(bounds: Long, confirm: Boolean, rotate: Boolean) {
        previewBounds = bounds
        previewConfirm = confirm
        previewRotate = rotate
        layoutBuildActions()
        invalidate()
    }

    private fun layoutBuildActions() {
        if (previewBounds == 0L || !touchAdaptation || inCharacterMode || editMode || controlsHidden ||
            outputWidth <= 0 || outputHeight <= 0 || width == 0 || height == 0 || !hasPlacementButton()
        ) {
            buildActions.hide()
            return
        }
        val sx = gameWidth.toFloat() / outputWidth
        val sy = gameHeight.toFloat() / outputHeight
        buildActions.place(
            gameLeft + (previewBounds shr 48).toShort() * sx,
            gameTop + (previewBounds shr 32).toShort() * sy,
            gameLeft + (previewBounds shr 16).toShort() * sx,
            gameTop + previewBounds.toShort() * sy,
            followRotate && previewRotate, followConfirm, previewConfirm
        )
    }

    // The editor owns customized positions. Only the stock controls join the contextual row.
    private fun refreshBuildLayout() {
        val defaults = layouts.defaults(true, false)
        fun stock(match: (ControlElement) -> Boolean): Boolean {
            val item = elements.singleOrNull(match)?.describe() ?: return false
            val source = defaults.firstOrNull { it?.bindings?.firstOrNull() == item.bindings?.firstOrNull() } ?: return false
            return item.centerXRelative == source.centerXRelative && item.centerYRelative == source.centerYRelative &&
                item.scale == source.scale && item.alpha == source.alpha && item.shape == source.shape &&
                item.text.orEmpty() == source.text.orEmpty() && item.icon == source.icon && !item.isToggle
        }
        followConfirm = stock(::isPlacementButton)
        followRotate = stock(::isRotationButton)
        layoutBuildActions()
    }

    fun density(): Float = density

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        if (cursorX < 0f) {
            cursorX = width / 2f
            cursorY = height / 2f
        }
    }

    /** The game's position and size within the input overlay, in screen pixels. */
    fun setGameRect(left: Int, top: Int, width: Int, height: Int) {
        gameLeft = left
        gameTop = top
        gameWidth = width
        gameHeight = height
        if (cursorX < 0f && width > 0) {
            cursorX = left + width / 2f
            cursorY = top + height / 2f
        }
    }

    fun setGameRect(left: Int, top: Int, width: Int, height: Int, outputWidth: Int, outputHeight: Int) {
        setGameRect(left, top, width, height)
        this.outputWidth = outputWidth
        this.outputHeight = outputHeight
        layoutBuildActions()
    }

    private fun gameX(): Int = gameCoordinate(cursorX, gameLeft, gameWidth, outputWidth)
    private fun gameY(): Int = gameCoordinate(cursorY, gameTop, gameHeight, outputHeight)

    private fun gameCoordinate(cursor: Float, offset: Int, gameSize: Int, outputSize: Int): Int {
        if (gameSize > 0 && outputSize > 0) {
            return ((cursor - offset) * outputSize / gameSize).toInt().coerceIn(0, outputSize - 1)
        }
        if (gameSize <= 0) return (cursor * renderScale).toInt()
        val maximum = maxOf(1, Math.round(gameSize * renderScale)) - 1
        return Math.round((cursor - offset) * renderScale).coerceIn(0, maximum)
    }

    fun moveCursorBy(dx: Float, dy: Float) = moveCursorTo(cursorX + dx, cursorY + dy)

    fun moveCursorTo(x: Float, y: Float, showCursor: Boolean = true) {
        if (!showCursor) hideCursor()
        val minX = if (gameWidth > 0) gameLeft else 0
        val maxX = if (gameWidth > 0) gameLeft + gameWidth - 1 else width - 1
        val minY = if (gameHeight > 0) gameTop else 0
        val maxY = if (gameHeight > 0) gameTop + gameHeight - 1 else height - 1
        val nextX = maxOf(minX.toFloat(), minOf(maxX.toFloat(), x))
        val nextY = maxOf(minY.toFloat(), minOf(maxY.toFloat(), y))
        if (nextX != cursorX || nextY != cursorY) {
            cursorX = nextX
            cursorY = nextY
            if (showCursor) revealCursor()
        }
        inputSink?.move(gameX(), gameY())
    }

    internal fun revealCursor() {
        lastCursorMovement = SystemClock.uptimeMillis()
        if (!cursorVisible) {
            cursorVisible = true
            postDelayed(hideIdleCursor, CURSOR_IDLE_MILLIS)
        }
        invalidate()
    }

    private fun hideCursorIfIdle() {
        val remaining = CURSOR_IDLE_MILLIS - (SystemClock.uptimeMillis() - lastCursorMovement)
        if (remaining > 0) {
            postDelayed(hideIdleCursor, remaining)
        } else {
            hideCursor()
        }
    }

    internal fun hideCursor() {
        if (!cursorVisible) return
        removeCallbacks(hideIdleCursor)
        cursorVisible = false
        invalidate()
    }

    override fun onDetachedFromWindow() {
        resetAll()
        removeCallbacks(hideIdleCursor)
        cursorVisible = false
        super.onDetachedFromWindow()
    }

    fun inject(binding: Binding?, pressed: Boolean) {
        if (binding == null) return
        if (binding.kind == Binding.Kind.SPECIAL) {
            if (pressed) {
                when (binding) {
                    Binding.TOGGLE_CONTROLS -> toggleControlsHidden()
                    Binding.TOGGLE_KEYBOARD -> inputSink?.toggleKeyboard()
                    Binding.CONFIRM_PLACEMENT -> inputSink?.confirmPlacement()
                    Binding.PICK_UP_FLOOR_ITEM -> if (inEscapeMode && escapeContext?.canPickUpFloorItem == true) {
                        inputSink?.pickUpFloorItem()
                    }
                    Binding.CYCLE_ESCAPE_TARGET -> inputSink?.cycleEscapeTarget()
                    Binding.END_ESCAPE_FIGHT -> {
                        resetAll()
                        inputSink?.endEscapeFight()
                    }
                    else -> Unit
                }
            }
            return
        }
        inputSink?.binding(binding, pressed, gameX(), gameY())
    }

    fun tapCursor(binding: Binding) {
        val sink = inputSink
        if (sink != null && binding.kind != Binding.Kind.SPECIAL) {
            sink.tap(binding, gameX(), gameY())
            return
        }
        inject(binding, true)
        ui.postDelayed({ inject(binding, false) }, 50)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (editMode) {
            handleEditTouch(event)
            return true
        }
        val action = event.actionMasked
        val down = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN
        if (action == MotionEvent.ACTION_DOWN) elements.forEach(ControlElement::clearStalePointer)
        if (buildActions.touch(event)) return true
        var consumed = false
        for (element in elements) {
            if (!isVisible(element)) continue
            if (element.handleTouch(event)) {
                consumed = true
                if (down) break
            }
        }
        return consumed
    }

    fun resetAll() {
        buildActions.reset()
        elements.forEach(ControlElement::reset)
    }

    override fun onDraw(canvas: Canvas) {
        for (element in elements) {
            if (!editMode && !isVisible(element)) continue
            element.draw(canvas)
        }
        if (!editMode && touchAdaptation && inEscapeMode) {
            escapeContext?.takeIf { it.hasTarget && it.hasPoint }?.let { target ->
                if (outputWidth > 0 && outputHeight > 0) {
                    val x = gameLeft + target.x * gameWidth.toFloat() / outputWidth
                    val y = gameTop + target.y * gameHeight.toFloat() / outputHeight
                    canvas.drawCircle(x, y, 14 * density, targetPaint)
                    canvas.drawLine(x - 19 * density, y, x - 10 * density, y, targetPaint)
                    canvas.drawLine(x + 10 * density, y, x + 19 * density, y, targetPaint)
                    canvas.drawLine(x, y - 19 * density, x, y - 10 * density, targetPaint)
                    canvas.drawLine(x, y + 10 * density, x, y + 19 * density, targetPaint)
                }
            }
        }
        buildActions.draw(canvas)
        if (!editMode && cursorVisible) drawCursor(canvas)
    }

    private fun drawCursor(canvas: Canvas) {
        val width = 17 * density / 1.5f
        val height = 25 * density / 1.5f
        val path = Path().apply {
            moveTo(cursorX, cursorY)
            lineTo(cursorX + width, cursorY + height * 0.85f)
            lineTo(cursorX + width * 0.55f, cursorY + height - width * 0.28f)
            lineTo(cursorX + width * 0.15f, cursorY + height)
            close()
        }
        canvas.drawPath(path, cursorStroke)
        canvas.drawPath(path, cursorFill)
    }

    fun applyAlphaToAll(alpha: Int) {
        elements.forEach { it.alpha = alpha }
        invalidate()
    }

    fun setEditMode(edit: Boolean, listener: EditorListener?) {
        editMode = edit
        refreshBuildLayout()
        editorListener = listener
        if (edit) {
            resetAll()
        } else {
            selectedElement = null
            dragging = null
        }
        invalidate()
    }

    fun isEditMode(): Boolean = editMode

    private fun handleEditTouch(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = event.x
                val y = event.y
                lastTouchX = x
                lastTouchY = y
                editDownX = x
                editDownY = y
                editDownTime = System.currentTimeMillis()
                editMoved = false
                val hit = elements.asReversed().firstOrNull { it.isPointOver(x, y) }
                highlightSelection(hit)
                if (hit == null) editorListener?.onElementSelected(null)
                dragging = hit
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> dragging?.let { element ->
                val x = event.x
                val y = event.y
                if (abs(x - editDownX) + abs(y - editDownY) > 10 * density) editMoved = true
                element.moveCenterPx(x - lastTouchX, y - lastTouchY)
                lastTouchX = x
                lastTouchY = y
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val selected = selectedElement
                if (dragging != null && !editMoved && selected != null &&
                    System.currentTimeMillis() - editDownTime >= EDIT_PANEL_TAP_MS
                ) editorListener?.onElementSelected(selected)
                dragging = null
            }
            MotionEvent.ACTION_CANCEL -> dragging = null
        }
    }

    private fun highlightSelection(element: ControlElement?) {
        selectedElement?.highlighted = false
        selectedElement = element
        element?.highlighted = true
    }

    private fun select(element: ControlElement?) {
        highlightSelection(element)
        editorListener?.onElementSelected(element)
        invalidate()
    }

    fun addElement(description: ControlElementDescription?) {
        val element = create(description) ?: return
        elements.add(element)
        select(element)
        invalidate()
    }

    fun removeSelected() {
        val element = selectedElement ?: return
        element.reset()
        elements.remove(element)
        select(null)
        invalidate()
    }

    private fun create(description: ControlElementDescription?): ControlElement? {
        val type = description?.type ?: return null
        return when (type) {
            "BUTTON" -> ButtonElement(this, description)
            "MOUSE_STICK" -> MouseStickElement(this, description)
            "WASD_STICK" -> WasdStickElement(this, description)
            else -> {
                Log.w(TAG, "unknown element type: $type")
                null
            }
        }
    }

    private fun applyDescriptions(descriptions: List<ControlElementDescription?>) {
        resetAll()
        elements.clear()
        descriptions.mapNotNullTo(elements, ::create)
        refreshBuildLayout()
        select(null)
        invalidate()
    }

    fun loadFromPrefsOrDefault() {
        touchAdaptation = layouts.touchEnabled
        applyDescriptions(layouts.load(touchAdaptation, inEscapeMode))
    }

    fun loadDefault() = applyDescriptions(layouts.defaults(touchAdaptation, inEscapeMode))

    fun toJson(): String = layouts.encode(elements.map(ControlElement::describe))

    fun saveToPrefs() = layouts.save(touchAdaptation, inEscapeMode, toJson())

    companion object {
        private const val TAG = "PABox/Controls"
        private const val CURSOR_IDLE_MILLIS = 3000L
        private const val EDIT_PANEL_TAP_MS = 350L
    }
}
