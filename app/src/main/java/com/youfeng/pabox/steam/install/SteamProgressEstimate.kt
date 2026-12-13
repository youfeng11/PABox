package com.youfeng.pabox.steam.install

import java.util.ArrayDeque

/** Estimates remaining work from recent, advancing progress updates. */
class SteamProgressEstimate {
    private data class Sample(val at: Long, val percent: Int)

    private val samples = ArrayDeque<Sample>()

    fun reset() {
        samples.clear()
    }

    fun update(percent: Int, now: Long) {
        val last = samples.peekLast()
        if (last != null) {
            if (percent == last.percent) return
            val interval = now - last.at
            // Steam can credit previously installed files in one step.
            if (percent < last.percent || interval >= STALE_MILLIS ||
                (percent - last.percent >= 25 && interval <= MIN_OBSERVATION_MILLIS)
            ) {
                reset()
            }
        }
        while (samples.isNotEmpty() && now - samples.first.at > WINDOW_MILLIS) {
            samples.removeFirst()
        }
        samples.addLast(Sample(now, percent))
    }

    fun remainingMillis(now: Long): Long {
        if (samples.size < 3) return 0
        val first = samples.first
        val last = samples.last
        val age = now - last.at
        val span = last.at - first.at
        val advance = last.percent - first.percent
        if (age >= STALE_MILLIS || span < MIN_OBSERVATION_MILLIS || advance < 2 || last.percent >= 99) {
            return 0
        }
        return (span * (100L - last.percent) / advance - age).coerceAtLeast(0L)
    }

    companion object {
        private const val WINDOW_MILLIS = 30_000L
        private const val STALE_MILLIS = 12_000L
        private const val MIN_OBSERVATION_MILLIS = 4_000L

        @JvmStatic
        fun typicalDuration(latest: Long, previous: Long, earlier: Long): Long {
            if (latest <= 0 || previous <= 0) return 0
            if (earlier <= 0) return (latest + previous) / 2
            return maxOf(minOf(latest, previous), minOf(maxOf(latest, previous), earlier))
        }
    }
}
