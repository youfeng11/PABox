package com.youfeng.pabox.input

import android.content.Context
import android.view.KeyEvent
import androidx.core.content.edit

/** Maps physical Android keycodes to logical buttons. Adapted from Zomdroid's gamepad mapping. */
object GamepadMapping {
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

    @JvmField val WIZARD_ORDER = intArrayOf(L_A, L_B, L_X, L_Y, L_LB, L_RB, L_SELECT, L_START, L_L3, L_R3)

    private const val PREFS = "pridroid_gamepad"
    private const val KEY_MAPPING = "button_mapping"
    private val DEFAULT = intArrayOf(
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_X,
        KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1,
        KeyEvent.KEYCODE_BUTTON_SELECT, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_MODE,
        KeyEvent.KEYCODE_BUTTON_THUMBL, KeyEvent.KEYCODE_BUTTON_THUMBR
    )
    private var current = DEFAULT.clone()

    @JvmStatic
    fun load(context: Context) {
        val csv = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MAPPING, null)
        current = parseOrDefault(csv)
    }

    private fun parseOrDefault(csv: String?): IntArray {
        if (csv.isNullOrEmpty()) return DEFAULT.clone()
        val parts = csv.split(',').dropLastWhile(String::isEmpty)
        if (parts.size != COUNT) return DEFAULT.clone()
        return IntArray(COUNT) { index ->
            parts[index].trim().toIntOrNull() ?: return DEFAULT.clone()
        }
    }

    @JvmStatic
    fun get(): IntArray = current

    @JvmStatic
    fun getDefault(): IntArray = DEFAULT.clone()

    @JvmStatic
    fun save(context: Context, mapping: IntArray?) {
        if (mapping == null || mapping.size != COUNT) return
        current = mapping.clone()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString(KEY_MAPPING, mapping.joinToString(","))
        }
    }

    @JvmStatic
    fun reset(context: Context) {
        current = DEFAULT.clone()
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { remove(KEY_MAPPING) }
    }

    @JvmStatic
    fun toLogical(keyCode: Int): Int = current.indexOf(keyCode)
}
