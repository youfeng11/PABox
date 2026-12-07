package com.youfeng.pabox

import java.util.concurrent.TimeUnit

/** Frame pacing presets shared by the GPU output and X11 capture. */
enum class FrameRateLimit(@JvmField val fps: Int) {
    FPS_30(30), FPS_45(45), FPS_60(60), FPS_90(90), FPS_120(120);

    private val intervalNanos = (TimeUnit.SECONDS.toNanos(1) + fps - 1) / fps

    fun remainingNanos(lastFrame: Long, now: Long): Long =
        if (lastFrame == 0L) 0L else (intervalNanos - (now - lastFrame)).coerceAtLeast(0L)

    @Throws(InterruptedException::class)
    fun awaitNextFrame(lastFrame: Long) {
        var wait = remainingNanos(lastFrame, System.nanoTime())
        while (wait > 0L) {
            TimeUnit.NANOSECONDS.sleep(wait)
            wait = remainingNanos(lastFrame, System.nanoTime())
        }
    }

    companion object {
        @JvmField val DEFAULT = FPS_120

        @JvmStatic
        fun fromFps(fps: Int): FrameRateLimit = entries.firstOrNull { it.fps == fps } ?: DEFAULT
    }
}
