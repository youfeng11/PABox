package com.youfeng.pabox.gamepatch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.RandomAccessFile

class OffscreenBufferSizePatchTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun preservesTheDriverLimitCheckAndOriginalFallback() {
        val limitCheck = hex("8b 44 24 04 39 d8 7c 45")
        val original = hex("89 c2 c1 ea 1f 01 c2 d1 fa 39 d3 7e 07 eb 20")
        val fallback = hex("0f 1f 00 89 c2 89 d0 c1 e8 1f 01 d0 d1 f8")
        RandomAccessFile(temporary.newFile(), "rw").use { file ->
            file.seek(0xa0bc66)
            file.write(limitCheck + original + fallback)
            assertTrue(OffscreenBufferSizePatch.edit.apply(file))

            file.seek(0xa0bc66)
            assertArrayEquals(limitCheck, ByteArray(limitCheck.size).also(file::readFully))
            // All three short branches must rejoin the original function at instruction boundaries.
            assertBranch(file, 0xa0bc70, 0x7e, 0xa0bcb3)
            assertBranch(file, 0xa0bc77, 0x75, 0xa0bc80)
            assertBranch(file, 0xa0bc7b, 0xeb, 0xa0bc9d)
            assertArrayEquals(fallback, ByteArray(fallback.size).also(file::readFully))
            assertFalse(OffscreenBufferSizePatch.edit.apply(file))
        }
    }

    private fun assertBranch(file: RandomAccessFile, offset: Long, opcode: Int, target: Long) {
        file.seek(offset)
        assertEquals(opcode, file.readUnsignedByte())
        assertEquals(target, offset + 2 + file.readByte())
    }
}
