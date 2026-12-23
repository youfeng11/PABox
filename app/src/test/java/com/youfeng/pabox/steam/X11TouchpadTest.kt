package com.youfeng.pabox.steam

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class X11TouchpadTest {
    private fun device(
        deviceId: Int = 8, name: String = "PABox Touchpad", enabled: Boolean = true,
        vertical: Boolean = true, increment: Int = 1920,
    ): ByteArray {
        val data = ByteBuffer.allocate(128).order(ByteOrder.LITTLE_ENDIAN)
        data.putShort(deviceId.toShort()).putShort(3).putShort(2)
        data.putShort(if (vertical) 3 else 2).putShort(name.length.toShort())
        data.put(if (enabled) 1 else 0).put(0).put(name.toByteArray())
        while (data.position() % 4 != 0) data.put(0)
        data.putShort(2).putShort(11).put(ByteArray(40)) // unrelated XIValuatorClass
        fun axis(number: Short, type: Short) {
            data.putShort(3).putShort(6).putShort(deviceId.toShort()).putShort(number)
                .putShort(type).putShort(0).putInt(0).putInt(increment).putInt(0)
        }
        axis(2, 2)
        if (vertical) axis(3, 1)
        return data.array().copyOf(data.position())
    }

    @Test fun findsOnlyAnEnabledPadWithBothMatchingAxes() {
        val mouse = device(6, "Xvfb mouse")
        assertNotNull(X11Touchpad.find(132, 66, 2, mouse + device(11), 1f))
        for (invalid in listOf(mouse, device(enabled = false), device(vertical = false),
            device(increment = 120), device(deviceId = 128), device().dropLast(1).toByteArray())) {
            assertNull(X11Touchpad.find(132, 66, 1, invalid, 1f))
        }
    }

    @Test fun scalesToSteamLogicalPixelsWithoutAccumulatingRoundingError() {
        val pad = requireNotNull(X11Touchpad.find(132, 66, 1, device(), 2.25f))
        fun sample() = ByteBuffer.wrap(pad.motion(1f, -1f)).order(ByteOrder.LITTLE_ENDIAN)
        val samples = List(90) { sample().getInt(52) }
        assertEquals(640, samples.sum())
        pad.baseline()
        assertEquals(-640, List(90) { sample().getInt(56) }.sum())
    }

    @Test fun relativeMotionKeepsPointerStationaryAndBaselineIndependent() {
        val pad = requireNotNull(X11Touchpad.find(132, 66, 1, device(11), 1f))
        val bytes = pad.motion(0.25f, -0.5f)
        val wire = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(68, bytes.size)
        assertEquals(132, bytes[0].toInt() and 255)
        assertEquals(2, bytes[1].toInt())
        assertEquals(17, wire.getShort(2).toInt())
        assertEquals(71, bytes[4].toInt())
        assertEquals(1, bytes[5].toInt())
        assertEquals(11, bytes[35].toInt())
        assertEquals(66, bytes[36].toInt())
        assertEquals(11, bytes[37].toInt())
        assertEquals(4, bytes[42].toInt())
        assertEquals(0, bytes[43].toInt())
        assertEquals(0L, wire.getLong(44))
        assertEquals(4, wire.getInt(52))
        assertEquals(-8, wire.getInt(56))
        assertTrue(pad.baseline().drop(44).all { it == 0.toByte() })
    }
}
