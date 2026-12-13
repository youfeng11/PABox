package com.youfeng.pabox.workshop

import android.util.Log
import com.youfeng.pabox.steam.runtime.SteamDownloadRoutes
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit.NANOSECONDS
import java.util.concurrent.TimeUnit.SECONDS

/** Serves public updater files to the native client from Valve's HTTPS endpoints. */
internal object SteamUpdateRelay {
    const val PATH = "/steam-update"
    private const val TAG = "SteamRuntime"
    private const val MIN_RATE = 96 * 1024
    private const val MIN_REMAINING = 256 * 1024L
    private val speedWindow = SECONDS.toNanos(12)
    private val filename = Regex("[A-Za-z0-9_][A-Za-z0-9_.-]{0,239}")
    private val rangeHeader = Regex("bytes=(?:[0-9]+-[0-9]*|-[0-9]+)")
    private val contentRange = Regex("""bytes (\d+)-(\d+)/(\d+)""")
    private val responseHeaders = listOf("Content-Length", "Content-Range", "Accept-Ranges", "Content-Type")

    private data class Bytes(val start: Long, val end: Long, val total: Long) {
        fun request() = "bytes=$start-$end"
    }

    private data class Transfer(val nextByte: Long, val rate: Long = -1)

    fun handles(target: String): Boolean = target.startsWith("$PATH/")

    fun serve(method: String, target: String, input: InputStream, output: OutputStream) {
        val file = target.removePrefix("$PATH/")
        if (!filename.matches(file)) {
            error(output, "404 Not Found")
            return
        }
        var range: String? = null
        var headers = 0
        while (true) {
            val line = input.readWorkshopLine()
            if (line.isEmpty()) break
            if (++headers > 64) throw IOException("Too many Steam update request headers")
            if (line.substringBefore(':').equals("Range", ignoreCase = true)) {
                range = line.substringAfter(':').trim()
                if (!rangeHeader.matches(range)) {
                    error(output, "416 Range Not Satisfiable")
                    return
                }
            }
        }

        val probeOffset = if (file.startsWith("bins_linuxarm64") && method == "GET") 1024L * 1024 else null
        val addresses = SteamDownloadRoutes.addresses(file, probeOffset)
        var missing = true
        for (address in addresses) {
            val connection = open(address, method, range)
            var responseStarted = false
            try {
                val code = connection.responseCode
                val status = when (code) {
                    HttpURLConnection.HTTP_OK -> "200 OK"
                    HttpURLConnection.HTTP_PARTIAL -> "206 Partial Content"
                    HttpURLConnection.HTTP_NOT_FOUND -> continue
                    else -> {
                        missing = false
                        continue
                    }
                }
                val response = buildString {
                    append("HTTP/1.1 $status\r\nConnection: close\r\n")
                    for (name in responseHeaders) {
                        val value = connection.getHeaderField(name) ?: continue
                        append("$name: $value\r\n")
                    }
                    append("\r\n")
                }
                responseStarted = true
                output.write(response.toByteArray(Charsets.US_ASCII))
                if (method == "GET") {
                    val bytes = if (".zip" in file) responseBytes(connection, code) else null
                    if (bytes == null || bytes.end - bytes.start < MIN_REMAINING) {
                        connection.inputStream.use { it.copyTo(output, 64 * 1024) }
                    } else {
                        relayArchive(addresses, address, connection, bytes, output)
                    }
                }
                if (file.startsWith("steam_client_")) {
                    Log.i(TAG, "Steam updater manifest relayed from ${connection.url.host}")
                }
                return
            } catch (failure: IOException) {
                if (responseStarted) throw failure
                missing = false
            } finally {
                connection.disconnect()
            }
        }
        error(output, if (missing) "404 Not Found" else "502 Bad Gateway")
    }

    private fun open(address: String, method: String, range: String?): HttpURLConnection =
        (URL(address).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5_000
            readTimeout = 25_000
            instanceFollowRedirects = false
            setRequestProperty("Accept-Encoding", "identity")
            range?.let { setRequestProperty("Range", it) }
        }

