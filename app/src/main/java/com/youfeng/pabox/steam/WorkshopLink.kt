package com.youfeng.pabox.steam

import java.net.URI
import java.net.URISyntaxException

/** A game link is passed to the Steam command pipe as one HTTPS URL. */
internal object WorkshopLink {
    fun normalize(value: String): String? {
        if (value.length !in 1..2048 || value.any { it !in '!'..'~' }) return null
        val uri = try {
            URI(value)
        } catch (_: URISyntaxException) {
            return null
        }
        if (uri.scheme !in setOf("http", "https") || uri.rawAuthority != "steamcommunity.com") return null
        val query = uri.rawQuery.orEmpty().split('&')
        fun single(key: String) = query.singleOrNull { it.startsWith("$key=") }?.substringAfter('=')
        when (uri.rawPath.removeSuffix("/")) {
            "/app/233450/workshop" -> Unit
            "/workshop/browse", "/sharedfiles/browse" -> if (single("appid") != "233450") return null
            "/sharedfiles/filedetails", "/workshop/filedetails" -> {
                val id = single("id") ?: return null
                if (id.isEmpty() || !id.all { it in '0'..'9' } || id.toULongOrNull() == null) return null
            }
            else -> return null
        }
        // Keep Steam's percent-encoded tags, search terms and item IDs intact.
        return "https:" + value.substringAfter(':')
    }
}
