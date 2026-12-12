package com.youfeng.pabox.gamepatch

import com.youfeng.pabox.gamepatch.GameBinaryPatch.Edit
import java.io.ByteArrayOutputStream

/** Continues local initialization while unavailable Steam operations take their native failure paths. */
internal object SteamInitializationPatch {
    private const val CODE = 0xeb5d80
    private const val CONTEXT_INIT = 0x2682f0
    private data class Guard(val call: Int, val slot: Int, val unavailable: Int)

    private fun relative(opcode: Int, from: Int, to: Int): ByteArray {
        val displacement = to - from - 5
        return byteArrayOf(opcode.toByte(), displacement.toByte(), (displacement shr 8).toByte(),
            (displacement shr 16).toByte(), (displacement shr 24).toByte())
    }

    val edits: List<Edit> = buildList {
        // Continue past the fatal error branch, retaining the real SteamAPI_Init result.
        add(Edit(0x6567a4, hex("74 2e"), hex("90 90")))
        val code = ByteArrayOutputStream()
        // ListAllFiles returns an invalid call handle after unwinding its existing frame.
        val noQuery = CODE
        code.write(hex("31 c0 48 83 c4 18 5b 5d 41 5c 41 5d 41 5e 41 5f c3"))
        val guards = listOf(
            Guard(0x6567ab, 0x08, 0x6567c1), // Skip only the unavailable Steam ID read; still initialize achievements.
            Guard(0x5819b0, 0x48, 0x5819cb), // No cloud file: keep the original local startup/cleanup path.
            Guard(0x64aa12, 0x68, noQuery),  // Workshop query cannot be submitted.
            Guard(0x64aaf1, 0x68, 0x64abb0), // Reset random-prison request state.
            Guard(0x647975, 0x28, 0x647922), // Unavailable achievement stats in a callback.
            Guard(0x647d2b, 0x28, 0x647cf3), // GiveAchievement returns false.
            Guard(0x647d71, 0x28, 0x647cf3),
            Guard(0x64c555, 0x68, 0x64c7e3), // Notify workshop query failure and clear pending state.
            Guard(0x64e2f5, 0x68, 0x64e575), // Translation query failure.
            Guard(0x650b7d, 0x68, 0x650bc0), // Clean up the already constructed WorkshopFile.
            Guard(0x656b06, 0x30, 0x656ac0), // Clean up the current string if the apps interface disappeared.
        )
        for (guard in guards) {
            val start = CODE + code.size()
            val body = ByteArrayOutputStream()
            val missing = ArrayList<Int>()
            fun emit(value: String) = body.write(hex(value))
            fun ifMissing() { missing.add(body.size()); emit("74 00") }
            // The extra call frame must retain SysV stack alignment for the real SDK call.
            emit("48 83 ec 08")
            body.write(relative(0xe8, start + body.size(), CONTEXT_INIT))
            emit("48 83 c4 08 48 85 c0")
            ifMissing()
            emit("4c 8b 58")
            body.write(guard.slot)
            emit("4d 85 db")
            ifMissing()
            emit("49 83 3b 00") // Reject a missing interface vtable too.
            ifMissing()
            emit("c3") // Valid interface: resume the unchanged caller.
            val failure = body.size()
            emit("48 83 c4 08 31 c0") // Drop only this guard's return address; report unavailable.
            body.write(relative(0xe9, start + body.size(), guard.unavailable))
            val bytes = body.toByteArray()
            for (branch in missing) bytes[branch + 1] = (failure - branch - 2).toByte()
            code.write(bytes)
            add(Edit(guard.call.toLong(), relative(0xe8, guard.call, CONTEXT_INIT),
                relative(0xe8, guard.call, start)))
        }
        val bytes = code.toByteArray()
        check(CODE + bytes.size <= 0xeb6200) { "Steam interface guards exceed executable padding" }
        add(Edit(CODE.toLong(), ByteArray(bytes.size), bytes))
    }
}
