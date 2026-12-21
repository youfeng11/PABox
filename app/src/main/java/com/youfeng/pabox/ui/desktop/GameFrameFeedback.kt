package com.youfeng.pabox.ui.desktop

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.MainThread
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** The render thread only counts frames and schedules work. Views are read on the main thread. */
internal class GameFrameFeedback(
    private val onFps: (Int?) -> Unit,
    private val limit: () -> Int,
    private val refreshOverlay: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val frames = AtomicInteger()
    private val posted = AtomicBoolean()
    @Volatile private var overlayEnabled = false
    @Volatile private var sampling = false
    private var lastSample = 0L
    private var lastLog = 0L
    private val refresh = Runnable {
        posted.set(false)
        if (overlayEnabled) refreshOverlay()
    }
    private val tick = Runnable(::sample)

    @MainThread
    fun update(overlay: Boolean, fps: Boolean) {
        if (overlayEnabled != overlay) {
            overlayEnabled = overlay
            if (!overlay) {
                main.removeCallbacks(refresh)
                posted.set(false)
            }
        }
        if (sampling == fps) return
        sampling = fps
        if (fps) {
            frames.set(0)
            lastSample = SystemClock.uptimeMillis()
            onFps(-1)
            main.postDelayed(tick, SAMPLE_MILLIS)
        } else {
            main.removeCallbacks(tick)
            onFps(null)
        }
    }

    fun frameSubmitted() {
        if (sampling) frames.incrementAndGet()
        if (overlayEnabled && posted.compareAndSet(false, true)) main.post(refresh)
    }

    private fun sample() {
        val now = SystemClock.uptimeMillis()
        val fps = Math.round(frames.getAndSet(0) * 1000f / (now - lastSample))
        lastSample = now
        onFps(fps)
        if (now - lastLog >= 10_000L) {
            Log.i("SteamDesktop", "FPS=$fps limit=${limit()}")
            lastLog = now
        }
        main.postDelayed(tick, SAMPLE_MILLIS)
    }

    private companion object { const val SAMPLE_MILLIS = 1_000L }
}
