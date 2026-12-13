package com.youfeng.pabox.gamepatch

import android.content.res.AssetManager
import android.util.Log
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Prepares the overlays and shared input state for supported Steam game binaries. */
object GamePatches {
    class Prepared internal constructor(
        val overlays: Map<String, Path>,
        val touchState: GameTouchState?,
    )

    private fun executable(steam: Boolean) =
        // The Jailhouse 1.02 Steam Linux build.
        GameBinaryPatch(
            fileName = "PrisonArchitect.x86_64",
            cacheKey = if (steam) "game-6-steam" else "game-6-local",
            sourceSize = 15_505_792,
            sourceSha256 = hex("7613efa9ab0efb266d3a879502b7517f45202fa1e07391a7ab22663fd38368a0"),
            edits = BuildMenuBoundsPatch.edits + BuildToolbarSpacingPatch.edits + DlcAvailabilityPatch.edits +
                OffscreenBufferSizePatch.edit + NeedsSystemPatch.edits +
                if (steam) emptyList() else SteamInitializationPatch.edits
        )

    // Steam sessions use the original SDK initialization. Both modes share the common edits above.
    private val steamBinary = executable(steam = true)
    private val localBinary = executable(steam = false)

    @Synchronized
    @Throws(IOException::class)
    fun prepare(
        assets: AssetManager,
        gameDirectory: Path,
        cacheDirectory: Path,
        sessionDirectory: Path,
        steam: Boolean,
    ): Prepared {
        val patch = if (steam) steamBinary else localBinary
        val overlay = patch.prepare(gameDirectory, cacheDirectory) ?: return Prepared(emptyMap(), null)
        val overlays = mapOf(patch.fileName to overlay)

        val touchState = try {
            assets.open("game-touch-state-x86_64.so").use { patch ->
                Files.copy(patch, sessionDirectory.resolve("game-touch-state.so"), REPLACE_EXISTING)
            }
            GameTouchState.create(sessionDirectory.resolve("game-touch-state"))
        } catch (failure: IOException) {
            Log.w("GamePatches", "Could not share game input mode", failure)
            null
        }
        return Prepared(overlays, touchState)
    }
}
