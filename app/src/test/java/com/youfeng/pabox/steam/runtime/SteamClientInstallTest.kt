package com.youfeng.pabox.steam.runtime

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

class SteamClientInstallTest {
    @get:Rule val temporary = TemporaryFolder()

    private val runtime get() = temporary.root.toPath()
    private val sdk get() = runtime.resolve("profile/.steam/sdk64")

    private fun installLibrary(directory: String, machine: Int = 62): Path {
        val dir = Files.createDirectories(runtime.resolve("profile/Steam/$directory"))
        val header = ByteArray(64)
        byteArrayOf(0x7f, 0x45, 0x4c, 0x46, 2, 1, 1).copyInto(header)
        header[16] = 3
        header[18] = machine.toByte()
        return Files.write(dir.resolve("steamclient.so"), header)
    }

    @Test fun migratesOldSdkLinkAndTracksUpdatesInBothDirections() {
        val old = installLibrary("steamrt64")
        assertEquals("steamrt64", SteamClientInstall.prepareGameSdk(runtime))
        assertTrue(Files.isSameFile(old, sdk.resolve("steamclient.so")))

        // Both directories can still exist after Steam's self-update.
        val current = installLibrary("linux64")
        assertEquals("linux64", SteamClientInstall.prepareGameSdk(runtime))
        assertTrue(Files.isSameFile(current, sdk.resolve("steamclient.so")))
        assertFalse(Files.readSymbolicLink(sdk).isAbsolute)
        assertTrue(Files.isRegularFile(old))

        Files.delete(current)
        assertEquals("steamrt64", SteamClientInstall.prepareGameSdk(runtime))
        assertTrue(Files.isSameFile(old, sdk.resolve("steamclient.so")))
    }

    @Test fun repairsLinkAfterOldSdkDirectoryIsRemoved() {
        val previous = installLibrary("steamrt64")
        assertEquals("steamrt64", SteamClientInstall.prepareGameSdk(runtime))
        Files.delete(previous)
        Files.delete(previous.parent)
        val current = installLibrary("linux64")
        assertEquals("linux64", SteamClientInstall.prepareGameSdk(runtime))
        assertTrue(Files.isSameFile(current, sdk.resolve("steamclient.so")))
    }

    @Test fun repairsSdkLinkWhenOldDirectoryOnlyContainsLauncher() {
        val launcher = Files.createFile(Files.createDirectories(runtime.resolve("profile/Steam/steamrt64")).resolve("pv-run.sh"))
        Files.createDirectories(sdk.parent)
        Files.createSymbolicLink(sdk, sdk.parent.relativize(launcher.parent))
        val current = installLibrary("linux64")
        assertEquals("linux64", SteamClientInstall.prepareGameSdk(runtime))
        assertTrue(Files.isSameFile(current, sdk.resolve("steamclient.so")))
        assertTrue(Files.exists(launcher))
    }

    @Test fun rejectsArmClientAndIncompleteOrMalformedLibraries() {
        installLibrary("steamrtarm64", 183)
        installLibrary("linux64", 183)
        assertEquals("missing", SteamClientInstall.prepareGameSdk(runtime))
        assertFalse(Files.isSymbolicLink(sdk))
        val legacy = installLibrary("steamrt64")
        val current = installLibrary("linux64")
        Files.write(current, byteArrayOf(0x7f, 0x45))
        assertEquals("steamrt64", SteamClientInstall.prepareGameSdk(runtime))
        Files.write(current, ByteArray(64))
        assertEquals("steamrt64", SteamClientInstall.prepareGameSdk(runtime))
        assertTrue(Files.isSameFile(legacy, sdk.resolve("steamclient.so")))
    }

    @Test fun keepsRealSdkDirectoryAndItsContents() {
        installLibrary("linux64")
        val existing = Files.createFile(Files.createDirectories(sdk).resolve("keep"))
        assertEquals("unmanaged", SteamClientInstall.prepareGameSdk(runtime))
        assertTrue(Files.isRegularFile(existing))
        assertFalse(Files.isSymbolicLink(sdk))
    }

    @Test fun interruptedInstallMustNotCountAsReady() {
        val root = temporary.root.toPath()
        val client = Files.createDirectories(root.resolve("profile/Steam/steamrtarm64"))
        assertThrows(IOException::class.java) {
            SteamClientInstall.install(root) {
                Files.createFile(client.resolve("steam"))
                Files.createFile(client.resolve("steamwebhelper.sh"))
                throw IOException("cancelled")
            }
        }
        assertFalse(SteamClientInstall.isComplete(root))
        SteamClientInstall.install(root) {}
        assertTrue(SteamClientInstall.isComplete(root))
    }

    @Test fun legacyLoginNeverCombinesDifferentUsers() {
        fun enabled(vararg flags: String) = SteamClientInstall.hasAutoLoginUser(flags.asSequence())
        val recent = "\"MostRecent\" \"1\""
        val auto = "\"AllowAutoLogin\" \"1\""
        assertTrue(enabled("{", recent, "}"))
        assertFalse(enabled("users", "{", "}"))
        assertFalse(enabled("{", recent, "}", "{", auto, "}"))
        assertFalse(enabled("{", recent, "\"AllowAutoLogin\" \"0\"", "}"))
        assertFalse(enabled("{", recent, auto))
        assertTrue(enabled("{", auto, recent, "}"))
    }

    @Test fun explicitPreferenceWinsOverLegacyProfileOnEveryRestart() {
        val runtime = temporary.root.toPath()
        val config = runtime.resolve("profile/Steam/config/loginusers.vdf")
        assertFalse(SteamClientInstall.autoLoginEnabled(runtime))
        Files.createDirectories(config.parent)
        Files.write(config, "{\n\"MostRecent\" \"1\"\n\"AllowAutoLogin\" \"1\"\n}\n".toByteArray())
        assertTrue(SteamClientInstall.autoLoginEnabled(runtime))
        SteamClientInstall.setPrelaunch(runtime, false)
        assertFalse(SteamClientInstall.autoLoginEnabled(runtime))
        Files.delete(config)
        SteamClientInstall.setPrelaunch(runtime, true)
        assertTrue(SteamClientInstall.autoLoginEnabled(runtime))
    }
}
