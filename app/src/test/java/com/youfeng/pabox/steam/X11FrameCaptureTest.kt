package com.youfeng.pabox.steam

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.nio.ByteBuffer

class X11FrameCaptureTest {
    private var mappings = 0
    private var subscriptions = 0
    private var closes = 0
    private val failures = mutableListOf<IOException>()

    private fun capture(failMap: Boolean = false, failPoll: Boolean = false) = X11FrameCapture(
        map = {
            mappings++
            if (failMap) throw IOException("No mapped framebuffer")
            ByteBuffer.allocateDirect(64)
        },
        watch = {
            subscriptions++
            object : X11FrameCapture.Monitor {
                override fun awaitDamage(timeoutMillis: Int): Boolean {
                    if (failPoll) throw IOException("No Damage extension")
                    return false
                }
                override fun close() { closes++ }
            }
        },
        onFailure = { failures.add(it) },
    )

    @Test fun damageCombinesClippedSignedRectanglesAndClearsAfterUpload() {
        val damage = X11Damage()
        fun add(x: Int, y: Int, w: Int, h: Int) = damage.add(
            ByteBuffer.allocate(32).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                .putShort(16, x.toShort()).putShort(18, y.toShort())
                .putShort(20, w.toShort()).putShort(22, h.toShort()).array(), 800, 600,
        )
        add(-30, 10, 10, 25)
        assertTrue(damage.empty)
        add(790, 30, 80, 20)
        assertEquals(10, damage.width)
        add(-10, 50, 40, 600)
        assertEquals(0, damage.left)
        assertEquals(30, damage.top)
        assertEquals(800, damage.width)
        assertEquals(570, damage.height)
        damage.clear()
        assertTrue(damage.empty)
    }

    @Test fun gpuOnlySessionNeverMapsPixelsOrSubscribesToDamage() {
        capture().use { frames -> repeat(100) { frames.pause() } }
        assertEquals(0, mappings)
        assertEquals(0, subscriptions)
    }

    @Test fun returningToWorkshopReusesMappingAndResubscribesOnce() {
        capture().use { frames ->
            val first = frames.acquire()!!
            assertTrue(first.isDirect)
            assertFalse(frames.awaitDamage(0))
            assertSame(first, frames.acquire())
            frames.pause()
            frames.pause()
            assertEquals(1, closes)
            assertSame(first, frames.acquire())
            assertEquals(2, subscriptions)
            assertEquals(1, mappings)
        }
        assertEquals(2, closes)
    }

    @Test fun unavailableMappingStaysOnImageRequests() {
        capture(failMap = true).use { frames -> repeat(3) { assertNull(frames.acquire()) } }
        assertEquals(1, mappings)
        assertEquals(0, subscriptions)
        assertEquals(1, failures.size)
    }

    @Test fun damageFailureKeepsMappingForFullUploads() {
        capture(failPoll = true).use { frames ->
            val first = frames.acquire()!!
            assertTrue(frames.awaitDamage(10))
            assertSame(first, frames.acquire())
            assertEquals(1, subscriptions)
            assertEquals(1, closes)
            assertNull(frames.damage)
        }
        assertEquals(1, closes)
        assertEquals(1, failures.size)
    }
}
