package com.youfeng.pabox.steam.runtime

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.nio.file.Files

class SteamClientInstallTest {
    @get:Rule val temporary = TemporaryFolder()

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
