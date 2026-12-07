package com.youfeng.pabox.gamepatch

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.file.Files
import java.security.MessageDigest

class GameBinaryPatchTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun createsAnExecutableOverlayAndKeepsTheSteamFile() {
        val game = temporary.newFolder("steam").toPath()
        val cache = temporary.newFolder("cache").toPath()
        val source = game.resolve(FILE)
        Files.write(source, original)
        val patch = patch(byteArrayOf(2))

        val patched = patch.prepare(game, cache)
        assertNotNull(patched)
        assertArrayEquals(byteArrayOf(8, 9, 3), Files.readAllBytes(patched!!))
        assertArrayEquals(original, Files.readAllBytes(source))
        assertEquals(patched, patch.prepare(game, cache))

        Files.write(source, byteArrayOf(1, 2, 4))
        assertNull(patch.prepare(game, cache))
    }

    @Test
    fun doesNotPublishAPartialOverlayWhenTheExpectedBytesDoNotMatch() {
        val game = temporary.newFolder("steam").toPath()
        val cache = temporary.newFolder("cache").toPath()
        Files.write(game.resolve(FILE), original)

        assertNull(patch(byteArrayOf(4)).prepare(game, cache))
        assertFalse(Files.exists(cache.resolve("test").resolve(FILE)))
        assertArrayEquals(original, Files.readAllBytes(game.resolve(FILE)))
    }

    private val original = byteArrayOf(1, 2, 3)

    private fun patch(expected: ByteArray) = GameBinaryPatch(
        fileName = FILE,
        cacheKey = "test",
        sourceSize = original.size.toLong(),
        sourceSha256 = MessageDigest.getInstance("SHA-256").digest(original),
        edits = listOf(
            GameBinaryPatch.Edit(0, byteArrayOf(1), byteArrayOf(8)),
            GameBinaryPatch.Edit(1, expected, byteArrayOf(9))
        )
    )

    private companion object {
        const val FILE = "game"
    }
}
