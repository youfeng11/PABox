package com.youfeng.pabox.workshop

import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

/** Translates Workshop HTTPS only after the Steam profile has loaded its session certificate. */
internal class WorkshopHttpBridge(private val tls: SSLContext, private val ready: Path) {
    fun handles(host: String) = host in WorkshopUpstream.hosts && Files.isRegularFile(ready)

    fun serve(host: String, socket: Socket) {
        val local = tls.socketFactory.createSocket(socket, host, WorkshopRoute.PORT, true) as SSLSocket
        local.use {
            it.useClientMode = false
            it.startHandshake()
            exchange(host, BufferedInputStream(it.inputStream), BufferedOutputStream(it.outputStream))
        }
    }

    private fun exchange(host: String, input: InputStream, output: OutputStream) {
        val requestLine = input.readWorkshopLine().split(' ', limit = 3)
        if (requestLine.size != 3 || requestLine[2] !in workshopHttpVersions) throw IOException("Invalid Workshop request")
        val method = requestLine[0]
        val path = requestLine[1]
        val url = ("https://$host$path").toHttpUrlOrNull()
        val headers = input.readHeaders()
        if (method !in methods || !path.startsWith("/") || path.startsWith("//") ||
            headers.values("Host").singleOrNull()?.removeSuffix(":443") != host ||
            url == null || url.host != host || url.port != 443
        ) {
            output.status(400, "Bad Request")
            return
        }
        val lengths = headers.values("Content-Length")
        val length = if (lengths.isEmpty()) 0L else lengths.singleOrNull()?.toLongOrNull() ?: -1L
        if (length !in 0..MAX_BODY || headers["Transfer-Encoding"] != null || (length != 0L && method != "POST")) {
            output.status(400, "Unsupported Request Body")
            return
        }
        val bytes = ByteArray(length.toInt())
        var offset = 0
        while (offset < bytes.size) {
            val count = input.read(bytes, offset, bytes.size - offset)
            if (count < 0) throw EOFException()
            offset += count
        }
        val body = if (method == "POST") bytes.toRequestBody() else null
        val isCommunity = host == "steamcommunity.com" || host == "www.steamcommunity.com"
        val request = Request.Builder().url(url).method(method, body).apply {
            headers.forward { name, value ->
                if (isCommunity || (!name.equals("Cookie", true) && !name.equals("Authorization", true))) {
                    addHeader(name, value)
                }
            }
        }.build()
        val response = try {
            WorkshopUpstream.execute(request)
        } catch (_: IOException) {
            output.status(502, "Bad Gateway")
            return
        }
        response.use {
            output.write("HTTP/1.1 ${it.code} ${it.message}\r\n".toByteArray(Charsets.ISO_8859_1))
            it.headers.forward { name, value ->
                output.write("$name: $value\r\n".toByteArray(Charsets.ISO_8859_1))
            }
            output.write("Connection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
            if (method != "HEAD") it.body?.byteStream()?.copyTo(output)
            output.flush()
        }
    }

    private fun InputStream.readHeaders(): Headers {
        val headers = Headers.Builder()
        repeat(64) {
            val field = readWorkshopLine()
            if (field.isEmpty()) return headers.build()
            val split = field.indexOf(':')
            if (split <= 0) throw IOException("Invalid Workshop header")
            try {
                headers.add(field.substring(0, split), field.substring(split + 1).trim())
            } catch (failure: IllegalArgumentException) {
                throw IOException("Invalid Workshop header", failure)
            }
        }
        throw IOException("Too many Workshop headers")
    }

    private fun Headers.forward(emit: (String, String) -> Unit) {
        val connectionFields = values("Connection").flatMap { it.split(',') }.map { it.trim().lowercase() }
        for ((name, value) in this) {
            val normalized = name.lowercase()
            if (normalized !in hopByHop && normalized !in connectionFields) emit(name, value)
        }
    }

    private fun OutputStream.status(code: Int, reason: String) {
        write("HTTP/1.1 $code $reason\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII))
        flush()
    }

    companion object {
        private const val MAX_BODY = 2 * 1024 * 1024L
        private val methods = setOf("GET", "HEAD", "POST", "OPTIONS")
        private val hopByHop = setOf(
            "host", "connection", "proxy-connection", "keep-alive", "transfer-encoding",
            "proxy-authenticate", "proxy-authorization", "te", "trailer", "upgrade",
        )
    }
}

internal val workshopHttpVersions = setOf("HTTP/1.0", "HTTP/1.1")

internal fun InputStream.readWorkshopLine(): String {
    val line = StringBuilder()
    while (line.length < 16_384) {
        val value = read()
        if (value < 0) throw EOFException()
        if (value == '\r'.code && read() == '\n'.code) return line.toString()
        if (value !in 32..126 && value != '\t'.code) throw IOException("Invalid Workshop HTTP line")
        line.append(value.toChar())
    }
    throw IOException("Workshop headers too large")
}
