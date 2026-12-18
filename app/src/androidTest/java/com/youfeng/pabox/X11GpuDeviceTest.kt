package com.youfeng.pabox

import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Region
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.SystemClock
import com.youfeng.pabox.steam.WebFrames
import com.youfeng.pabox.steam.X11Damage
import com.youfeng.pabox.steam.X11GpuPresenter
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class X11GpuDeviceTest {
    @Test fun webLayerClipsPopupsAndFlipsScaledY() {
        ImageReader.newInstance(200, 100, PixelFormat.RGBA_8888, 2).use { reader ->
            val target = X11GpuPresenter.Target(reader.surface, 200, 100)
            val layout = WebFrames.Layout(100, 50, target)
            val window = Rect(10, 5, 90, 35)
            val clip = Region(window)
            clip.op(Rect(40, 0, 55, 50), Region.Op.DIFFERENCE)
            assertArrayEquals(
                intArrayOf(20, 30, 160, 60, 20, 30, 60, 60, 110, 30, 70, 60),
                layout.layer(1, window, clip).rects,
            )
        }
    }

    @Test fun desktopPixelsAndDamageSurviveSurfaceRecreation() {
        val w = 64
        val h = 32
        val pixels = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.LITTLE_ENDIAN)
        fun put(x: Int, y: Int, color: Int) = pixels.putInt((y * w + x) * 4, color)
        fun sample(reader: ImageReader, first: Int, second: Int) {
            val deadline = SystemClock.elapsedRealtime() + 2000
            var image = reader.acquireNextImage()
            while (image == null && SystemClock.elapsedRealtime() < deadline) {
                SystemClock.sleep(10)
                image = reader.acquireNextImage()
            }
            requireNotNull(image).use {
                val plane = it.planes[0]
                fun pixel(x: Int, y: Int) = plane.buffer.order(ByteOrder.LITTLE_ENDIAN)
                    .getInt(y * plane.rowStride + x * plane.pixelStride)
                assertEquals(first, pixel(7, 3))
                assertEquals(second, pixel(51, 29))
            }
        }
        val web = WebFrames()
        X11GpuPresenter(w, h).use { gpu ->
            repeat(2) {
                ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3,
                    HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_CPU_READ_OFTEN).use { reader ->
                    val target = X11GpuPresenter.Target(reader.surface, w, h)
                    val damage = X11Damage()
                    damage.add(ByteBuffer.allocate(32).order(ByteOrder.LITTLE_ENDIAN)
                        .putShort(16, 50).putShort(18, 28).putShort(20, 3).putShort(22, 3).array(), w, h)
                    put(7, 3, 0xff0000)
                    put(51, 29, 0x0000ff)
                    assertTrue(gpu.needsFrame(target))
                    gpu.present(target, pixels.asReadOnlyBuffer(), damage, web, layout = { ids, _, _ ->
                        assertTrue(ids.isEmpty())
                        emptyList()
                    })
                    sample(reader, 0xff0000ff.toInt(), 0xffff0000.toInt())
                    assertFalse(gpu.needsFrame(target))
                    put(7, 3, 0)
                    put(51, 29, 0x00ff00)
                    gpu.present(target, pixels.asReadOnlyBuffer(), damage, web, layout = { ids, _, _ ->
                        assertTrue(ids.isEmpty())
                        emptyList()
                    })
                    sample(reader, 0xff0000ff.toInt(), 0xff00ff00.toInt())
                    gpu.close()
                }
            }
        }
    }
}
