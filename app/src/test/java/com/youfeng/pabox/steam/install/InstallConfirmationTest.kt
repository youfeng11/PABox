package com.youfeng.pabox.steam.install

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class InstallConfirmationTest {
    private val dialog = InstallDialog(14, "test", 300, 30, 900, 650)

    // Surface is 1.5 times the X desktop. Colored strips are intentionally off the old fixed positions.
    private fun footer(window: InstallDialog = dialog, agreement: Boolean = true): InstallFooter {
        val result = InstallFooter(window, 1.25f, agreement)
        result.sample(1600, 800, 2400, 1200) { x, y, width, height ->
            assertEquals(450, x)
            assertEquals(180, y)
            assertEquals(1350, width)
            assertEquals(225, height)
            val rgba = ByteBuffer.allocate(width * height * 4)
            for (row in 0 until height) for (column in 0 until width) {
                val color = when {
                    row !in 81..143 -> 0x24262d
                    row in 104..120 && column in 810..890 -> 0xffffff
                    column in 720..959 -> 0x357ee4
                    column in 995..1234 -> 0x3d4450
                    else -> 0x24262d
                }
                rgba.putInt((color shl 8) or 255)
            }
            rgba
        }
        return result
    }

    @Test fun mapsCompositedPixelsBackToTheDialogAndIgnoresText() {
        val target = requireNotNull(footer().button)
        assertEquals(560, target.x)
        assertTrue(target.y in 573..576)
    }

    @Test fun rejectsClippedButtonsAndAmbiguousPairs() {
        for (second in listOf(610..649, 597..625)) {
            val result = steamAgreementButton(900, 650, 1.25f) { x, y ->
                when {
                    y !in second && (second.last == 649 || y !in 535..570) -> 0x24262d
                    x in 470..649 -> 0x357ee4
                    x in 670..849 -> 0x3d4450
                    else -> 0x24262d
                }
            }
            assertNull(result)
        }
    }

    @Test fun waitsForTheSameWindowTwiceAndLimitsClicksPerStep() {
        val log = mutableListOf<String>()
        val state = InstallConfirmation { log.add(it) }
        val prompt = footer()
        var count = 0
        fun tick(time: Long, sample: InstallFooter) {
            assertTrue(state.due(time))
            state.confirm(time, sample) { count++; true }
        }
        tick(0, footer(dialog.copy(id = 1)))
        tick(750, prompt)
        assertEquals(0, count)
        tick(1500, prompt)
        assertEquals(1, count)
        assertFalse(state.due(4499))
        tick(4500, prompt)
        tick(5250, prompt)
        assertEquals(2, count)
        tick(8250, prompt)
        tick(9000, prompt)
        assertEquals(2, count)
        assertFalse(state.due(15000))
        assertTrue(log.last().contains("manual-retry-limit"))
    }

    @Test fun rejectsChangedOrMissingFramesAndStopsOnManualInteraction() {
        val state = InstallConfirmation {}
        val prompt = footer()
        var sent = 0
        state.confirm(0, prompt) { fail(); false }
        state.confirm(750, InstallFooter(dialog, 1.25f, true)) { fail(); false }
        state.confirm(1500, prompt) { fail(); false }
        state.confirm(2250, prompt) { false }
        state.confirm(3000, prompt) { fail(); false }
        state.stop("manual-input")
        state.confirm(3750, prompt) { sent++; true }
        assertEquals(0, sent)
        assertFalse(state.due(7000))
    }

    @Test fun givesUpOnUnrecognizedWindows() {
        val state = InstallConfirmation {}
        assertTrue(state.due(1000))
        assertFalse(state.due(46000))
        assertFalse(state.due(50000))
    }
}
