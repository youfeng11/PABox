package com.youfeng.pabox.steam.runtime

import com.github.luben.zstd.ZstdOutputStream
import com.youfeng.pabox.steam.installResource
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
            Item("sample-guest", "translator"), Item(library, "library"),
            Item("guest-libs/libexample.so.1", link = "../$library")
        )
        assertEquals(3, SteamRuntimeProvisioner.extractBundledRuntime(bytes, root, BooleanSupplier { false }))
        assertEquals("translator", String(Files.readAllBytes(root.resolve("sample-guest"))))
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
    fun wrongEntrySizeNeverReplacesExistingFile() {
        val root = temporary.newFolder().toPath()
        val file = Files.write(root.resolve("lib"), byteArrayOf(42))
        for (size in listOf(2L, 4L)) {
            assertThrows(IOException::class.java) {
                ByteArrayInputStream(byteArrayOf(1, 2, 3)).installResource(file, size)
            }
            assertArrayEquals(byteArrayOf(42), Files.readAllBytes(file))
            assertEquals(1L, Files.list(root).use { it.count() })
        }
    }

    @Test
    fun interruptedReplacementKeepsPreviousFileAndRemovesTemporaryData() {
        val root = temporary.newFolder().toPath()
        val library = root.resolve("library")
        Files.write(library, byteArrayOf(42))
        val data = "abc".repeat(100_000)
        var checks = 0
        assertThrows(InterruptedException::class.java) {
            SteamRuntimeProvisioner.extractBundledRuntime(
                tar(Item("library", data)), root, BooleanSupplier { ++checks > 1 }
            )
        }
        assertArrayEquals(byteArrayOf(42), Files.readAllBytes(library))
        assertEquals(1L, Files.list(root).use { it.count() })
        val bytes = tar(Item("library", data), Item("next", "end"))
        assertEquals(2, SteamRuntimeProvisioner.extractBundledRuntime(bytes, root, BooleanSupplier { false }))
        assertEquals(data, String(Files.readAllBytes(library)))
        assertEquals("end", String(Files.readAllBytes(root.resolve("next"))))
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

    @Test
    fun fexInstallRepairsPartialFilesAndReusesCompleteRuntime() {
        val root = temporary.newFolder().toPath()
        val expected = mapOf("FEX" to 3L, "FEXServer" to 6L, "x64/libGL.so.1" to 2L)
        val complete = arrayOf(Item("FEX", "exe"), Item("FEXServer", "server"), Item("x64/libGL.so.1", "gl"))
        fun bundle(vararg items: Item): ByteArrayInputStream {
            val bytes = ByteArrayOutputStream()
            ZstdOutputStream(bytes).use { tar(*items).copyTo(it) }
            return ByteArrayInputStream(bytes.toByteArray())
        }
        val active = BooleanSupplier { false }
        assertThrows(IOException::class.java) {
            FexRuntime.install(root, expected, active) { bundle(complete.first()) }
        }
        val target = root.resolve(FexRuntime.BUNDLE)
        assertFalse(Files.exists(target.resolve(".ready")))
        FexRuntime.install(root, expected, active) { bundle(*complete) }
        assertTrue(Files.isSameFile(target.resolve("x64/libGL.so.1"), target.resolve("x64/libOpenGL.so.0")))
        FexRuntime.install(root, expected, active) { error("Unexpected re-extraction") }
        Files.write(target.resolve("FEXServer"), byteArrayOf(0))
        FexRuntime.install(root, expected, active) { bundle(*complete) }
        assertEquals(6L, Files.size(target.resolve("FEXServer")))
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
