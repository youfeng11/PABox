package com.youfeng.pabox.workshop

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Selects a reachable address that can authenticate the original Steam hostname. */
internal class WorkshopRoute(private val host: String) {
    private var cached: InetAddress? = null
    private var refreshAt = 0L

    fun connect(): Socket {
        val address = select()
        try {
            return open(address)
        } catch (failure: IOException) {
            synchronized(this) { if (cached == address) cached = null }
            throw failure
        }
    }

    @Synchronized
    private fun select(): InetAddress {
        val now = System.nanoTime()
        cached?.takeIf { now - refreshAt < 0 }?.let { return it }
        val seen = hashSetOf<InetAddress>()
        for (addresses in dohCandidates(host)) {
            validated(addresses, seen)?.let { return remember(it) }
        }
        val names = if (isCommunity(host)) listOf(host, COMMUNITY_EDGE) else listOf(host)
        for (name in names) {
            val addresses = try {
                InetAddress.getAllByName(name).asList()
            } catch (_: IOException) {
                continue
            }
            validated(addresses, seen)?.let { return remember(it) }
        }
        throw IOException("No reachable Steam address passed TLS validation")
    }

    private fun remember(address: InetAddress): InetAddress {
        cached = address
        refreshAt = System.nanoTime() + TimeUnit.MINUTES.toNanos(5)
        return address
    }

    private fun validated(addresses: List<InetAddress>, seen: MutableSet<InetAddress>): InetAddress? {
        for (address in addresses) {
            if (!seen.add(address)) continue
            try {
                open(address).use { socket ->
                    val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                    (factory.createSocket(socket, host, PORT, true) as SSLSocket).use { tls ->
                        tls.sslParameters = tls.sslParameters.apply {
                            endpointIdentificationAlgorithm = "HTTPS"
                            serverNames = listOf(SNIHostName(host))
                        }
                        tls.startHandshake()
                    }
                }
                return address
            } catch (_: IOException) {
                // A different address may still serve Steam's certificate.
            }
        }
        return null
    }

    private fun open(address: InetAddress): Socket {
        val socket = Socket(Proxy.NO_PROXY)
        try {
            socket.soTimeout = 2_500
            socket.connect(InetSocketAddress(address, PORT), 2_500)
            return socket
        } catch (failure: IOException) {
            socket.close()
            throw failure
        }
    }

    companion object {
        const val PORT = 443
        private const val COMMUNITY_EDGE = "steamcommunity.rmbgame.net"

        private const val COMMUNITY_HOST = "steamcommunity.com"
        private val proxyHosts = setOf(COMMUNITY_HOST, "store.steampowered.com", "help.steampowered.com")
        private val proxySuffixes = listOf(".$COMMUNITY_HOST", ".steamstatic.com", ".steamusercontent.com")

        private fun isCommunity(host: String) =
            host == COMMUNITY_HOST || host.endsWith(".$COMMUNITY_HOST")

        fun accepts(host: String): Boolean =
            host.length in 1..253 && host.all { it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' } &&
                (host in proxyHosts || proxySuffixes.any(host::endsWith))

        fun pacHostCondition(): String =
            (proxyHosts.map { "host === '$it'" } + proxySuffixes.map { "dnsDomainIs(host, '$it')" })
                .joinToString(" || ")

        fun resolve(host: String): List<InetAddress> =
            dohCandidates(host).firstOrNull() ?: InetAddress.getAllByName(host).asList()

        private fun dohCandidates(host: String): Sequence<List<InetAddress>> = sequence {
            val preferred = if (isCommunity(host)) resolvers else resolvers.drop(2)
            for (resolver in preferred) {
                val addresses = try {
                    resolver.lookup(host)
                } catch (_: IOException) {
                    continue
                }
                if (addresses.isNotEmpty()) yield(addresses)
            }
        }

        private val bootstrap = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .callTimeout(2, TimeUnit.SECONDS)
            .build()
        private val resolvers = listOf(
            "cloudflare-dns.com" to "1.1.1.1",
            "dns.google" to "8.8.8.8",
            "doh.pub" to "1.12.12.12",
            "dns.alidns.com" to "223.5.5.5",
        ).map { (host, address) ->
            DnsOverHttps.Builder()
                .client(bootstrap)
                .url("https://$host/dns-query".toHttpUrl())
                .bootstrapDnsHosts(InetAddress.getByName(address))
                .build()
        }
    }
}
