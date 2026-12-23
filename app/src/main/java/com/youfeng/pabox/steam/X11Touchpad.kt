package com.youfeng.pabox.steam

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** XTEST DeviceMotionNotify on the relative axes of our Xvfb touchpad. */
internal class X11Touchpad private constructor(
    private val xtest: Int,
    private val eventBase: Int,
    private val device: Int,
    uiScale: Float,
) {
    // Used only by the desktop input FIFO. A gesture begins with a zero sample:
    // Chromium uses the first XI2 value after an enter to establish its baseline.
    private val motion = packet()
    private val baseline = packet()

    private fun packet(): ByteBuffer = ByteBuffer.allocate(68).order(ByteOrder.LITTLE_ENDIAN).apply {
        put(xtest.toByte()).put(2).putShort(17)
        put((eventBase + 5).toByte()).put(1) // XI_DeviceMotionNotify, relative
        put(35, device.toByte())
        put(36, eventBase.toByte()).put(37, device.toByte()) // XI_DeviceValuator
        put(42, 4) // X, Y, horizontal scroll, vertical scroll. X and Y stay zero.
    }

    // The X11 pointer uses framebuffer pixels, while Chromium consumes logical
    // scroll pixels and applies Steam's scale. Carry fractional units across moves.
    private val units = UNITS_PER_PIXEL / uiScale
    private var remainderX = 0f
    private var remainderY = 0f

    fun baseline(): ByteArray {
        remainderX = 0f
        remainderY = 0f
        return baseline.array()
    }

    fun motion(dx: Float, dy: Float): ByteArray {
        val x = dx * units + remainderX
        val y = dy * units + remainderY
        val horizontal = x.roundToInt()
        val vertical = y.roundToInt()
        remainderX = x - horizontal
        remainderY = y - vertical
        return motion.putInt(52, horizontal).putInt(56, vertical).array()
    }

    companion object {
        private const val UNITS_PER_PIXEL = 16
        private const val INCREMENT = 120 * UNITS_PER_PIXEL
        private const val NAME = "PABox Touchpad"

        /** Only accept the attached, enabled device with our two known XI2 scroll axes. */
        fun find(xtest: Int, eventBase: Int, count: Int, data: ByteArray, uiScale: Float): X11Touchpad? {
            val info = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            fun u16(offset: Int) = info.getShort(offset).toInt() and 0xffff
            var pos = 0
            repeat(count) {
                if (data.size - pos < 12) return null
                val id = u16(pos)
                val classes = u16(pos + 6)
                val length = u16(pos + 8)
                val candidate = id in 1..127 && u16(pos + 2) == 3 && u16(pos + 4) != 0 &&
                    data[pos + 10] != 0.toByte() && length == NAME.length
                pos += 12
                if (length > data.size - pos) return null
                val matched = candidate && String(data, pos, length, Charsets.US_ASCII) == NAME
                pos += (length + 3) and -4
                var horizontal = false
                var vertical = false
                repeat(classes) {
                    if (data.size - pos < 4) return null
                    val size = u16(pos + 2) * 4
                    if (size < 4 || size > data.size - pos) return null
                    if (matched && u16(pos) == 3 && size >= 24 &&
                        info.getInt(pos + 16) == INCREMENT && info.getInt(pos + 20) == 0
                    ) {
                        if (u16(pos + 6) == 2 && u16(pos + 8) == 2) horizontal = true
                        if (u16(pos + 6) == 3 && u16(pos + 8) == 1) vertical = true
                    }
                    pos += size
                }
                if (horizontal && vertical) return X11Touchpad(xtest, eventBase, id, uiScale)
            }
            return null
        }
    }
}
