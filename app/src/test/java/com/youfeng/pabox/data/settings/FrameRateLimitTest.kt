package com.youfeng.pabox.data.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class FrameRateLimitTest {
    @Test
    fun defaultsTo90AndHonorsSavedLimits() {
        assertEquals(FrameRateLimit.FPS_90, GameSettings().frameRate)
        assertEquals(FrameRateLimit.FPS_90, FrameRateLimit.fromFps(0))
        assertEquals(11_111_112L, FrameRateLimit.DEFAULT.nextFrameNanos(1, 1) - 1)
        for (limit in FrameRateLimit.entries) {
            assertEquals(limit, FrameRateLimit.fromFps(limit.fps))
        }
    }

    @Test
    fun roundsUpFrameIntervalsToRespectTheCap() {
        assertEquals(33_333_334L, FrameRateLimit.FPS_30.nextFrameNanos(1, 1) - 1)
        assertEquals(8_333_334L, FrameRateLimit.FPS_120.nextFrameNanos(1, 1) - 1)
    }

    @Test
    fun waitsOnlyForTheUnelapsedPartOfTheInterval() {
        val limit = FrameRateLimit.FPS_60
        assertEquals(0L, limit.nextFrameNanos(0, 8_000_000) - 8_000_000)
        assertEquals(6_666_667L, limit.nextFrameNanos(1, 10_000_001) - 10_000_001)
        assertEquals(0L, limit.nextFrameNanos(1, 20_000_001) - 20_000_001)
    }

    @Test
    fun submissionCostsAndWakeupDelaysDoNotAccumulateAcrossFrames() {
        val limit = FrameRateLimit.FPS_30
        val start = 1_000_000_000L
        var deadline = start
        repeat(30) {
            // Six milliseconds elapse after each scheduled frame before pacing runs again.
            deadline = limit.nextFrameNanos(deadline, deadline + 6_000_000L)
        }
        assertEquals(start + 1_000_000_020L, deadline)
    }

    @Test
    fun missedDeadlinesResumeFromNowWithoutCatchingUpOldFrames() {
        val limit = FrameRateLimit.FPS_30
        val resumed = limit.nextFrameNanos(1_000_000_000L, 2_000_000_000L)
        assertEquals(2_000_000_000L, resumed)
        assertEquals(2_033_333_334L, limit.nextFrameNanos(resumed, resumed + 6_000_000L))
    }
}
