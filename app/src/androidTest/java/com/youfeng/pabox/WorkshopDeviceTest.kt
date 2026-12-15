package com.youfeng.pabox

import androidx.test.platform.app.InstrumentationRegistry
import com.youfeng.pabox.workshop.SteamNetworkProxy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

class WorkshopDeviceTest {
    @Test fun proxyPreparesItsCertificateWithTheInstalledHelper() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val session = Files.createTempDirectory(context.cacheDir.toPath(), "workshop-test-")
        try {
            assertTrue(File(context.applicationInfo.nativeLibraryDir, "libpabox_workshop_certutil.so").canExecute())
            SteamNetworkProxy.start(context, session).use {
                val certificate = Files.newInputStream(session.resolve("workshop-ca.der")).use { input ->
                    CertificateFactory.getInstance("X.509").generateCertificate(input) as X509Certificate
                }
                certificate.checkValidity()
                certificate.verify(certificate.publicKey)
                assertTrue("2.5.29.30" in certificate.criticalExtensionOIDs)
                // Only Steam's NSS import can mark the certificate as trusted.
                assertFalse(Files.exists(session.resolve("workshop-trusted")))
            }
        } finally {
            session.toFile().deleteRecursively()
        }
    }
}
