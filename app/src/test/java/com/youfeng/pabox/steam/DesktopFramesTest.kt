package com.youfeng.pabox.steam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class DesktopFramesTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun resolvesThePublishedSocketInEachSession() {
        for (number in listOf(0, 1, 73, 123)) {
            val dir = temporary.newFolder()
            dir.resolve("x-display").writeText("$number\n")
            assertEquals(dir.resolve(".X11-unix/X$number").toPath(), DesktopFrames.displaySocket(dir.toPath()))
        }
    }

    @Test fun rejectsUnpublishedOrMalformedDisplayNumbers() {
        val dir = temporary.newFolder()
        dir.resolve("x-display.pending").writeText("1\n")
        assertThrows(IOException::class.java) { DesktopFrames.displaySocket(dir.toPath()) }
        for (invalid in listOf("", "-1", ":1", "../other", "2/../other", "1.0")) {
            dir.resolve("x-display").writeText(invalid)
            assertThrows(IOException::class.java) { DesktopFrames.displaySocket(dir.toPath()) }
        }
    }
}
