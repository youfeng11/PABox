package com.youfeng.pabox.steam.runtime

import android.util.Log
import java.net.URL

/** Orders Valve's public update endpoints by a short range download. */
internal object SteamDownloadRoutes {
    const val ORIGIN = "https://client-update.steamstatic.com/"
    private val sources = listOf(
        ORIGIN,
        "https://client-update.akamai.steamstatic.com/",
        "https://client-update.fastly.steamstatic.com/",
    )
    const val PROBE_BYTES = 1024 * 1024
    private var preferred: String? = null

    @Synchronized
    fun rememberSuccessfulAddress(address: String) {
        sources.firstOrNull(address::startsWith)?.let { preferred = it }
    }

    @Synchronized
    fun addresses(file: String, probeOffset: Long? = null): List<String> {
        if (preferred == null && probeOffset != null) {
            val options = sources.map { PublicDownloadSource(it + file) }
            val winner = fastestDownloadSource(options, probeOffset, PROBE_BYTES, requireRange = true)
            preferred = winner?.address?.removeSuffix(file)
            if (winner != null) Log.i("SteamRuntime", "Selected Valve download source ${URL(winner.address).host}")
        }
        val first = preferred
        return (listOfNotNull(first) + sources.filter { it != first }).map { it + file }
    }
}
