package com.youfeng.pabox.steam.install

import android.content.Context
import com.youfeng.pabox.game.GameFiles
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.function.BooleanSupplier
import javax.inject.Inject
import javax.inject.Singleton

internal enum class GameAvailability {
    MISSING, BUNDLED, LOCAL, INCOMPLETE, REGISTERED;

    fun readyFor(online: Boolean): Boolean = this == REGISTERED || (!online && this == LOCAL)
}

/** The only installation shown by the Android launcher. */
@Singleton
class SteamGameInstallation @Inject constructor(@param:ApplicationContext private val context: Context) {
    internal fun availability(): GameAvailability {
        val root = SteamRuntimeProvisioner.location(context)
        val files = availabilityAt(root)
        if (files != GameAvailability.MISSING) return files
        return if (context.assets.list("steam-game")?.contains("index.properties") == true) {
            GameAvailability.BUNDLED
        } else files
    }

    @Throws(IOException::class)
    fun stageForSteam(runtime: Path, cancelled: BooleanSupplier) {
        if (Files.exists(steamAppManifest(runtime))) return
        SteamGameBundle.stage(steamGameDirectory(runtime), { context.assets.open(it) }, cancelled)
    }

    companion object {
        const val APP_ID = 233450
        const val SETTINGS_ID = "steam-$APP_ID"
        private val STEAM_INSTALL_STATE = Regex("""(?m)^\s*"StateFlags"\s+"(\d+)"""")

        @JvmStatic
        fun steamGameDirectory(runtime: Path): Path = steamLibrary(runtime).resolve("common/Prison Architect")

        @JvmStatic
        fun steamAppManifest(runtime: Path): Path = steamLibrary(runtime).resolve("appmanifest_$APP_ID.acf")

        @JvmStatic
        fun cloudLog(runtime: Path): Path = runtime.resolve("profile/Steam/logs/cloud_log.txt")

        /** Complete local files can run without Steam registration; an active Steam install must finish first. */
        @JvmStatic
        fun isReadyToLaunch(runtime: Path): Boolean = availabilityAt(runtime).readyFor(online = false)

        internal fun availabilityAt(runtime: Path): GameAvailability {
            val game = steamGameDirectory(runtime)
            if (Files.exists(steamAppManifest(runtime))) {
                return if (isInstalledInSteam(runtime)) GameAvailability.REGISTERED else GameAvailability.INCOMPLETE
            }
            return when {
                !Files.exists(game) -> GameAvailability.MISSING
                GameFiles.complete(game.toFile()) -> GameAvailability.LOCAL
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
