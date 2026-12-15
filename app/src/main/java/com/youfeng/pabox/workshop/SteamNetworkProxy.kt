package com.youfeng.pabox.workshop

import android.content.Context
import android.util.Base64
import android.util.Log
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Loopback transport for Steam updates and the in-container browser. */
internal class SteamNetworkProxy private constructor(
    private val server: ServerSocket,
    private val bridge: WorkshopHttpBridge?,
) : AutoCloseable {
    private val routes = object : LinkedHashMap<String, WorkshopRoute>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, WorkshopRoute>?) = size > 32
    }
    private val connections = ConcurrentHashMap.newKeySet<Socket>()
    private val workers = ThreadPoolExecutor(0, 32, 20, TimeUnit.SECONDS, SynchronousQueue()) { task ->
        Thread(task, "workshop-tunnel").apply { isDaemon = true }
    }

    init {
        thread(name = "workshop-listener", isDaemon = true) {
            while (!server.isClosed) {
                val browser = try {
                    server.accept()
                } catch (failure: IOException) {
                    if (!server.isClosed) Log.w(TAG, "Workshop listener stopped", failure)
                    break
                }
                connections.add(browser)
                try {
                    workers.execute { handle(browser) }
                } catch (_: RejectedExecutionException) {
                    release(browser)
                }
            }
        }
    }

    val updateUrl: String
        get() = "http://127.0.0.1:${server.localPort}${SteamUpdateRelay.PATH}"

    val pacUrl: String
        get() {
            val script = """
                function FindProxyForURL(url, host) {
                    if (url.indexOf('https://') === 0 && (${WorkshopRoute.pacHostCondition()}))
                        return 'PROXY 127.0.0.1:${server.localPort}; DIRECT';
                    return 'DIRECT';
                }
            """.trimIndent()
            return "data:application/x-ns-proxy-autoconfig;base64," +
                Base64.encodeToString(script.toByteArray(Charsets.US_ASCII), Base64.NO_WRAP)
        }

    private fun handle(browser: Socket) {
        try {
            browser.soTimeout = 5_000
            val input = browser.getInputStream()
            val output = browser.getOutputStream()
            val line = input.readWorkshopLine().split(' ')
            val authority = line.getOrNull(1).orEmpty()
            if (line.size == 3 && line[2] in workshopHttpVersions &&
                (line[0] == "GET" || line[0] == "HEAD") && SteamUpdateRelay.handles(authority)
            ) {
                SteamUpdateRelay.serve(line[0], authority, input, output)
                return
            }
            val host = authority.removeSuffix(":${WorkshopRoute.PORT}")
            if (line.size != 3 || line[0] != "CONNECT" || authority == host || !WorkshopRoute.accepts(host) ||
                line[2] !in workshopHttpVersions
            ) {
                output.write(forbidden)
                return
            }
            var lineCount = 0
            while (input.readWorkshopLine().isNotEmpty()) {
                if (++lineCount > 64) throw IOException("Too many CONNECT headers")
            }

            if (bridge != null && bridge.handles(host)) {
                browser.soTimeout = 30_000
                output.write(connected)
                bridge.serve(host, browser)
                return
            }

            val upstream = try {
                val route = synchronized(routes) { routes.getOrPut(host) { WorkshopRoute(host) } }
                route.connect()
            } catch (_: IOException) {
                Log.d(TAG, "No Workshop route available")
                output.write(unavailable)
                return
            }
            connections.add(upstream)
            try {
                if (server.isClosed) return
                upstream.soTimeout = 60_000
                browser.soTimeout = 60_000
                output.write(connected)
                Log.d(TAG, "Workshop TLS tunnel connected")
                // The byte streams carry the original browser-to-Steam TLS session.
                thread(name = "workshop-upload", isDaemon = true) {
                    try {
                        input.copyTo(upstream.getOutputStream())
                        upstream.shutdownOutput()
                    } catch (_: IOException) {
                        release(upstream)
                    }
                }
                upstream.getInputStream().copyTo(output)
            } finally {
                release(upstream)
            }
        } catch (_: IOException) {
            // Browser navigation and shutdown can close either end.
        } finally {
            release(browser)
        }
    }

    private fun Closeable.closeSocket() {
        try {
            close()
        } catch (failure: IOException) {
            Log.w(TAG, "Failed to close proxy socket", failure)
        }
    }

    private fun release(socket: Socket) {
        if (connections.remove(socket)) socket.closeSocket()
    }

    override fun close() {
        server.closeSocket()
        workers.shutdownNow()
        for (socket in connections) release(socket)
    }

    companion object {
        private const val TAG = "WorkshopProxy"
        private val connected = "HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray(Charsets.US_ASCII)
        private val forbidden = "HTTP/1.1 403 Forbidden\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
            .toByteArray(Charsets.US_ASCII)
        private val unavailable = "HTTP/1.1 502 Bad Gateway\r\nConnection: close\r\nContent-Length: 0\r\n\r\n"
            .toByteArray(Charsets.US_ASCII)

        fun start(context: Context, session: Path): SteamNetworkProxy {
            val bridge = try {
                Files.deleteIfExists(session.resolve("workshop-trusted"))
                val helper = File(context.applicationInfo.nativeLibraryDir, "libpabox_workshop_certutil.so")
                if (!helper.canExecute()) throw IOException("The NSS helper is unavailable")
                val tls = WorkshopTls.prepare(session.resolve("workshop-ca.der"))
                WorkshopHttpBridge(tls, session.resolve("workshop-trusted"))
            } catch (failure: Exception) {
                Log.w(TAG, "Workshop HTTPS forwarding unavailable: ${failure.javaClass.simpleName}")
                null
            }
            return SteamNetworkProxy(ServerSocket(0, 32, InetAddress.getByName("127.0.0.1")), bridge)
        }
    }
}
