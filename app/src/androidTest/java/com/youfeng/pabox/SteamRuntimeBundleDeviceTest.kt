package com.youfeng.pabox

import android.content.ContextWrapper
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Properties
import java.util.function.BooleanSupplier

/** Optional cold-install check: pass a pristine, pinned Valve ZIP as runtimeClientArchive. */
class SteamRuntimeBundleDeviceTest {
    @Test
    fun preparesAnIsolatedFreshRuntimeUsingOnlyTheCachedValveArchive() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val archive = InstrumentationRegistry.getArguments().getString("runtimeClientArchive")
        assumeNotNull("Supply the pinned Valve archive for the cold-install check", archive)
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
            val downloads = File(files, "steam-runtime-downloads").apply { mkdirs() }
            Files.copy(File(archive!!).toPath(), File(downloads, client.getString("sha256")).toPath())
            var totalBytes = 0L
            val began = SystemClock.elapsedRealtime()
            val root = SteamRuntimeProvisioner.prepare(isolated, BooleanSupplier { false },
                SteamRuntimeProvisioner.Progress { _, total -> totalBytes = total })
            val elapsed = SystemClock.elapsedRealtime() - began
            assertTrue(SteamRuntimeProvisioner.isPrepared(root))
            assertTrue(Files.isExecutable(root.resolve("box64-linux")))
            assertEquals(client.getLong("size"), totalBytes)
            for (entry in packages.filter { it != client }) {
                val required = entry.getJSONArray("files")
                for (i in 0 until required.length()) {
                    assertTrue(required.getJSONArray(i).getString(1),
                        Files.isRegularFile(root.resolve(required.getJSONArray(i).getString(1))))
                }
            }
            val before = Files.getLastModifiedTime(root.resolve("box64-linux"))
            SteamRuntimeProvisioner.prepare(isolated, BooleanSupplier { false },
                SteamRuntimeProvisioner.Progress { _, _ -> fail("Prepared runtime requested another download") })
            assertEquals(before, Files.getLastModifiedTime(root.resolve("box64-linux")))
            Log.i("RuntimeBundleTest", "Fresh runtime prepared in ${elapsed}ms; " +
                "285 bundled packages, only ${totalBytes} bytes of cached Valve package processed")
        } finally {
            testRoot.deleteRecursively()
        }
    }
}
