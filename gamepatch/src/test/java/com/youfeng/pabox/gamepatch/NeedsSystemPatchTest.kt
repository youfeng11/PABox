package com.youfeng.pabox.gamepatch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile

class NeedsSystemPatchTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun preservesTimerAndProviderCallbackEntryPoints() {
        val source = System.getenv("PABOX_STEAM_GAME_DIR")?.let { File(it, "PrisonArchitect.x86_64") }
        assumeTrue("Requires the Linux game fixture", source?.isFile == true)
        val copy = source!!.copyTo(temporary.newFile(), overwrite = true)
        RandomAccessFile(copy, "rw").use { file ->
            val callbacks = file.at(0x81df5a, 0x26)
            val timer = file.at(0x81e0e0, 0x24)
            for (edit in NeedsSystemPatch.edits) assertTrue(edit.apply(file))

            // The callback's existing jump and the distance check share the same next-slot path.
            file.assertRelativeBranch(0x81df77, "e9", 0x81deb0)
            file.assertRelativeBranch(0x81df3c, "0f 82", 0x81deb0)
            file.assertRelativeBranch(0x81debc, "e9", 0x81df80)
            assertArrayEquals(hex("49 ff c4 44 3b a3 b4 00 00 00"), file.at(0x81deb0, 10))
            assertArrayEquals(callbacks, file.at(0x81df5a, callbacks.size))

            file.assertRelativeBranch(0x81e013, "0f 8e", 0x81e0e0)
            file.assertRelativeBranch(0x81e0ce, "0f 8c", 0x81e04c)
            assertArrayEquals(hex("eb 0a"), file.at(0x81e0d4, 2))
            assertArrayEquals(timer, file.at(0x81e0e0, timer.size))
            for (edit in NeedsSystemPatch.edits) assertFalse(edit.apply(file))
        }
    }

    private fun RandomAccessFile.at(offset: Long, size: Int): ByteArray {
        seek(offset)
        return ByteArray(size).also(::readFully)
    }

    private fun RandomAccessFile.assertRelativeBranch(offset: Long, opcode: String, target: Long) {
        val bytes = hex(opcode)
        assertArrayEquals(bytes, at(offset, bytes.size))
        val displacement = Integer.reverseBytes(readInt())
        assertEquals(target, filePointer + displacement)
    }
}
