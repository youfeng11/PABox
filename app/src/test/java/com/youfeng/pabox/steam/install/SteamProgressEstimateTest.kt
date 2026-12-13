package com.youfeng.pabox.steam.install

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SteamProgressEstimateTest {
    @Test
    fun usesTheRecentRateAndDropsAnEstimateWhenProgressStalls() {
        val estimate = SteamProgressEstimate()
        estimate.update(20, 0)
        estimate.update(22, 5_000)
        assertEquals(0L, estimate.remainingMillis(5_000))

        estimate.update(25, 10_000)
        assertEquals(150_000L, estimate.remainingMillis(10_000))

        estimate.update(30, 13_000)
        assertTrue(estimate.remainingMillis(13_000) < 150_000)
        estimate.update(30, 22_000)
        assertEquals(0L, estimate.remainingMillis(25_000))
    }

    @Test
    fun doesNotProjectAnInstallCreditOrAProgressReset() {
        val estimate = SteamProgressEstimate()
        estimate.update(0, 0)
        estimate.update(1, 1_000)
        estimate.update(87, 2_000)
        assertEquals(0L, estimate.remainingMillis(2_000))

        estimate.update(89, 5_000)
        estimate.update(92, 9_000)
        assertEquals(11_200L, estimate.remainingMillis(9_000))

        estimate.update(3, 10_000)
        assertEquals(0L, estimate.remainingMillis(10_000))
    }

    @Test
    fun needsMultipleCompletedLaunchesAndUsesTheMedian() {
        assertEquals(0L, SteamProgressEstimate.typicalDuration(70_000, 0, 0))
        assertEquals(65_000L, SteamProgressEstimate.typicalDuration(70_000, 60_000, 0))
        assertEquals(70_000L, SteamProgressEstimate.typicalDuration(200_000, 70_000, 60_000))
    }
}
