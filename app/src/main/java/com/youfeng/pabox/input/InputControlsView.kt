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
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.youfeng.pabox.InstanceSettings
import com.youfeng.pabox.LauncherPreferences
import com.youfeng.pabox.R
import com.youfeng.pabox.EscapeContext
import com.youfeng.pabox.gamepatch.GameTouchProtocol.AVATAR_NONE
import com.youfeng.pabox.gamepatch.GameTouchProtocol.AVATAR_ESCAPE
import com.youfeng.pabox.gamepatch.GameTouchProtocol.AVATAR_WARDEN
import kotlin.math.abs

/** Routes touch to the control layout and lets the editor select and position the same elements. */
class InputControlsView @JvmOverloads constructor(
    context: Context,
    private val renderScale: Float,
    private val instanceName: String? = null
) : View(context) {
    interface InputSink {
        fun move(x: Int, y: Int)
        fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int)
        fun tap(binding: Binding, x: Int, y: Int)
        fun toggleKeyboard()
        fun confirmPlacement()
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
    private var avatarMode = AVATAR_NONE
    private var escapeContext: EscapeContext? = null
    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xff80ccff.toInt()
        strokeWidth = 2f * density
    }
    val inCharacterMode: Boolean get() = avatarMode != AVATAR_NONE
    val inEscapeMode: Boolean get() = avatarMode == AVATAR_ESCAPE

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
    private val classicLayout by lazy { readLayout(CLASSIC_ASSET) }
    private val defaultLayout by lazy { readLayout(DEFAULT_ASSET) }
    private val escapeLayout by lazy { readLayout(ESCAPE_ASSET) }

    init {
        isFocusable = false
        loadFromPrefsOrDefault()
        hapticEnabled = if (instanceName != null) {
            InstanceSettings(instanceName).isHapticFeedback()
        } else {
            LauncherPreferences.getSingleton()?.isHapticFeedback() == true
        }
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
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator?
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
        if (element is ButtonElement && element.binding == Binding.END_ESCAPE_FIGHT) {
            return touchAdaptation && inEscapeMode && escapeContext?.canEndFight == true
        }
        if (element is ButtonElement && element.binding == Binding.CYCLE_ESCAPE_TARGET) {
            return touchAdaptation && inEscapeMode && escapeContext?.hasAlternatives == true
        }
        if (isPlacementButton(element)) return touchAdaptation && showPlacementConfirm
        if (touchAdaptation && inEscapeMode && element is ButtonElement) {
            escapeContext?.let { state ->
                if (element.isEscapeInteraction() && state.action == 0) return false
                if (element.isEscapeAttack() && !state.canAttack) return false
            }
        }
        return !touchAdaptation || ((inCharacterMode || !isStick(element)) &&
            (showRotation || !isRotationButton(element)))
    }

    internal fun isControlAt(x: Float, y: Float): Boolean =
        elements.any { (editMode || isVisible(it)) && it.isPointOver(x, y) }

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
        if (escapeContext?.canAttack != next?.canAttack && next?.canAttack == false) {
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

    internal fun escapeEndFightLabel(): String =
        context.getString(if (escapeContext?.willSurrender == true) R.string.escape_surrender else R.string.escape_end_fight)

    internal fun escapeInteractionLabel(): String =
        context.getString(escapeContext?.actionLabel ?: R.string.escape_interact)

    fun setCharacterMode(active: Boolean) = setAvatarMode(if (active) AVATAR_WARDEN else AVATAR_NONE)

    fun setAvatarMode(mode: Int) {
        if (avatarMode == mode) return
        val wasEscape = inEscapeMode
        resetAll()
        avatarMode = mode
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

    fun resetAll() = elements.forEach(ControlElement::reset)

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
    fun getSelected(): ControlElement? = selectedElement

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
        select(null)
        invalidate()
    }

    private fun parse(json: String): List<ControlElementDescription?>? = try {
        GSON.fromJson(json, LAYOUT_TYPE)
    } catch (error: Exception) {
        Log.w(TAG, "parse layout failed: ${error.message}")
        null
    }

    fun loadFromPrefsOrDefault() {
        val instance = instanceName?.let(::InstanceSettings)
        touchAdaptation = instance?.usesTouchAdaptation() ?: true
        if (touchAdaptation && inEscapeMode) {
            val saved = (instance?.getEscapeControlsJson()
                ?: LauncherPreferences.getSingleton()?.getEscapeControlsJson())?.let(::parse)
            val version = instance?.getEscapeControlsVersion()
                ?: LauncherPreferences.getSingleton()?.getEscapeControlsVersion() ?: 1
            val additions = if (saved != null) escapeLayout.filter { description ->
                val binding = description?.bindings?.firstOrNull()
                val required = (version < 2 && binding == Binding.CYCLE_ESCAPE_TARGET.name) ||
                    (version < 3 && binding == Binding.END_ESCAPE_FIGHT.name)
                required && saved.none { it?.bindings?.firstOrNull() == binding }
            } else emptyList()
            if (saved != null && version < 3) {
                saved.filterNotNull().filter { it.type == "WASD_STICK" &&
                    it.bindings?.toList() == listOf("KEY_W", "KEY_D", "KEY_S", "KEY_A") }
                    .forEach { it.sprint = true }
            }
            applyDescriptions(if (saved != null) saved + additions else escapeLayout)
            if (saved != null && version < 3) saveToPrefs()
            return
        }
        if (!touchAdaptation) {
            val saved = instance?.getClassicControlsJson()?.let(::parse)
            applyDescriptions(saved?.also(::addDefaultIcons) ?: classicLayout)
            return
        }
        val launcher = LauncherPreferences.getSingleton()
        val saved = (instance?.getControlsJson() ?: launcher?.getControlsJson())?.let(::parse)
        if (saved == null) {
            loadDefault()
            return
        }

        addDefaultIcons(saved)
        val version = instance?.getControlsLayoutVersion() ?: launcher?.getControlsLayoutVersion() ?: 1
        if (version >= LauncherPreferences.CONTROLS_LAYOUT_VERSION) {
            applyDescriptions(saved)
        } else if (GSON.toJson(saved) == GSON.toJson(classicLayout)) {
            loadDefault()
        } else {
            val place = Binding.CONFIRM_PLACEMENT.name
            val defaultPlacement = defaultLayout.find { it?.bindings?.firstOrNull() == place }
            val needsPlacement = saved.none { it?.bindings?.firstOrNull() == place }
            applyDescriptions(if (needsPlacement && defaultPlacement != null) saved + defaultPlacement else saved)
        }
    }

    /** Restore icons to older layouts when both the original button label and binding still match. */
    private fun addDefaultIcons(descriptions: List<ControlElementDescription?>) {
        val icons = mutableMapOf<String, String>()
        for (description in classicLayout) {
            val key = description?.let(::buttonIconKey) ?: continue
            val icon = description.icon ?: continue
            icons[key] = icon
        }
        for (description in descriptions) {
            if (description == null || description.icon != null) continue
            val key = buttonIconKey(description) ?: continue
            description.icon = icons[key]
        }
    }

    private fun buttonIconKey(description: ControlElementDescription): String? {
        val label = description.text ?: return null
        val bindings = description.bindings ?: return null
        if (description.type != "BUTTON" || bindings.isEmpty()) return null
        return "$label|${bindings[0]}"
    }

    fun loadDefault() = applyDescriptions(when {
        !touchAdaptation -> classicLayout
        inEscapeMode -> escapeLayout
        else -> defaultLayout
    })

    private fun readLayout(asset: String): List<ControlElementDescription?> = try {
        context.assets.open(asset).bufferedReader().use { input ->
            parse(input.readText()).orEmpty()
        }
    } catch (error: Exception) {
        Log.e(TAG, "control layout asset read failed: ${error.message}")
        emptyList()
    }

    fun toJson(): String = GSON.toJson(elements.map(ControlElement::describe))

    fun saveToPrefs() {
        if (touchAdaptation && inEscapeMode) {
            if (instanceName != null) InstanceSettings(instanceName).setEscapeControlsJson(toJson())
            else LauncherPreferences.getSingleton()?.setEscapeControlsJson(toJson())
            return
        }
        if (instanceName != null) {
            val settings = InstanceSettings(instanceName)
            if (touchAdaptation) settings.setControlsJson(toJson())
            else settings.setClassicControlsJson(toJson())
        } else {
            LauncherPreferences.getSingleton()?.setControlsJson(toJson())
        }
    }

    companion object {
        private const val DEFAULT_ASSET = "default_controls.json"
        private const val ESCAPE_ASSET = "escape_controls.json"
        private const val CLASSIC_ASSET = "classic_controls.json"
        private const val TAG = "PriDroid/Controls"
        private const val CURSOR_IDLE_MILLIS = 3000L
        private const val EDIT_PANEL_TAP_MS = 350L
        private val GSON = Gson()
        private val LAYOUT_TYPE = object : TypeToken<ArrayList<ControlElementDescription?>>() {}.type
    }
}
