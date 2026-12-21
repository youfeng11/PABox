package com.youfeng.pabox.ui.desktop

import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RectF
import android.text.InputType
import android.util.Size
import android.view.GestureDetector
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.gamepatch.GameTouchProtocol
import com.youfeng.pabox.gamepatch.GameTouchProtocol.CANCEL_DRAG
import com.youfeng.pabox.gamepatch.GameTouchProtocol.DRAG_BUILD
import com.youfeng.pabox.gamepatch.GameTouchProtocol.DRAG_CAMERA
import com.youfeng.pabox.gamepatch.GameTouchProtocol.DRAG_ESCAPE
import com.youfeng.pabox.gamepatch.GameTouchProtocol.DRAG_HELD
import com.youfeng.pabox.gamepatch.GameTouchProtocol.MENU_FLING
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_ARMED
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_PREVIEW
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_TAP
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_TOOLBAR
import com.youfeng.pabox.gamepatch.GameTouchProtocol.TOUCH_PAN_SUBPIXELS
import com.youfeng.pabox.gamepatch.GameTouchProtocol.TOUCH_STOP
import com.youfeng.pabox.gamepatch.GameTouchProtocol.TOUCH_ZOOM_LOG_UNITS
import com.youfeng.pabox.input.Binding
import com.youfeng.pabox.input.ClassicSteamTouchControls
import com.youfeng.pabox.input.InputControlsView
import com.youfeng.pabox.input.SteamTouchControls
import com.youfeng.pabox.steam.session.DesktopSessionWorker
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.StateFlow

