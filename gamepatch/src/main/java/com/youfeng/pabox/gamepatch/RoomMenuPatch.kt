package com.youfeng.pabox.gamepatch

import com.youfeng.pabox.gamepatch.GameBinaryPatch.Edit

/** Routes only the native room palette's extra action to the guest touch library. */
internal object RoomMenuPatch {
    private const val CODE = 0xeb6200

    private fun branch(op: String, from: Int, entry: Int): ByteArray {
        val prefix = hex(op)
        val delta = CODE + entry - (from + prefix.size + 4)
        return prefix + ByteArray(4) { (delta ushr (it * 8)).toByte() }
    }

    fun edits(code: ByteArray): List<Edit> {
        // The following PT_LOAD starts at file offset 0xeb6330.
        require(code.size in 0xa1..0x130)
        return listOf(
            Edit(0x110, hex("18980d0000000000"), hex("20980d0000000000")), // RW memsz + one pointer
            Edit(0x3a27d1, hex("45 31 e4 31 ed"), branch("e9", 0x3a27d1, 0)),
            Edit(0x3af540, hex("0f 84 5a 02 00 00"), branch("0f84", 0x3af540, 0x50)),
            Edit(0x3afff8, hex("e8 33 41 ff ff"), branch("e9", 0x3afff8, 0xa0)),
            Edit(CODE.toLong(), ByteArray(code.size), code),
        )
    }
}
