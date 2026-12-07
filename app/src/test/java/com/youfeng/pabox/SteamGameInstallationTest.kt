package com.youfeng.pabox

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

import java.nio.charset.StandardCharsets
import java.nio.file.Files

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class SteamGameInstallationTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun existingFilesMustBeRegisteredBeforeLaunching() {
        val runtime = folder.root.toPath()
        val game = SteamGameInstallation.steamGameDirectory(runtime)
        Files.createDirectories(game)
        val executable = Files.createFile(game.resolve("PrisonArchitect.x86_64"))
        executable.toFile().setExecutable(true)
        Files.createFile(game.resolve("main.dat"))
        val manifest = game.parent.parent.resolve("appmanifest_233450.acf")

        assertFalse(SteamGameInstallation.isInstalledInSteam(runtime))

        Files.write(manifest, "\t\"StateFlags\"\t\"1026\"\n".toByteArray(StandardCharsets.UTF_8))
        assertFalse(SteamGameInstallation.isInstalledInSteam(runtime))

        Files.write(manifest, "\t\"StateFlags\"\t\"4\"\n".toByteArray(StandardCharsets.UTF_8))
        assertTrue(SteamGameInstallation.isInstalledInSteam(runtime))
    }

    @Test
    fun waitsOnlyForThisSessionsGameCloudDownload() {
        val log = folder.root.toPath().resolve("cloud_log.txt")
        val previous = "[AppID 233450] Starting sync (down,)\n".toByteArray(StandardCharsets.UTF_8)
        Files.write(log, previous)
        val offset = Files.size(log)
        assertFalse(SteamGameInstallation.isDownloadingCloudSaves(log, offset))

        Files.write(log, ("[AppID 1070560] Starting sync (down,)\n" +
                "[AppID 233450] Starting sync (down,)\n").toByteArray(StandardCharsets.UTF_8),
                java.nio.file.StandardOpenOption.APPEND)
        assertTrue(SteamGameInstallation.isDownloadingCloudSaves(log, offset))

        Files.write(log, "[AppID 233450] Download complete, result OK\n".toByteArray(StandardCharsets.UTF_8),
                java.nio.file.StandardOpenOption.APPEND)
        assertFalse(SteamGameInstallation.isDownloadingCloudSaves(log, offset))
    }
}
