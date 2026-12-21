package com.youfeng.pabox

import android.content.Context
import android.graphics.Color
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.youfeng.pabox.data.settings.FrameRateLimit
import java.io.IOException
import java.nio.file.Path

/** Presents GPU buffers from the GNU worker on an Android surface. */
class SteamGpuOutput(context: Context) : SurfaceView(context), SurfaceHolder.Callback, AutoCloseable {
    interface Listener {
        val frameRateLimit: FrameRateLimit
        fun frameSubmitted()
        fun onGpuEvent(event: String)
        fun displayingFrames(displaying: Boolean)
    }

    private class Target(val surface: Surface, val width: Int, val height: Int)

    @Volatile private var target: Target? = null
    @Volatile private var closed = false

    init {
        holder.addCallback(this)
    }

    @Throws(IOException::class)
    fun start(socket: Path, listener: Listener) {
        System.loadLibrary("pridroid_steam_gpu")
        val server = listen(socket.toString())
        if (server < 0) throw IOException("Could not create the GPU frame socket")
        Thread({ receiveFrames(server, listener) }, "steam-gpu-output").start()
    }

    private fun receiveFrames(server: Int, listener: Listener) {
        try {
            while (!closed) {
                val client = accept(server)
                if (client < 0) {
                    if (!closed) listener.onGpuEvent("failure=gpu-accept")
                    return
                }
                if (client > 0) receiveClient(client, listener)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        } finally {
            closeSocket(server)
        }
    }

    private fun receiveClient(client: Long, listener: Listener) {
        var current: Target? = null
        var layer = 0L
        val started = android.os.SystemClock.elapsedRealtime()
        var submitted = false
        var visible = false
        var lastFrameDeadline = 0L
        try {
            listener.onGpuEvent("stage=gpu-connected surface=${target != null}")
            while (!closed) {
                // The producer waits for the receiver's acknowledgement on each frame.
                val limit = listener.frameRateLimit
                lastFrameDeadline = limit.awaitNextFrame(lastFrameDeadline)
                if (closed) break
                val requested = target
                if (requested !== current) {
                    if (layer != 0L) releaseLayer(layer)
                    current = requested
                    layer = current?.let { createLayer(it.surface) } ?: 0L
                    if (current != null && layer == 0L) listener.onGpuEvent("failure=gpu-layer")
                }
                val result = receive(client, layer, current?.width ?: 0, current?.height ?: 0, limit.fps)
                if (result < 0) return
                if (result > 0) {
                    if (!submitted) {
                        submitted = true
                        val elapsed = android.os.SystemClock.elapsedRealtime() - started
                        listener.onGpuEvent("stage=first-frame-submitted elapsedMs=$elapsed size=${current?.width}x${current?.height}")
                    }
                    listener.frameSubmitted()
                }
                if (!visible && result > 0) {
                    visible = true
                    post { listener.displayingFrames(true) }
                } else if (visible && layer == 0L) {
                    visible = false
                    post { listener.displayingFrames(false) }
                }
            }
        } finally {
            if (layer != 0L) releaseLayer(layer)
            closeClient(client)
            listener.onGpuEvent("stage=gpu-disconnected submitted=$submitted closed=$closed")
            if (visible) post { listener.displayingFrames(false) }
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        // Queue the initial buffer beneath the controls.
        val canvas = holder.lockCanvas() ?: return
        try {
            canvas.drawColor(Color.BLACK)
        } finally {
            holder.unlockCanvasAndPost(canvas)
        }
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        target = Target(holder.surface, width, height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        target = null
    }

    override fun close() {
        closed = true
    }

    companion object {
        @JvmStatic private external fun listen(path: String): Int
        @JvmStatic private external fun accept(listener: Int): Long
        @JvmStatic private external fun createLayer(surface: Surface): Long
        @JvmStatic private external fun receive(client: Long, layer: Long, width: Int, height: Int, fps: Int): Int
        @JvmStatic private external fun releaseLayer(layer: Long)
        @JvmStatic private external fun closeSocket(socket: Int)
        @JvmStatic private external fun closeClient(client: Long)
    }
}
