package com.youfeng.pabox.steam

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameOutputTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun directRendererRequiresBothTheGameWindowAndTheFirstBuffer() {
        val engine = folder.root.resolve("engine")
        fun output(window: Boolean, buffer: Boolean) = GameOutput.select(window, buffer, engine.toPath())

        assertEquals(GameOutput.WAITING, output(true, false))
        engine.writeText("mobileglues-sfpew\n")
        assertEquals(GameOutput.WAITING, output(false, true))
        assertEquals(GameOutput.WAITING, output(true, false))
        assertEquals(GameOutput.GPU, output(true, true))
        assertEquals(GameOutput.WAITING, output(true, false))
    }

    @Test
    fun onlyAnExplicitFallbackMayShowX11Pixels() {
        val engine = folder.root.resolve("engine")
        for (name in listOf("", "mobileglues-sfpew", "box", "unknown")) {
            engine.writeText(name)
            assertEquals(GameOutput.WAITING, GameOutput.select(true, false, engine.toPath()))
        }
        for (name in listOf("box64", "qemu")) {
            engine.writeText("$name\n")
            assertEquals(GameOutput.WAITING, GameOutput.select(false, false, engine.toPath()))
            assertEquals(GameOutput.X11, GameOutput.select(true, false, engine.toPath()))
        }
    }
}
