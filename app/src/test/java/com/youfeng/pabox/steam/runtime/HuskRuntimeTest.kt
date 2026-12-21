package com.youfeng.pabox.steam.runtime

import com.youfeng.pabox.steam.SessionCache
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.function.BooleanSupplier

class HuskRuntimeTest {
    @get:Rule val temporary = TemporaryFolder()
    private val root get() = temporary.root.toPath().resolve("steam-runtime")
    private fun install(cancel: Boolean = false) {
        HuskRuntime.install(root, BooleanSupplier { cancel }) {
            Files.newInputStream(Paths.get("src/main/assets/${HuskRuntime.BUNDLE}.tar.xz"))
        }
    }

    @Test fun cancelledUpgradeAndTruncatedLibraryDoNotDamageTheProfile() {
        val account = Files.createDirectories(root.resolve("profile/Steam/config")).resolve("loginusers.vdf")
        Files.write(account, byteArrayOf(11, 22))
        val libraries = root.resolve(HuskRuntime.BUNDLE)
        assertThrows(InterruptedException::class.java) { install(cancel = true) }
        assertFalse(Files.exists(libraries.resolve(".ready")))
        install()
        val libc = libraries.resolve("libc.so.6")
        assertEquals(1_777_664L, Files.size(libc))
        Files.createFile(libraries.resolve("cache-warm"))
        HuskRuntime.install(root, BooleanSupplier { false }) { error("Re-extracting a complete runtime") }
        Files.write(libc, byteArrayOf(1))
        install()
        assertEquals(1_777_664L, Files.size(libc))
        assertFalse(Files.exists(libraries.resolve("cache-warm")))
        assertArrayEquals(byteArrayOf(11, 22), Files.readAllBytes(account))
    }

    @Test fun rebindDoesNotLeaveStaleTemporaryPathsOrFollowGameLinks() {
        Files.createDirectory(root)
        val profile = Files.createDirectories(root.resolve("profile/Steam"))
        val original = Files.createFile(profile.resolve("test"))
        fun bind(): Path {
            val session = SessionCache.create(root)
            Files.createDirectory(session.resolve("shm"))
            HuskRuntime.bindSession(root, session)
            assertTrue(Files.isSameFile(root.resolve("tmp"), session))
            assertTrue(Files.isSameFile(root.resolve("dev/shm"), session.resolve("shm")))
            assertFalse(Files.readSymbolicLink(root.resolve("bin/bash")).isAbsolute)
            return session
        }
        val first = bind()
        Files.createSymbolicLink(first.resolve("game"), profile)
        val next = bind()
        SessionCache.release(first)
        assertTrue(Files.isSameFile(root.resolve("tmp"), next))
        SessionCache.release(next)
        assertFalse(Files.isSymbolicLink(root.resolve("tmp")))
        assertFalse(Files.isSymbolicLink(root.resolve("dev/shm")))
        assertTrue(Files.isRegularFile(original))
    }

    @Test fun desktopResolvesAllCertificateAliasesInsideGuestRoot() {
        Files.createDirectory(root)
        val ca = Files.createFile(root.resolve("ca-certificates.crt"))
        val session = SessionCache.create(root)
        repeat(2) {
            HuskRuntime.bindSession(root, session)
            for (name in listOf("etc/ssl/certs/ca-certificates.crt", "etc/ssl/ca-bundle.pem", "etc/pki/tls/cert.pem")) {
                assertTrue(Files.isSameFile(ca, root.resolve(name)))
                assertFalse(Files.readSymbolicLink(root.resolve(name)).isAbsolute)
            }
        }
    }

    @Test fun unmanagedDirectoryIsNotReplaced() {
        Files.createDirectories(root.resolve("tmp"))
        val keep = Files.createFile(root.resolve("tmp/user-file"))
        val session = SessionCache.create(root)
        assertThrows(IOException::class.java) { HuskRuntime.bindSession(root, session) }
        assertTrue(Files.isRegularFile(keep))
    }
}
