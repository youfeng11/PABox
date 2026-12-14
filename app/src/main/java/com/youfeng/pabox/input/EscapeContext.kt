package com.youfeng.pabox.input

import com.youfeng.pabox.R

/** One atomic snapshot of the guest's selected target and native right-click action. */
internal data class EscapeContext(val x: Int, val y: Int, val action: Int, val flags: Int) {
    val hasTarget get() = flags and 2 != 0
    val hasPoint get() = flags and 4 != 0
    val canAttack get() = flags and 8 != 0
    val targetsExhausted get() = flags and 128 != 0
    val canPickUpFloorItem get() = flags and 256 != 0
    val hasAlternatives get() = flags and 16 != 0
    val canEndFight get() = flags and 32 != 0
    val willSurrender get() = flags and 64 != 0
    val actionLabel: Int get() = when (action) {
        2 -> R.string.escape_pick_up
        3 -> R.string.escape_recruit
        4, 11 -> R.string.escape_stash
        5 -> R.string.escape_enter_tunnel
        6 -> R.string.escape_leave_tunnel
        7, 8 -> R.string.escape_dig
        10 -> R.string.escape_board
        else -> R.string.escape_interact
    }
    companion object {
        fun decode(packed: Long): EscapeContext? {
            val flags = (packed ushr 40).toInt() and 0xffff
            if (flags and 1 == 0) return null
            return EscapeContext((packed ushr 16).toShort().toInt(), packed.toShort().toInt(),
                (packed ushr 32).toInt() and 255, flags)
        }
    }
}
