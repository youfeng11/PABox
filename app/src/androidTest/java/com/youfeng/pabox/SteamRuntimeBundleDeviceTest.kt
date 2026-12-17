package com.youfeng.pabox

import android.content.ContextWrapper
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.youfeng.pabox.steam.runtime.SteamClientInstall
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Properties
import java.util.function.BooleanSupplier

/** Cold-install check using only the packaged runtime, without a Steam client or network. */
class SteamRuntimeBundleDeviceTest {
    @Test
    fun upgradesSteamSdkWithoutReplacingTheClientDirectory() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "sdk-migration-")
        try {
            val home = root.resolve("profile")
            val old = Files.createDirectories(home.resolve("Steam/steamrt64"))
            val launcher = Files.createFile(old.resolve("pv-run.sh"))
            val link = Files.createDirectories(home.resolve(".steam")).resolve("sdk64")
            Files.createSymbolicLink(link, link.parent.relativize(old))
            val current = Files.createDirectories(home.resolve("Steam/linux64"))
            val elf = ByteArray(64)
            byteArrayOf(127, 69, 76, 70, 2, 1, 1).copyInto(elf)
            elf[16] = 3
            elf[18] = 62
            val client = Files.write(current.resolve("steamclient.so"), elf)
            repeat(2) {
                assertEquals("linux64", SteamClientInstall.prepareGameSdk(root))
                assertEquals(client.toRealPath(), link.resolve("steamclient.so").toRealPath())
                assertTrue(Files.isRegularFile(launcher))
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun upgradesTheWorkerWithoutReusingOldLibraries() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val files = Files.createTempDirectory(context.cacheDir.toPath(), "worker-upgrade-").toFile()
        val isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = files
        }
        try {
            val old = File(files, "steam-worker-v5").apply { mkdirs() }
            val names = listOf("ld-linux-aarch64.so.1", "libc.so.6", "libpridroid_worker_egl.so")
            for (name in names) File(old, name).writeText("old")
            val other = File(files, "keep").apply { writeText("keep") }
            Files.createSymbolicLink(File(old, "libGL.so.1").toPath(), other.toPath())

            val current = SteamRuntimeProvisioner.prepareDirectGraphics(isolated)
            assertEquals("steam-worker-v6", current.fileName.toString())
            for (name in names) {
                val bundled = context.assets.open("steam-worker-v6/$name").use { it.readBytes() }
                assertArrayEquals(bundled, Files.readAllBytes(current.resolve(name)))
            }
            assertTrue(Files.isSameFile(current.resolve("libGL.so.1"), current.resolve("libpridroid_worker_egl.so")))
            assertFalse(old.exists())
            assertEquals("keep", other.readText())
            val before = Files.getLastModifiedTime(current.resolve("libc.so.6"))
            assertEquals(current, SteamRuntimeProvisioner.prepareDirectGraphics(isolated))
            assertEquals(before, Files.getLastModifiedTime(current.resolve("libc.so.6")))
        } finally {
            files.deleteRecursively()
        }
    }

    @Test
    fun preparesAnIsolatedFreshRuntimeUsingOnlyBundledAssets() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val testRoot = File(context.cacheDir, "runtime-bundle-check-${System.nanoTime()}")
        val files = File(testRoot, "files").apply { mkdirs() }
        val isolated = object : ContextWrapper(context) {
            override fun getFilesDir() = files
        }
        try {
            val manifestBytes = context.assets.open("steam-runtime-1.json").use { it.readBytes() }
            val manifest = JSONObject(manifestBytes.toString(Charsets.UTF_8))
            val entries = manifest.getJSONArray("packages")
            val packages = (0 until entries.length()).map { entries.getJSONObject(it) }
            val client = packages.single { it.getString("format") == "valve-zip" }
            val index = Properties().apply {
                context.assets.open("steam-runtime-base/index.properties").use { load(it) }
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(manifestBytes)
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            assertEquals(digest, index.getProperty("manifest"))
            assertEquals("zstd", index.getProperty("compression"))
            assertEquals(packages.filter { it != client }.map { it.getString("sha256") }.toSet(),
                index.getProperty("packages").split(' ').toSet())
            assertTrue(context.assets.list("steam-client").isNullOrEmpty())
            val began = SystemClock.elapsedRealtime()
            val root = SteamRuntimeProvisioner.prepare(isolated, BooleanSupplier { false },
                SteamRuntimeProvisioner.Progress { _, _ -> fail("Local launch tried to download") }, withSteam = false)
            val elapsed = SystemClock.elapsedRealtime() - began
            assertTrue(SteamRuntimeProvisioner.isPrepared(root))
            assertTrue(Files.isExecutable(root.resolve("box64-linux")))
            assertFalse(SteamRuntimeProvisioner.hasClient(root))
            for (entry in packages.filter { it != client }) {
                val required = entry.getJSONArray("files")
                for (i in 0 until required.length()) {
                    assertTrue(required.getJSONArray(i).getString(1),
                        Files.isRegularFile(root.resolve(required.getJSONArray(i).getString(1))))
                }
            }
            val before = Files.getLastModifiedTime(root.resolve("box64-linux"))
            SteamRuntimeProvisioner.prepare(isolated, BooleanSupplier { false },
                SteamRuntimeProvisioner.Progress { _, _ -> fail("Prepared runtime requested another download") }, withSteam = false)
            assertEquals(before, Files.getLastModifiedTime(root.resolve("box64-linux")))
            Log.i("RuntimeBundleTest", "Fresh runtime prepared in ${elapsed}ms; " +
                "no Steam client downloaded")
        } finally {
            testRoot.deleteRecursively()
        }
    }
}
