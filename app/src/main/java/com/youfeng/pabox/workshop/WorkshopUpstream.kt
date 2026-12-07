package com.youfeng.pabox.workshop

import android.util.Log
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit.SECONDS

/** Address and TLS name are independent. HTTP Host always remains the Valve origin. */
internal object WorkshopUpstream {
    private const val AKAMAI_NAME = "steamstore-a.akamaihd.net"
    private data class Edge(val address: String, val tlsName: String)

    private val community = Edge("steamcommunity.rmbgame.net", AKAMAI_NAME)
    private val edges = mapOf(
        "steamcommunity.com" to community,
        "www.steamcommunity.com" to community,
        "community.steamstatic.com" to Edge("steamstatic.rmbgame.net", "community.steamstatic.com"),
        "avatars.steamstatic.com" to Edge("steamimage.rmbgame.net", AKAMAI_NAME),
        "cdn.akamai.steamstatic.com" to Edge("steamimage.rmbgame.net", AKAMAI_NAME),
        "community.akamai.steamstatic.com" to Edge("steamimage.rmbgame.net", AKAMAI_NAME),
        "avatars.akamai.steamstatic.com" to Edge("steamimage.rmbgame.net", AKAMAI_NAME),
        "store.akamai.steamstatic.com" to Edge("steamimage.rmbgame.net", AKAMAI_NAME),
    )
    val hosts: Set<String> = edges.keys

    private class Delivery : EventListener() {
        var started = false
        override fun requestHeadersStart(call: Call) { started = true }
    }

    private val direct = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .connectTimeout(5, SECONDS)
        .readTimeout(25, SECONDS)
        .dns(object : Dns {
            override fun lookup(hostname: String) = WorkshopRoute.resolve(hostname)
        })
        .eventListenerFactory { call -> call.request().tag(Delivery::class.java) ?: EventListener.NONE }
        .build()

    private val clients by lazy {
        edges.values.distinct().associateWith { edge ->
            direct.newBuilder()
                .connectionPool(ConnectionPool())
                .protocols(listOf(Protocol.HTTP_1_1))
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> = WorkshopRoute.resolve(edge.address)
                })
                .build()
        }
    }
    private val readMethods = setOf("GET", "HEAD", "OPTIONS")
    private val unavailable = setOf(403, 404, 421, 502, 503, 504)
    private val reportedEdges = ConcurrentHashMap.newKeySet<String>()

    fun execute(request: Request): Response {
        val host = request.url.host
        val edge = edges.getValue(host)
        val delivery = Delivery()
        val readOnly = request.method in readMethods
        val mirrored = request.newBuilder()
            .url(request.url.newBuilder().host(edge.tlsName).build())
            .header("Host", host)
            .tag(Delivery::class.java, delivery)
            .build()
        try {
            val response = clients.getValue(edge).newCall(mirrored).execute()
            if (!readOnly || response.code !in unavailable) {
                if (response.isSuccessful && reportedEdges.add(host)) Log.d("WorkshopProxy", "Workshop edge connected: $host")
                return response
            }
            response.close()
        } catch (failure: IOException) {
            if (!readOnly && delivery.started) throw failure
        }
        return direct.newCall(request).execute()
    }
}
