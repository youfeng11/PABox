package com.youfeng.pabox.steam

import android.graphics.Rect
import android.graphics.Region
import android.graphics.RegionIterator
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.Closeable
import java.nio.file.Path
import kotlin.math.roundToInt

/** Session-owned, including Steam prelaunch and the intervals between activities. */
internal class WebFrames : Closeable {
    private var handle = 0L
    private var closed = false

    @Synchronized
    fun start(path: Path): Boolean {
        if (closed) return false
        if (handle == 0L) handle = startNative(path.toString())
        if (handle == 0L) Log.w("PABox/Web", "Shared buffers unavailable, keeping X11")
        return handle != 0L
    }

    @Synchronized
    fun wakeDescriptor(): ParcelFileDescriptor? {
        if (handle == 0L) return null
        val fd = wakeNative(handle)
        return if (fd < 0) null else ParcelFileDescriptor.adoptFd(fd)
    }

    @Synchronized
    fun serial() = if (handle == 0L) 0 else serialNative(handle)

    @Synchronized
    fun windows() = if (handle == 0L) IntArray(0) else windowsNative(handle)

    @Synchronized
    fun forget(xid: Int) {
        if (handle != 0L) forgetNative(handle, xid)
    }

    @Synchronized
    fun draw(layer: Layer) {
        if (handle != 0L) drawNative(handle, layer.id, layer.rects)
    }

    @Synchronized
    override fun close() {
        closed = true
        if (handle != 0L) stopNative(handle)
        handle = 0
    }

    class Layer(val id: Int, val rects: IntArray)

    // GL uses bottom-left coordinates. Scale edges rather than extents to avoid seams.
    class Layout(private val width: Int, private val height: Int, private val target: X11GpuPresenter.Target) {
        private fun x(px: Int) = (px * target.width.toFloat() / width).roundToInt()
        private fun y(px: Int) = ((height - px) * target.height.toFloat() / height).roundToInt()

        fun layer(id: Int, bounds: Rect, clip: Region): Layer {
            val values = ArrayList<Int>()
            fun add(r: Rect) {
                values.add(x(r.left))
                values.add(y(r.bottom))
                values.add(x(r.right) - x(r.left))
                values.add(y(r.top) - y(r.bottom))
            }
            add(bounds)
            val it = RegionIterator(clip)
            val r = Rect()
            while (it.next(r)) add(r)
            return Layer(id, values.toIntArray())
        }
    }

    private external fun startNative(path: String): Long
    private external fun wakeNative(handle: Long): Int
    private external fun serialNative(handle: Long): Int
    private external fun windowsNative(handle: Long): IntArray
    private external fun forgetNative(handle: Long, xid: Int)
    private external fun drawNative(handle: Long, xid: Int, rects: IntArray)
    private external fun stopNative(handle: Long)

    companion object {
        init { System.loadLibrary("pridroid_steam_gpu") }
    }
}
