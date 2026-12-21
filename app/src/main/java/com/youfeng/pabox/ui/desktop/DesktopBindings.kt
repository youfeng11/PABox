package com.youfeng.pabox.ui.desktop

import android.os.Handler
import android.os.Looper
import android.util.SparseIntArray
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.core.util.size
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_CANCEL
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_CAN_CONFIRM
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_CONFIRM
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_PREVIEW
import com.youfeng.pabox.input.Binding
import com.youfeng.pabox.input.EscapeContext
import com.youfeng.pabox.input.GameTouchLayout
import com.youfeng.pabox.input.InputControlsView
import com.youfeng.pabox.steam.SteamX11Display
import com.youfeng.pabox.steam.session.DesktopSessionWorker
import java.util.EnumMap
import kotlinx.coroutines.flow.StateFlow

/** Combines touch/gamepad holds and physical keys, releasing each key once on focus loss. */
internal class DesktopBindings(
    private val worker: DesktopSessionWorker,
    private val controlOverlay: InputControlsView,
    private val settings: StateFlow<GameSettings>,
    private val onToggleKeyboard: () -> Unit,
    private val cancelInput: () -> Unit,
) : InputControlsView.InputSink {
    private val inputUi = Handler(Looper.getMainLooper())
    private val holds = EnumMap<Binding, Int>(Binding::class.java)
    private val keyboardHolds = SparseIntArray()
    private val touchAdaptation get() = settings.value.touchAdaptation

    override fun move(x: Int, y: Int) = movePointer(x, y)
    override fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int) {
        val target = escapeActionTarget()
        holdBinding(binding, pressed, target?.x ?: x, target?.y ?: y)
    }
    override fun tap(binding: Binding, x: Int, y: Int) {
        val target = escapeActionTarget()
        tapBinding(binding, target?.x ?: x, target?.y ?: y)
    }
    override fun toggleKeyboard() = onToggleKeyboard()
    override fun confirmPlacement() {
        if (touchAdaptation) requestPlacement(PLACE_CONFIRM, PLACE_CAN_CONFIRM)
    }
    override fun cancelPlacement() {
        if (touchAdaptation) requestPlacement(PLACE_CANCEL, PLACE_PREVIEW)
    }
    override fun pickUpFloorItem() {
        if (touchAdaptation && controlOverlay.inEscapeMode) worker.escapeState()?.pickUpFloorItem()
    }
    override fun cycleEscapeTarget() {
        if (touchAdaptation && controlOverlay.inEscapeMode) worker.escapeState()?.cycleEscapeTarget()
    }
    override fun endEscapeFight() {
        val state = worker.escapeState() ?: return
        if (!touchAdaptation || !controlOverlay.inEscapeMode ||
            state.escapeFeedback.let(EscapeContext::decode)?.canEndFight != true) return
        (controlOverlay.parent as? GameTouchLayout)?.cancelTouches()
        cancelInput()
        state.clearEscapeTarget()
        controlOverlay.setEscapeFeedback(0L)
        tapBinding(Binding.KEY_SPACE, -1, -1)
    }

    fun releaseAll() {
        inputUi.removeCallbacksAndMessages(null)
        for (binding in holds.keys) sendBinding(binding, false, -1, -1)
        holds.clear()
        for (index in 0 until keyboardHolds.size) {
            val keysym = keyboardHolds.valueAt(index)
            submit { it.key(keysym, false) }
        }
        keyboardHolds.clear()
    }

    private fun submit(event: (SteamX11Display) -> Unit) = worker.submit(event)

    private fun escapeActionTarget(): EscapeContext? =
        if (touchAdaptation && controlOverlay.inEscapeMode)
            worker.escapeState()?.escapeFeedback?.let(EscapeContext::decode)?.takeIf { it.hasPoint }
        else null

    fun movePointer(x: Int, y: Int) = submit { it.pointer(0, 0, x, y) }

    fun holdBinding(binding: Binding, pressed: Boolean, x: Int, y: Int) {
        if (pressed && binding == Binding.KEY_ESCAPE && controlOverlay.inCharacterMode) {
            worker.escapeState()?.clearEscapeTarget()
            controlOverlay.setEscapeFeedback(0L)
            controlOverlay.resetAll()
        }
        if (binding.kind == Binding.Kind.SCROLL) {
            if (pressed) submit { it.scroll(binding.code, x, y) }
            return
        }
        if (binding.kind != Binding.Kind.KEY && binding.kind != Binding.Kind.MOUSE) return
        val held = holds[binding] ?: 0
        when {
            pressed -> {
                holds[binding] = held + 1
                if (held == 0) sendBinding(binding, true, x, y)
            }
            held == 1 -> {
                holds.remove(binding)
                sendBinding(binding, false, x, y)
            }
            held > 1 -> holds[binding] = held - 1
        }
    }

    fun requestPlacement(command: Int, requiredState: Int, x: Int = 0, y: Int = 0): Boolean {
        val state = worker.placementState(requiredState) ?: return false
        state.queuePlacement(command, x, y)
        return true
    }

    fun tapBinding(binding: Binding, x: Int, y: Int) {
        holdBinding(binding, true, x, y)
        if (binding.kind == Binding.Kind.KEY || binding.kind == Binding.Kind.MOUSE) {
            inputUi.postDelayed({ holdBinding(binding, false, -1, -1) }, 50)
        }
    }

    private fun sendBinding(binding: Binding, pressed: Boolean, x: Int, y: Int) {
        if (binding.kind == Binding.Kind.MOUSE) {
            submit { output ->
                if (x >= 0 && y >= 0) output.pointer(if (pressed) 4 else 5, binding.code, x, y)
                else output.button(binding.code, pressed)
            }
        } else {
            val keysym = bindingKeysym(binding)
            submit { it.key(keysym, pressed) }
        }
    }

    private fun bindingKeysym(binding: Binding): Int = when (binding) {
        Binding.KEY_UP -> 0xff52
        Binding.KEY_DOWN -> 0xff54
        Binding.KEY_LEFT -> 0xff51
        Binding.KEY_RIGHT -> 0xff53
        Binding.KEY_ESCAPE -> 0xff1b
        Binding.KEY_ENTER -> 0xff0d
        Binding.KEY_TAB -> 0xff09
        Binding.KEY_BACKSPACE -> 0xff08
        Binding.KEY_DELETE -> 0xffff
        Binding.KEY_LSHIFT -> 0xffe1
        else -> if (binding.code in Binding.KEY_F1.code..Binding.KEY_F12.code) {
            0xffbe + binding.code - Binding.KEY_F1.code
        } else binding.keycode
    }

    private fun getKeysym(code: Int, event: KeyEvent, physical: Boolean): Int {
        if (code in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12) return 0xffbe + code - KeyEvent.KEYCODE_F1
        return when (code) {
            KeyEvent.KEYCODE_DEL -> 0xff08
            KeyEvent.KEYCODE_FORWARD_DEL -> 0xffff
            KeyEvent.KEYCODE_ENTER -> 0xff0d
            KeyEvent.KEYCODE_TAB -> 0xff09
            KeyEvent.KEYCODE_ESCAPE -> 0xff1b
            KeyEvent.KEYCODE_DPAD_LEFT -> 0xff51
            KeyEvent.KEYCODE_DPAD_UP -> 0xff52
            KeyEvent.KEYCODE_DPAD_RIGHT -> 0xff53
            KeyEvent.KEYCODE_DPAD_DOWN -> 0xff54
            KeyEvent.KEYCODE_SHIFT_LEFT -> if (physical) 0xffe1 else 0
            KeyEvent.KEYCODE_SHIFT_RIGHT -> if (physical) 0xffe2 else 0
            KeyEvent.KEYCODE_CTRL_LEFT -> if (physical) 0xffe3 else 0
            KeyEvent.KEYCODE_CTRL_RIGHT -> if (physical) 0xffe4 else 0
            KeyEvent.KEYCODE_ALT_LEFT -> if (physical) 0xffe9 else 0
            KeyEvent.KEYCODE_ALT_RIGHT -> if (physical) 0xffea else 0
            else -> if (physical) event.getUnicodeChar(0) else event.unicodeChar
        }
    }

    fun keyDown(code: Int, event: KeyEvent): Boolean {
        val physical = event.flags and KeyEvent.FLAG_SOFT_KEYBOARD == 0 &&
            event.deviceId != KeyCharacterMap.VIRTUAL_KEYBOARD
        val keysym = getKeysym(code, event, physical)
        if (keysym == 0) return false
        if (physical) {
            if (keyboardHolds.indexOfKey(code) < 0) {
                keyboardHolds.put(code, keysym)
                submit { it.key(keysym, true) }
            }
        } else {
            submit { it.type(intArrayOf(keysym)) }
        }
        return true
    }

    fun keyUp(code: Int): Boolean {
        val keysym = keyboardHolds[code]
        if (keysym == 0) return false
        keyboardHolds.delete(code)
        submit { it.key(keysym, false) }
        return true
    }
}