/** One input controller per surface. It never owns the desktop process or a ViewModel. */
internal class DesktopInput(
    context: Context,
    private val worker: DesktopSessionWorker,
    private val controlOverlay: InputControlsView,
    private val clientOutput: TextureView,
    private val ui: StateFlow<DesktopUiState>,
    private val settings: StateFlow<GameSettings>,
    private val openTouchToolsMenu: () -> Unit,
    onToggleKeyboard: () -> Unit,
) {
    val view: View = InputSurface(context)
    val bindings = DesktopBindings(worker, controlOverlay, settings, onToggleKeyboard, ::cancelInput)
    private val gameVisible get() = ui.value.gameVisible
    private val touchAdaptation get() = settings.value.touchAdaptation
    private val bounds = RectF()
    private val area = BuildAreaOverlay(controlOverlay)
    private val clientTransform = Matrix()
    // Input and overlays use X11 geometry even when no desktop pixels are captured.
    var sourceSize: Size? = null
    private var workshopScroll = 0f
    private var mouseButtons = 0
    private val scrollStep = 24 * context.resources.displayMetrics.density
    private val workshopTouch = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(event: MotionEvent): Boolean {
            workshopScroll = 0f
            return true
        }

        override fun onSingleTapUp(event: MotionEvent): Boolean {
            bindings.tapBinding(Binding.MOUSE_LEFT, gameX(event.x), gameY(event.y))
            return view.performClick()
        }

        override fun onScroll(start: MotionEvent?, end: MotionEvent, dx: Float, dy: Float): Boolean {
            workshopScroll += dy
            val steps = (workshopScroll / scrollStep).toInt()
            if (steps != 0) {
                scrollAt(-steps, end.x, end.y)
                workshopScroll -= steps * scrollStep
            }
            return true
        }
    }).apply { setIsLongpressEnabled(false) }

    private val touchActions = object : SteamTouchControls.Actions {
        override fun canSelectTargets(): Boolean =
            controlOverlay.inEscapeMode && worker.escapeState() != null
        private fun targetRadius(): Int =
            (gameX(bounds.left + 24 * view.resources.displayMetrics.density) - gameX(bounds.left)).coerceIn(1, 255)
        override fun selectTarget(x: Float, y: Float, context: Boolean): Boolean {
            if (!controlOverlay.inEscapeMode) return false
            val state = worker.escapeState() ?: return false
            state.queueEscapeTarget(gameX(x), gameY(y), targetRadius(), context)
            return true
        }
        override fun dragTarget(gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float) {
            queueGameDrag(gesture, x, y, endX, endY, dx, dy, DRAG_ESCAPE or (targetRadius() shl 8))
        }
        override fun inCharacterMode(): Boolean = controlOverlay.inCharacterMode
        override fun canPanDirectly(): Boolean = worker.panState() != null
        override fun managingStaff() = worker.panState()?.mapTool == GameTouchProtocol.MAP_MANAGEMENT
        override fun placementActive(): Boolean =
            worker.placementState(PLACE_ARMED) != null

        override fun drag(gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float, held: Boolean) {
            val flags = when {
                held || worker.panState()?.selectingArea == true &&
                    worker.placementState(PLACE_PREVIEW) == null -> DRAG_BUILD or DRAG_HELD
                else -> DRAG_BUILD
            }
            queueGameDrag(gesture, x, y, endX, endY, dx, dy, flags)
        }

        override fun pan(dx: Float, dy: Float) = queueGameDrag(0, 0f, 0f, 0f, 0f, dx, dy, DRAG_CAMERA)

        override fun hold(binding: Binding, pressed: Boolean, x: Float, y: Float) =
            bindings.holdBinding(binding, pressed, gameX(x), gameY(y))

        override fun tap(binding: Binding, x: Float, y: Float) {
            if (controlOverlay.inEscapeMode) controlOverlay.moveCursorTo(x, y, showCursor = false)
            val tapX = gameX(x)
            val tapY = gameY(y)
            if (strokeButton() != null || !touchAdaptation || binding != Binding.MOUSE_LEFT ||
                !bindings.requestPlacement(PLACE_TAP, PLACE_TOOLBAR, tapX, tapY)
            ) {
                bindings.tapBinding(binding, tapX, tapY)
            }
        }
        override fun move(x: Float, y: Float) = controlOverlay.moveCursorTo(x, y, showCursor = false)
        override fun zoom(scale: Float, x: Float, y: Float): Boolean {
            val state = worker.zoomState() ?: return false
            val logScale = (ln(scale) * TOUCH_ZOOM_LOG_UNITS).roundToInt()
            if (logScale != 0) state.queueZoom(logScale, gameX(x), gameY(y))
            return true
        }

        override fun scroll(steps: Int, x: Float, y: Float) = scrollAt(steps, x, y)
        override fun openTouchTools() {
            if (ui.value.mapAvailable) openTouchToolsMenu()
        }
        override fun strokeButton(): Binding? = when (ui.value.mapTool) {
            MapTool.Draw -> Binding.MOUSE_LEFT
            MapTool.Erase -> Binding.MOUSE_RIGHT
            else -> null
        }
        override fun inspecting() = ui.value.mapTool == MapTool.Inspect
        override fun buildHoldReady() = controlOverlay.maybeHaptic()
        override fun stopScroll() {
            worker.panState()?.queueDrag(0, 0, 0, 0, 0, 0, 0, TOUCH_STOP)
        }
        override fun cancelDrag(gesture: Int) {
            worker.panState()?.queueDrag(gesture, 0, 0, 0, 0, 0, 0, CANCEL_DRAG)
        }
        override fun flingMenu(gesture: Int, x: Float, y: Float, velocity: Float) =
            queueGameDrag(gesture, x, y, x, y, 0f, velocity, MENU_FLING)
        override fun confirmRightClick() = controlOverlay.maybeHaptic()
    }
    private val touchControls = SteamTouchControls(view, touchActions)
    private val classicTouchControls = ClassicSteamTouchControls(view, touchActions) { settings.value.dragPan }

    init {
        controlOverlay.setInputSink(bindings)
        view.isFocusable = true
        view.isFocusableInTouchMode = true
    }

    fun cancelInput() {
        touchControls.cancel()
        classicTouchControls.cancel()
        for (index in MOUSE_MASKS.indices) {
            if (mouseButtons and MOUSE_MASKS[index] != 0) {
                bindings.holdBinding(MOUSE_BINDINGS[index], false, -1, -1)
            }
        }
        mouseButtons = 0
    }

    fun refreshBuildArea() {
        val preview = if (touchAdaptation) worker.placementState(PLACE_PREVIEW) else null
        if (area.update(preview)) view.invalidate()
    }

    private fun gameX(x: Float): Int {
        val current = sourceSize ?: return 0
        if (bounds.isEmpty) return 0
        return ((x - bounds.left) * current.width / bounds.width()).toInt().coerceIn(0, current.width - 1)
    }

    private fun gameY(y: Float): Int {
        val current = sourceSize ?: return 0
        if (bounds.isEmpty) return 0
        return ((y - bounds.top) * current.height / bounds.height()).toInt().coerceIn(0, current.height - 1)
    }

    private fun queueGameDrag(
        gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float, flags: Int,
    ) {
        val state = worker.panState() ?: return
        val current = sourceSize ?: return
        if (bounds.isEmpty) return
        val horizontal = (dx * current.width / bounds.width() * TOUCH_PAN_SUBPIXELS).roundToInt()
        val vertical = (dy * current.height / bounds.height() * TOUCH_PAN_SUBPIXELS).roundToInt()
        if (horizontal != 0 || vertical != 0) {
            state.queueDrag(gesture, gameX(x), gameY(y), gameX(endX), gameY(endY), horizontal, vertical, flags)
        }
    }

    private fun scrollAt(steps: Int, x: Float, y: Float) {
        val gameX = gameX(x)
        val gameY = gameY(y)
        worker.submit { it.scroll(steps, gameX, gameY) }
    }

    private fun updateMouse(event: MotionEvent) {
        worker.escapeState()?.clearEscapeTarget()
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_HOVER_EXIT) return
        val cancelled = action == MotionEvent.ACTION_CANCEL
        val x = gameX(event.x)
        val y = gameY(event.y)
        val buttons = if (cancelled) 0 else event.buttonState
        val changed = mouseButtons xor buttons
        if (!cancelled) {
            if (gameVisible) controlOverlay.moveCursorTo(event.x, event.y) else bindings.movePointer(x, y)
        }
        for (index in MOUSE_MASKS.indices) {
            val mask = MOUSE_MASKS[index]
            if (changed and mask != 0) bindings.holdBinding(MOUSE_BINDINGS[index], buttons and mask != 0, x, y)
        }
        mouseButtons = buttons
    }

    private inner class InputSurface(context: Context) : View(context) {
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val current = sourceSize ?: return
            val scale = minOf(width.toFloat() / current.width, height.toFloat() / current.height)
            var frameWidth = current.width * scale
            var frameHeight = current.height * scale
            // The GPU surface fills its viewport even when the cutout setting changes mid-game.
            // Match its bounds for input and placement previews. X11 only needs rounding correction.
            val fillSurface = gameVisible && worker.gpuFrameVisible
            if (fillSurface || width - frameWidth <= 2f) frameWidth = width.toFloat()
            if (fillSurface || height - frameHeight <= 2f) frameHeight = height.toFloat()
            val x = (width - frameWidth) / 2f
            val y = (height - frameHeight) / 2f
            if (bounds.left != x || bounds.top != y || bounds.right != x + frameWidth ||
                bounds.bottom != y + frameHeight
            ) {
                bounds.set(x, y, x + frameWidth, y + frameHeight)
                clientTransform.setScale(frameWidth / width, frameHeight / height)
                clientTransform.postTranslate(x, y)
                clientOutput.setTransform(clientTransform)
                controlOverlay.setGameRect(
                    Math.round(x), Math.round(y), Math.round(frameWidth), Math.round(frameHeight),
                    current.width, current.height
                )
            }
            if (gameVisible && touchAdaptation) area.draw(canvas, bounds, current.width, current.height)
        }

        override fun onGenericMotionEvent(event: MotionEvent): Boolean {
            if (!ui.value.isDesktop || !event.isFromSource(InputDevice.SOURCE_MOUSE)) {
                return super.onGenericMotionEvent(event)
            }
            updateMouse(event)
            if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
                val wheel = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (wheel != 0f) {
                    val steps = Math.copySign(maxOf(1, Math.round(abs(wheel))).toFloat(), wheel).toInt()
                    scrollAt(steps, event.x, event.y)
                }
            }
            return true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!ui.value.isDesktop) return false
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_DOWN) {
                worker.manualInput()
                requestFocus()
            }
            if (event.isFromSource(InputDevice.SOURCE_MOUSE)) {
                updateMouse(event)
                return true
            }
            if (sourceSize == null || bounds.isEmpty) return false
            if (gameVisible) {
                val beginsTouch = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN
                val directTouch = event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) ||
                    event.isFromSource(InputDevice.SOURCE_STYLUS)
                if (beginsTouch && directTouch) controlOverlay.hideCursor()
                return if (touchAdaptation) touchControls.onTouch(event) else classicTouchControls.onTouch(event)
            }
            if (worker.clientOpen) return workshopTouch.onTouchEvent(event)
            val x = gameX(event.x)
            val y = gameY(event.y)
            val buttonAction = when (action) {
                MotionEvent.ACTION_DOWN -> 4
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 5
                else -> 0
            }
            if (action == MotionEvent.ACTION_MOVE || buttonAction != 0) {
                worker.submit { it.pointer(buttonAction, 1, x, y) }
            }
            if (action == MotionEvent.ACTION_UP) performClick()
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }

        override fun onCheckIsTextEditor(): Boolean = true

        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
            outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            outAttrs.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            return object : BaseInputConnection(this, false) {
                override fun commitText(text: CharSequence, cursor: Int): Boolean {
                    val characters = text.toString().codePoints().toArray()
                    worker.submit { it.type(characters) }
                    return true
                }

                override fun deleteSurroundingText(before: Int, after: Int): Boolean {
                    val keys = IntArray(minOf(255, before)) { 0xff08 }
                    worker.submit { it.type(keys) }
                    return true
                }

                override fun performEditorAction(actionCode: Int): Boolean {
                    worker.submit { it.type(intArrayOf(0xff0d)) }
                    return true
                }
            }
        }

        override fun onKeyDown(code: Int, event: KeyEvent): Boolean =
            (ui.value.isDesktop && bindings.keyDown(code, event)) || super.onKeyDown(code, event)

        override fun onKeyUp(code: Int, event: KeyEvent): Boolean =
            (ui.value.isDesktop && bindings.keyUp(code)) || super.onKeyUp(code, event)
    }

    companion object {
        private val MOUSE_MASKS = intArrayOf(
            MotionEvent.BUTTON_PRIMARY, MotionEvent.BUTTON_TERTIARY, MotionEvent.BUTTON_SECONDARY
        )
        private val MOUSE_BINDINGS = arrayOf(Binding.MOUSE_LEFT, Binding.MOUSE_MIDDLE, Binding.MOUSE_RIGHT)
    }
}
