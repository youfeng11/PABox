package com.youfeng.pabox.workshop

import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.GeneralSubtree
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.NameConstraints
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

internal object WorkshopTls {
    fun prepare(certificate: Path): SSLContext {
        val random = SecureRandom()
        val generator = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"), random)
        }
        val authorityKey = generator.generateKeyPair()
        val serverKey = generator.generateKeyPair()
        val now = System.currentTimeMillis()
        val start = Date(now - TimeUnit.HOURS.toMillis(1))
        val end = Date(now + TimeUnit.DAYS.toMillis(30))
        val issuer = X500Name("CN=PABox Workshop")
        val names = WorkshopUpstream.hosts.map { GeneralName(GeneralName.dNSName, it) }.toTypedArray()
        val server = X500Name("CN=steamcommunity.com")
        val converter = JcaX509CertificateConverter()
        val authority = converter.getCertificate(
            JcaX509v3CertificateBuilder(issuer, BigInteger(120, random).setBit(120), start, end, issuer, authorityKey.public)
                .addExtension(Extension.basicConstraints, true, BasicConstraints(0))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign))
                .addExtension(Extension.nameConstraints, true, NameConstraints(names.map(::GeneralSubtree).toTypedArray(), null))
                .build(JcaContentSignerBuilder("SHA256withECDSA").build(authorityKey.private)),
        )
        val leaf = converter.getCertificate(
            JcaX509v3CertificateBuilder(issuer, BigInteger(120, random).setBit(120), start, end, server, serverKey.public)
                .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
                .addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
                .addExtension(Extension.subjectAlternativeName, false, GeneralNames(names))
                .build(JcaContentSignerBuilder("SHA256withECDSA").build(authorityKey.private)),
        )
        val password = CharArray(0)
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("workshop", serverKey.private, password, arrayOf<X509Certificate>(leaf, authority))
        }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(store, password)
        }
        val tls = SSLContext.getInstance("TLS").apply { init(managers.keyManagers, null, random) }
        Files.write(certificate, authority.encoded)
        return tls
    }
}
