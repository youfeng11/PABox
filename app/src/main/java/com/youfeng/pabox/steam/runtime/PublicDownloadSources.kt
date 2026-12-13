package com.youfeng.pabox.steam.runtime

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeUnit.SECONDS

internal data class PublicDownloadSource(val address: String, val accept: String = "")

private val githubHosts = setOf(
    "github.com", "api.github.com", "raw.githubusercontent.com", "codeload.github.com",
    "gist.github.com", "gist.githubusercontent.com",
)

internal fun githubDownloadSources(
    origin: String, accept: String, publicUrl: String
): List<PublicDownloadSource> {
    if (!isPublicGitHubUrl(origin)) return emptyList()
    val direct = if (isPublicGitHubUrl(publicUrl)) PublicDownloadSource(publicUrl) else PublicDownloadSource(origin, accept)
    return listOf(
        PublicDownloadSource("https://gh-proxy.com/${direct.address}", direct.accept),
        direct,
        PublicDownloadSource(origin, accept),
    ).distinct()
}

private fun isPublicGitHubUrl(address: String): Boolean = try {
    val url = URL(address)
    url.protocol == "https" && url.host.lowercase() in githubHosts && url.userInfo == null &&
        url.query == null && url.ref == null && (url.port == -1 || url.port == 443)
} catch (_: IOException) {
    false
}

internal fun fastestDownloadSource(
    sources: List<PublicDownloadSource>, offset: Long, bytes: Int, requireRange: Boolean
): PublicDownloadSource? {
    val workers = Executors.newFixedThreadPool(sources.size)
    val results = ExecutorCompletionService<PublicDownloadSource?>(workers)
    try {
        sources.forEach { source -> results.submit { source.takeIf { sample(source, offset, bytes, requireRange) } } }
        val deadline = System.nanoTime() + SECONDS.toNanos(7)
        repeat(sources.size) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0L) return null
            val result = results.poll(remaining, NANOSECONDS) ?: return null
            result.get()?.let { return it }
        }
        return null
    } finally {
        workers.shutdownNow()
    }
}

private fun sample(source: PublicDownloadSource, offset: Long, bytes: Int, requireRange: Boolean): Boolean {
    val end = offset + bytes - 1
    val connection = (URL(source.address).openConnection() as HttpURLConnection).apply {
        connectTimeout = 6_000
        readTimeout = 6_000
        instanceFollowRedirects = true
        if (source.accept.isNotEmpty()) setRequestProperty("Accept", source.accept)
        setRequestProperty("Accept-Encoding", "identity")
        setRequestProperty("Range", "bytes=$offset-$end")
    }
    return try {
        val code = connection.responseCode
        val range = code == HttpURLConnection.HTTP_PARTIAL &&
            connection.getHeaderField("Content-Range")?.startsWith("bytes $offset-$end/") == true
        if (connection.url.protocol != "https" ||
            (!range && (requireRange || offset != 0L || code != HttpURLConnection.HTTP_OK))
        ) return false
        val buffer = ByteArray(minOf(bytes, 16 * 1024))
        var remaining = bytes
        connection.inputStream.use { stream ->
            while (remaining > 0 && !Thread.currentThread().isInterrupted) {
                val count = stream.read(buffer, 0, minOf(remaining, buffer.size))
                if (count < 0) return false
                remaining -= count
            }
        }
        remaining == 0
    } catch (_: IOException) {
        false
    } finally {
        connection.disconnect()
    }
}
