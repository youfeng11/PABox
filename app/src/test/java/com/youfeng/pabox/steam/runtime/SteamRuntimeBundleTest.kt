package com.youfeng.pabox.steam.runtime

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.util.function.BooleanSupplier

class SteamRuntimeBundleTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun extractsSharedLibrariesWithoutChangingSteamProfile() {
        val root = temporary.newFolder().toPath()
        val profile = root.resolve("profile/Steam/config/loginusers.vdf")
        Files.createDirectories(profile.parent)
        Files.write(profile, byteArrayOf(1, 2, 3))
        val library = ".pabox-library-data/${"a".repeat(64)}-493/libexample.so.1"
        val bytes = tar(
            Item("box64-linux", "translator"), Item(library, "library"),
            Item("guest-libs/libexample.so.1", link = "../$library")
        )
        assertEquals(3, SteamRuntimeProvisioner.extractBundledRuntime(bytes, root, BooleanSupplier { false }))
        assertEquals("translator", String(Files.readAllBytes(root.resolve("box64-linux"))))
        assertTrue(Files.isSymbolicLink(root.resolve("guest-libs/libexample.so.1")))
        assertTrue(Files.isSameFile(root.resolve(library), root.resolve("guest-libs/libexample.so.1")))
        assertArrayEquals(byteArrayOf(1, 2, 3), Files.readAllBytes(profile))
    }

    @Test
    fun rejectsPathsAndLinksOutsideTheRuntime() {
        for (item in listOf(Item("../escape", "data"), Item("bad-link", link = "../../escape"))) {
            val root = temporary.newFolder().toPath()
            assertThrows(IOException::class.java) {
                SteamRuntimeProvisioner.extractBundledRuntime(tar(item), root, BooleanSupplier { false })
            }
            assertFalse(Files.exists(root.parent.resolve("escape")))
        }
    }

    @Test
    fun resumesAnInterruptedExtraction() {
        val root = temporary.newFolder().toPath()
        var checked = 0
        val items = arrayOf(Item("one", "first"), Item("two", "second"))
        assertThrows(InterruptedException::class.java) {
            SteamRuntimeProvisioner.extractBundledRuntime(tar(*items), root, BooleanSupplier { ++checked > 1 })
        }
        assertTrue(Files.exists(root.resolve("one")))
        assertFalse(Files.exists(root.resolve("two")))
        assertEquals(2, SteamRuntimeProvisioner.extractBundledRuntime(tar(*items), root, BooleanSupplier { false }))
        assertEquals("second", String(Files.readAllBytes(root.resolve("two"))))
    }

    private data class Item(val name: String, val text: String = "", val link: String? = null)

    private fun tar(vararg items: Item): ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        TarArchiveOutputStream(bytes).use { tar ->
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX)
            for (item in items) {
                val entry = if (item.link == null) TarArchiveEntry(item.name)
                else TarArchiveEntry(item.name, TarConstants.LF_SYMLINK).apply { linkName = item.link }
                val data = item.text.toByteArray()
                entry.mode = 493
                if (item.link == null) entry.size = data.size.toLong()
                tar.putArchiveEntry(entry)
                if (item.link == null) tar.write(data)
                tar.closeArchiveEntry()
            }
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }
}