    private fun responseBytes(connection: HttpURLConnection, status: Int): Bytes? {
        val encoding = connection.contentEncoding
        if (encoding != null && !encoding.equals("identity", ignoreCase = true)) return null
        val length = connection.contentLengthLong
        if (status == HttpURLConnection.HTTP_OK) return if (length > 0) Bytes(0, length - 1, length) else null
        val fields = contentRange.matchEntire(connection.getHeaderField("Content-Range").orEmpty()) ?: return null
        val start = fields.groupValues[1].toLongOrNull() ?: return null
        val end = fields.groupValues[2].toLongOrNull() ?: return null
        val total = fields.groupValues[3].toLongOrNull() ?: return null
        if (start > end || end >= total || (length >= 0 && length != end - start + 1)) return null
        return Bytes(start, end, total)
    }

    private fun relayArchive(
        addresses: List<String>, initialAddress: String, initial: HttpURLConnection, bytes: Bytes, output: OutputStream
    ) {
        var transfer = transfer(initial, bytes, output, watchSpeed = true)
        if (transfer.nextByte > bytes.end) return
        var bestAddress = initialAddress
        var bestRate = transfer.rate
        Log.i(TAG, "Steam updater switching from ${initial.url.host} at byte ${transfer.nextByte}")

        for (address in addresses) {
            if (address == initialAddress) continue
            val remaining = bytes.copy(start = transfer.nextByte)
            val connection = resume(address, remaining) ?: continue
            Log.i(TAG, "Steam updater resumed from ${connection.url.host} at byte ${remaining.start}")
            transfer = transfer(connection, remaining, output, watchSpeed = true)
            if (transfer.nextByte > bytes.end) {
                SteamDownloadRoutes.rememberSuccessfulAddress(address)
                return
            }
            if (transfer.rate > bestRate) {
                bestAddress = address
                bestRate = transfer.rate
            }
        }
        val remaining = bytes.copy(start = transfer.nextByte)
        val connection = resume(bestAddress, remaining) ?: throw IOException("No Valve source can resume the update")
        if (transfer(connection, remaining, output, watchSpeed = false).nextByte <= bytes.end) {
            throw IOException("Valve source closed before the update was complete")
        }
    }

    private fun resume(address: String, bytes: Bytes): HttpURLConnection? {
        val connection = open(address, "GET", bytes.request())
        try {
            if (connection.responseCode == HttpURLConnection.HTTP_PARTIAL &&
                responseBytes(connection, HttpURLConnection.HTTP_PARTIAL) == bytes
            ) return connection
        } catch (_: IOException) {
            // Try another Valve endpoint with the same byte range.
        }
        connection.disconnect()
        return null
    }

    private fun transfer(connection: HttpURLConnection, bytes: Bytes, output: OutputStream, watchSpeed: Boolean): Transfer {
        var next = bytes.start
        try {
            val input = try {
                connection.inputStream
            } catch (_: IOException) {
                return Transfer(next)
            }
            val buffer = ByteArray(64 * 1024)
            var since = System.nanoTime()
            var previous = next
            while (next <= bytes.end) {
                val count = try {
                    input.read(buffer, 0, minOf(buffer.size.toLong(), bytes.end - next + 1).toInt())
                } catch (_: IOException) {
                    return Transfer(next)
                }
                if (count < 0) return Transfer(next)
                output.write(buffer, 0, count)
                next += count
                if (watchSpeed && bytes.end - next + 1 > MIN_REMAINING) {
                    val now = System.nanoTime()
                    val elapsed = now - since
                    if (elapsed >= speedWindow) {
                        val rate = (next - previous) * 1_000 / NANOSECONDS.toMillis(elapsed)
                        if (rate < MIN_RATE) return Transfer(next, rate)
                        previous = next
                        since = now
                    }
                }
            }
            return Transfer(next)
        } finally {
            connection.disconnect()
        }
    }

    private fun error(output: OutputStream, status: String) {
        output.write("HTTP/1.1 $status\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
    }
}
