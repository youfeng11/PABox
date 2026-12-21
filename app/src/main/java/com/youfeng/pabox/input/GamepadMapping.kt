package com.youfeng.pabox.input

import android.view.KeyEvent

/** Maps physical Android keycodes to logical buttons. Adapted from Zomdroid's gamepad mapping. */
internal object GamepadMapping {
    const val L_A = 0
    const val L_B = 1
    const val L_X = 2
    const val L_Y = 3
    const val L_LB = 4
    const val L_RB = 5
    const val L_SELECT = 6
    const val L_START = 7
    const val L_GUIDE = 8
    const val L_L3 = 9
    const val L_R3 = 10
    const val COUNT = 11

    val WIZARD_ORDER = listOf(L_A, L_B, L_X, L_Y, L_LB, L_RB, L_SELECT, L_START, L_L3, L_R3)

    private val defaults = listOf(
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X,
        KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
        KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_MODE,
        KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR
    )

    fun decode(csv: String?): List<Int> {
        if (csv.isNullOrEmpty()) return defaults
        val keys = csv.split(',').dropLastWhile(String::isEmpty)
        if (keys.size != COUNT) return defaults
        return keys.map { it.trim().toIntOrNull() ?: return defaults }
    }
}
