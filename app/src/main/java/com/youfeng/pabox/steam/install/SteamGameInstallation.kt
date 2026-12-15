package com.youfeng.pabox.steam.install

import android.content.Context
import com.youfeng.pabox.game.GameFiles
import com.youfeng.pabox.steam.copyResource
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult.CONTINUE
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes
import java.util.function.BooleanSupplier
import javax.inject.Inject
import javax.inject.Singleton

internal enum class GameAvailability {
    MISSING, BUNDLED, IMPORTED, INCOMPLETE, REGISTERED;

    fun readyFor(online: Boolean): Boolean = this == REGISTERED || (!online && this == IMPORTED)
}

/** The only installation shown by the Android launcher. */
@Singleton
class SteamGameInstallation @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val legacy = File(context.filesDir, "instances/$DIRECTORY")

    internal fun availability(): GameAvailability {
        val root = SteamRuntimeProvisioner.location(context)
        val files = availabilityAt(root)
        if (files != GameAvailability.MISSING) return files
        if (hasLegacyInstallation()) return GameAvailability.IMPORTED
        return if (context.assets.list("steam-game")?.contains("index.properties") == true) {
            GameAvailability.BUNDLED
        } else files
    }

    fun hasLegacyInstallation(): Boolean = File(legacy, INSTALLED_MARKER).isFile && GameFiles.complete(legacy)

    @Throws(IOException::class)
    fun stageForSteam(runtime: Path, cancelled: BooleanSupplier) {
        if (Files.exists(steamAppManifest(runtime))) return
        importLegacy(runtime, cancelled)
        SteamGameBundle.stage(steamGameDirectory(runtime), { context.assets.open(it) }, cancelled)
    }

    @Throws(IOException::class)
    private fun importLegacy(runtime: Path, cancelled: BooleanSupplier) {
        if (!hasLegacyInstallation()) return
        val installed = steamGameDirectory(runtime)
        val common = installed.parent
        if (Files.exists(installed)) return
        Files.createDirectories(common)

        val staging = Files.createTempDirectory(common, ".pridroid-game-")
        try {
            val source = legacy.toPath()
            for (name in LINUX_FILES) {
                val file = source.resolve(name)
                if (Files.exists(file)) copyDepotFiles(file, staging.resolve(name), cancelled)
            }
            if (!GameFiles.complete(staging.toFile())) {
                throw IOException("Incomplete Linux game in staging")
            }
            if (cancelled.asBoolean) throw IOException("Game installation cancelled")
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
                    Files.newInputStream(file).use { input ->
                        input.copyResource(temporary, attrs.size()) {
                            if (cancelled.asBoolean) throw IOException("Game installation cancelled")
                        }
                    }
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
        private val STEAM_INSTALL_STATE = Regex("""(?m)^\s*"StateFlags"\s+"(\d+)"""")
        private val LINUX_FILES = GameFiles.required.map { it.substringBefore('/') }.distinct() + "PrisonArchitect"

        @JvmStatic
        fun steamGameDirectory(runtime: Path): Path = steamLibrary(runtime).resolve("common/Prison Architect")

        @JvmStatic
        fun steamAppManifest(runtime: Path): Path = steamLibrary(runtime).resolve("appmanifest_$APP_ID.acf")

        @JvmStatic
        fun cloudLog(runtime: Path): Path = runtime.resolve("profile/Steam/logs/cloud_log.txt")

        /** Imported files can run without Steam registration; an active Steam install must finish first. */
        @JvmStatic
        fun isReadyToLaunch(runtime: Path): Boolean = availabilityAt(runtime).readyFor(online = false)

        internal fun availabilityAt(runtime: Path): GameAvailability {
            val game = steamGameDirectory(runtime)
            if (Files.exists(steamAppManifest(runtime))) {
                return if (isInstalledInSteam(runtime)) GameAvailability.REGISTERED else GameAvailability.INCOMPLETE
            }
            return when {
                !Files.exists(game) -> GameAvailability.MISSING
                GameFiles.complete(game.toFile()) -> GameAvailability.IMPORTED
                else -> GameAvailability.INCOMPLETE
            }
        }

        @JvmStatic
        fun isInstalledInSteam(runtime: Path): Boolean {
            val manifest = try {
                Files.readAllBytes(steamAppManifest(runtime)).toString(Charsets.UTF_8)
            } catch (_: IOException) {
                return false
            }
            val state = STEAM_INSTALL_STATE.find(manifest)?.groupValues?.get(1)?.toLongOrNull() ?: return false
            // Steam sets bit 2 once the game is fully installed.
            return state and 4L != 0L && GameFiles.complete(steamGameDirectory(runtime).toFile())
        }

        private fun steamLibrary(runtime: Path): Path = runtime.resolve("profile/Steam/steamapps")
    }
}
