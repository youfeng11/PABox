package com.youfeng.pabox.steam.install

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class SteamGameInstallationTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun steamRegistrationRequiresAnInstalledManifest() {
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
    fun completeLocalFilesLaunchWithoutSteamRegistration() {
        val runtime = folder.root.toPath()
        val game = SteamGameInstallation.steamGameDirectory(runtime)
        val required = listOf("PrisonArchitect.x86_64", "main.dat", "sounds.dat", "collectables.dat", "prisons.dat",
            "lib64/libsteam_api.so", "lib64/libpops_api.so", "lib64/libSDL2-2.0.so.0")
        for (name in required) {
            val file = game.resolve(name)
            Files.createDirectories(file.parent)
            Files.write(file, byteArrayOf(1))
        }
        game.resolve("PrisonArchitect.x86_64").toFile().setExecutable(true)
        assertFalse(SteamGameInstallation.isInstalledInSteam(runtime))
        assertTrue(SteamGameInstallation.isReadyToLaunch(runtime))
        Files.write(SteamGameInstallation.steamAppManifest(runtime), "\"StateFlags\" \"1026\"".toByteArray())
        assertFalse(SteamGameInstallation.isReadyToLaunch(runtime))
        Files.delete(SteamGameInstallation.steamAppManifest(runtime))
        Files.write(game.resolve("sounds.dat"), byteArrayOf())
        assertFalse(SteamGameInstallation.isReadyToLaunch(runtime))
    }

    @Test
    fun incompleteLocalFilesDoNotStartWithoutSteam() {
        val runtime = folder.root.toPath()
        val game = SteamGameInstallation.steamGameDirectory(runtime)
        Files.createDirectories(game)
        Files.write(game.resolve("PrisonArchitect.x86_64"), byteArrayOf(1)).toFile().setExecutable(true)
        Files.write(game.resolve("main.dat"), byteArrayOf(1))
        assertFalse(SteamGameInstallation.isReadyToLaunch(runtime))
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
