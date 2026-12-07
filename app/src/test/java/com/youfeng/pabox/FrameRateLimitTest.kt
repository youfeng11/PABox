package com.youfeng.pabox

import org.junit.Test

import org.junit.Assert.assertEquals

class FrameRateLimitTest {
    @Test
    fun roundsUpFrameIntervalsToRespectTheCap() {
        assertEquals(33_333_334L, FrameRateLimit.FPS_30.remainingNanos(1, 1))
        assertEquals(8_333_334L, FrameRateLimit.FPS_120.remainingNanos(1, 1))
    }

    @Test
    fun waitsOnlyForTheUnelapsedPartOfTheInterval() {
        val limit = FrameRateLimit.FPS_60
        assertEquals(0L, limit.remainingNanos(0, 8_000_000))
        assertEquals(6_666_667L, limit.remainingNanos(1, 10_000_001))
        assertEquals(0L, limit.remainingNanos(1, 20_000_001))
    }

    @Test
    fun readsSupportedValuesAndFallsBackToDefault() {
        assertEquals(FrameRateLimit.FPS_45, FrameRateLimit.fromFps(45))
        assertEquals(FrameRateLimit.DEFAULT, FrameRateLimit.fromFps(0))
    }
}
