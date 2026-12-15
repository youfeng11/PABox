package com.youfeng.pabox.workshop

import org.bouncycastle.asn1.ASN1OctetString
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.NameConstraints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.InetAddress
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory

class WorkshopTlsTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun workshopCertificateChainIsScopedToTheConfiguredHosts() {
        val certificate = temporary.newFile("workshop-ca.der")
        val server = WorkshopTls.prepare(certificate.toPath())
        val authority = certificate.inputStream().use {
            CertificateFactory.getInstance("X.509").generateCertificate(it) as X509Certificate
        }
        authority.checkValidity()
        authority.verify(authority.publicKey)
        assertEquals(0, authority.basicConstraints)
        val oid = Extension.nameConstraints.id
        assertTrue(oid in authority.criticalExtensionOIDs)
        val constraints = ASN1OctetString.getInstance(authority.getExtensionValue(oid)).octets
        val allowed = NameConstraints.getInstance(constraints).permittedSubtrees.map { it.base.name.toString() }
        assertEquals(WorkshopUpstream.hosts, allowed.toSet())

        val trustStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("workshop", authority)
        }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(trustStore)
        }
        val client = SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }
        val loopback = InetAddress.getLoopbackAddress()
        server.serverSocketFactory.createServerSocket(0, 1, loopback).use { listener ->
            listener.soTimeout = 5000
            val handshake = CompletableFuture.runAsync {
                (listener.accept() as SSLSocket).use {
                    it.soTimeout = 5000
                    it.startHandshake()
                }
            }
            (client.socketFactory.createSocket(loopback, listener.localPort) as SSLSocket).use {
                it.soTimeout = 5000
                it.startHandshake()
                val leaf = it.session.peerCertificates.first() as X509Certificate
                leaf.verify(authority.publicKey)
                assertEquals(-1, leaf.basicConstraints)
                assertEquals(listOf("1.3.6.1.5.5.7.3.1"), leaf.extendedKeyUsage)
                assertEquals(WorkshopUpstream.hosts, leaf.subjectAlternativeNames.map { name -> name[1] }.toSet())
            }
            handshake.get(5, TimeUnit.SECONDS)
        }
    }
}
