package com.youfeng.pabox.workshop

import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERBitString
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.Certificate
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.ExtensionsGenerator
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.GeneralSubtree
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.NameConstraints
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x509.Time
import org.bouncycastle.asn1.x509.V3TBSCertificateGenerator
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import java.math.BigInteger
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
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
        val factory = CertificateFactory.getInstance("X.509")
        val algorithm = AlgorithmIdentifier(X9ObjectIdentifiers.ecdsa_with_SHA256)

        // Only the ASN.1 structures come from BC. Signing, parsing and TLS use the platform providers.
        fun issue(subject: X500Name, key: PublicKey, extensions: ExtensionsGenerator.() -> Unit): X509Certificate {
            val body = V3TBSCertificateGenerator().apply {
                setSerialNumber(ASN1Integer(BigInteger(120, random).setBit(120)))
                setIssuer(issuer)
                setSubject(subject)
                setStartDate(Time(start))
                setEndDate(Time(end))
                setSignature(algorithm)
                setSubjectPublicKeyInfo(SubjectPublicKeyInfo.getInstance(key.encoded))
                setExtensions(ExtensionsGenerator().apply(extensions).generate())
            }.generateTBSCertificate()
            val signature = Signature.getInstance("SHA256withECDSA").run {
                initSign(authorityKey.private, random)
                update(body.encoded)
                sign()
            }
            val encoded = Certificate(body, algorithm, DERBitString(signature)).encoded
            return factory.generateCertificate(encoded.inputStream()) as X509Certificate
        }

        val authority = issue(issuer, authorityKey.public) {
            addExtension(Extension.basicConstraints, true, BasicConstraints(0))
            addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign))
            addExtension(Extension.nameConstraints, true, NameConstraints(names.map(::GeneralSubtree).toTypedArray(), null))
        }
        val leaf = issue(server, serverKey.public) {
            addExtension(Extension.basicConstraints, true, BasicConstraints(false))
            addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
            addExtension(Extension.extendedKeyUsage, false, ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth))
            addExtension(Extension.subjectAlternativeName, false, GeneralNames(names))
        }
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
