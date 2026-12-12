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

    private val binaries = listOf(
        // The Jailhouse 1.02 Steam Linux build.
        GameBinaryPatch(
            fileName = "PrisonArchitect.x86_64",
            cacheKey = "build-menu-bounds-4-dlc-1-steam-init-3",
            sourceSize = 15_505_792,
            sourceSha256 = hex("7613efa9ab0efb266d3a879502b7517f45202fa1e07391a7ab22663fd38368a0"),
            edits = BuildMenuBoundsPatch.edits + BuildToolbarSpacingPatch.edits + DlcAvailabilityPatch.edits +
                SteamInitializationPatch.edits
        )
    )

    @Synchronized
    @Throws(IOException::class)
    fun prepare(
        assets: AssetManager,
        gameDirectory: Path,
        cacheDirectory: Path,
        sessionDirectory: Path,
    ): Prepared {
        val overlays = binaries.mapNotNull { patch ->
            patch.prepare(gameDirectory, cacheDirectory)?.let { patch.fileName to it }
        }.toMap()
        if (overlays.isEmpty()) return Prepared(overlays, null)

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
