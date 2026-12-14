package com.youfeng.pabox.steam

import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer

/** Owns the optional X11 pixel path on the desktop thread. GPU games only need X11 input. */
internal class X11FrameCapture(
    private val map: () -> ByteBuffer,
    private val watch: () -> Monitor?,
    private val onFailure: (IOException) -> Unit,
) : Closeable {
    interface Monitor : Closeable {
        val damage: X11Damage? get() = null
        fun awaitDamage(timeoutMillis: Int): Boolean
    }

    private var frame: ByteBuffer? = null
    val damage get() = monitor?.damage
    private var monitor: Monitor? = null
    private var tryMapping = true
    private var tryDamage = true

    fun acquire(): ByteBuffer? {
        if (!tryMapping) return null
        if (frame == null) {
            try {
                frame = map()
            } catch (failure: IOException) {
                tryMapping = false
                onFailure(failure)
                return null
            }
        }
        if (tryDamage && monitor == null) {
            try {
                monitor = watch()
                tryDamage = monitor != null
            } catch (failure: IOException) {
                tryDamage = false
                onFailure(failure)
            }
        }
        return frame
    }

    fun awaitDamage(timeoutMillis: Int): Boolean {
        return try {
            monitor?.awaitDamage(timeoutMillis) ?: true
        } catch (failure: IOException) {
            tryDamage = false
            pause()
            onFailure(failure)
            true
        }
    }

    // Do not accumulate Damage notifications while the desktop isn't being consumed.
    fun pause() {
        val active = monitor ?: return
        monitor = null
        try {
            active.close()
        } catch (failure: IOException) {
            onFailure(failure)
        }
    }

    override fun close() {
        pause()
        frame = null
    }
}
