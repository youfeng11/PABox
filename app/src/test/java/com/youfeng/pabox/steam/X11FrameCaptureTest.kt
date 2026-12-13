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

    @Test fun gpuOnlySessionNeverMapsPixelsOrSubscribesToDamage() {
        capture().use { frames -> repeat(100) { frames.pause() } }
        assertEquals(0, mappings)
        assertEquals(0, subscriptions)
    }

    @Test fun returningToWorkshopReusesSnapshotAndResubscribesOnce() {
        capture().use { frames ->
            val first = frames.acquire()!!
            assertEquals(first.pixels.capacity(), first.snapshot.capacity())
            assertTrue(first.snapshot.isDirect)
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

    @Test fun damageFailureKeepsMappingUntilThePixelCopyFails() {
        capture(failPoll = true).use { frames ->
            val first = frames.acquire()!!
            assertTrue(frames.awaitDamage(10))
            assertSame(first, frames.acquire())
            assertEquals(1, subscriptions)
            assertEquals(1, closes)
            frames.useImageRequests()
            assertNull(frames.acquire())
        }
        assertEquals(1, closes)
        assertEquals(1, failures.size)
    }
}
