package com.youfeng.pabox.data.settings

import java.util.concurrent.TimeUnit

/** Frame pacing presets shared by the GPU output and X11 capture. */
enum class FrameRateLimit(@JvmField val fps: Int) {
    FPS_30(30), FPS_45(45), FPS_60(60), FPS_90(90), FPS_120(120);

    private val intervalNanos = (TimeUnit.SECONDS.toNanos(1) + fps - 1) / fps

    fun nextFrameNanos(lastFrame: Long, now: Long): Long =
        if (lastFrame == 0L) now else maxOf(lastFrame + intervalNanos, now)

    fun remainingNanos(lastFrame: Long, now: Long): Long = nextFrameNanos(lastFrame, now) - now

    /** Returns the scheduled time so submission costs and sleep overshoot count toward the next interval. */
    @Throws(InterruptedException::class)
    fun awaitNextFrame(lastFrame: Long): Long {
        var now = System.nanoTime()
        val deadline = nextFrameNanos(lastFrame, now)
        var wait = deadline - now
        while (wait > 0L) {
            TimeUnit.NANOSECONDS.sleep(wait)
            now = System.nanoTime()
            wait = deadline - now
        }
        // Resume from the current time after a stall instead of accumulating missed frames.
        return if (now - deadline >= intervalNanos) now else deadline
    }

    companion object {
        @JvmField val DEFAULT = FPS_120

        @JvmStatic
        fun fromFps(fps: Int): FrameRateLimit = entries.firstOrNull { it.fps == fps } ?: DEFAULT
    }
}
