package com.youfeng.pabox.steam.install

import android.content.Context
import com.youfeng.pabox.game.GAME_EXECUTABLE
import com.youfeng.pabox.game.GameInstance
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.FileVisitResult.CONTINUE
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes
import java.util.function.BooleanSupplier

/** The only installation shown by the Android launcher. */
class SteamGameInstallation {
    private val game = GameInstance(DIRECTORY)

    private fun directory(): File = File(game.gamePath)

    fun isReady(context: Context): Boolean =
        isReadyToLaunch(SteamRuntimeProvisioner.location(context)) || hasLegacyInstallation()

    fun hasLegacyInstallation(): Boolean = File(directory(), INSTALLED_MARKER).isFile && game.isComplete()

    @Throws(IOException::class)
    fun stageForSteam(context: Context, runtime: Path, cancelled: BooleanSupplier) {
        stageForSteam(runtime, cancelled)
        SteamGameBundle.stage(steamGameDirectory(runtime), { context.assets.open(it) }, cancelled)
    }

    @Throws(IOException::class)
    fun stageForSteam(runtime: Path, cancelled: BooleanSupplier) {
        if (!hasLegacyInstallation()) return
        val installed = steamGameDirectory(runtime)
        val common = installed.parent
        if (Files.exists(installed)) return
        Files.createDirectories(common)

        val staging = Files.createTempDirectory(common, ".pridroid-game-")
        try {
            val source = directory().toPath()
            for (name in LINUX_FILES) {
                val file = source.resolve(name)
                if (Files.exists(file)) copyDepotFiles(file, staging.resolve(name), cancelled)
            }
            if (!Files.isExecutable(staging.resolve(GAME_EXECUTABLE))) {
                throw IOException("Steam staging is missing the Linux game")
            }
            Files.move(staging, installed, ATOMIC_MOVE)
        } finally {
            if (Files.exists(staging)) {
                Files.walk(staging).use { paths ->
                    paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
                }
            }
        }
    }

    private fun copyDepotFiles(depot: Path, target: Path, cancelled: BooleanSupplier) {
        Files.walkFileTree(depot, object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): java.nio.file.FileVisitResult {
                if (cancelled.asBoolean) throw IOException("Game installation cancelled")
                Files.createDirectories(target.resolve(depot.relativize(dir)))
                return CONTINUE
            }

            override fun visitFile(file: Path, attrs: BasicFileAttributes): java.nio.file.FileVisitResult {
                if (cancelled.asBoolean) throw IOException("Game installation cancelled")
                if (!attrs.isRegularFile) throw IOException("Unexpected file in the Steam depot")
                val destination = target.resolve(depot.relativize(file))
                val temporary = Files.createTempFile(destination.parent, ".steam-install-", ".part")
                try {
                    Files.copy(file, temporary, REPLACE_EXISTING)
                    if (Files.isExecutable(file) && !temporary.toFile().setExecutable(true, true)) {
                        throw IOException("Cannot copy the game's executable permissions")
                    }
                    Files.move(temporary, destination, ATOMIC_MOVE, REPLACE_EXISTING)
                } finally {
                    Files.deleteIfExists(temporary)
                }
                return CONTINUE
            }
        })
    }

    companion object {
        const val APP_ID = 233450
        const val DIRECTORY = "steam-233450"
        private const val INSTALLED_MARKER = ".steam-install-complete"
        private const val CLOUD_APP = "[AppID $APP_ID] "
        private val STEAM_INSTALL_STATE = Regex("""(?m)^\s*"StateFlags"\s+"(\d+)"""")
        private val LINUX_FILES = listOf(
            "Launcher", "PrisonArchitect", GAME_EXECUTABLE, "lib64",
            "collectables.dat", "main.dat", "prisons.dat", "sounds.dat"
        )

        @JvmStatic
        fun steamGameDirectory(runtime: Path): Path = steamLibrary(runtime).resolve("common/Prison Architect")

        @JvmStatic
        fun steamAppManifest(runtime: Path): Path = steamLibrary(runtime).resolve("appmanifest_$APP_ID.acf")

        @JvmStatic
        fun cloudLog(runtime: Path): Path = runtime.resolve("profile/Steam/logs/cloud_log.txt")

        /** Imported files can run without Steam registration; an active Steam install must finish first. */
        @JvmStatic
        fun isReadyToLaunch(runtime: Path): Boolean {
            if (isInstalledInSteam(runtime)) return true
            if (Files.exists(steamAppManifest(runtime))) return false
            val game = steamGameDirectory(runtime)
            val required = listOf(
                GAME_EXECUTABLE, "main.dat", "sounds.dat", "collectables.dat", "prisons.dat",
                "lib64/libsteam_api.so", "lib64/libpops_api.so", "lib64/libSDL2-2.0.so.0"
            )
            return Files.isExecutable(game.resolve(GAME_EXECUTABLE)) &&
                required.all { Files.isRegularFile(game.resolve(it)) && Files.size(game.resolve(it)) > 0 }
        }

        @JvmStatic
        fun isInstalledInSteam(runtime: Path): Boolean {
            val installed = steamGameDirectory(runtime)
            if (!Files.isExecutable(installed.resolve(GAME_EXECUTABLE)) ||
                !Files.isRegularFile(installed.resolve("main.dat"))
            ) return false
            val manifest = try {
                Files.readAllBytes(steamAppManifest(runtime)).toString(Charsets.UTF_8)
            } catch (_: IOException) {
                return false
            }
            val state = STEAM_INSTALL_STATE.find(manifest)?.groupValues?.get(1)?.toLongOrNull() ?: return false
            // Steam sets bit 2 once the game is fully installed.
            return state and 4L != 0L
        }

        @JvmStatic
        @Throws(IOException::class)
        fun isDownloadingCloudSaves(log: Path, start: Long): Boolean {
            if (!Files.isRegularFile(log)) return false
            try {
                RandomAccessFile(log.toFile(), "r").use { history ->
                    if (start <= history.length()) history.seek(start)
                    var downloading = false
                    while (true) {
                        val line = history.readLine() ?: break
                        val app = line.indexOf(CLOUD_APP)
                        if (app < 0) continue
                        val message = line.substring(app + CLOUD_APP.length)
                        when {
                            message.startsWith("Starting sync (down,") -> downloading = true
                            message.startsWith("Download complete, result ") ||
                                message.startsWith("Successfully synced") -> downloading = false
                        }
                    }
                    return downloading
                }
            } catch (_: FileNotFoundException) {
                return false
            }
        }

        private fun steamLibrary(runtime: Path): Path = runtime.resolve("profile/Steam/steamapps")
    }
}
