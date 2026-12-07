package com.youfeng.pabox.gamepatch

import java.io.IOException
import java.nio.file.Path

/** Prepares app-private overlays for supported Steam game binaries. */
internal object GamePatches {
    private val binaries = listOf(
        // The Jailhouse 1.02 Steam Linux build.
        GameBinaryPatch(
            fileName = "PrisonArchitect.x86_64",
            cacheKey = "build-menu-bounds-2",
            sourceSize = 15_505_792,
            sourceSha256 = hex("7613efa9ab0efb266d3a879502b7517f45202fa1e07391a7ab22663fd38368a0"),
            edits = BuildMenuBoundsPatch.edits
        )
    )

    @Synchronized
    @Throws(IOException::class)
    fun prepare(gameDirectory: Path, cacheDirectory: Path): Map<String, Path> =
        binaries.mapNotNull { patch ->
            patch.prepare(gameDirectory, cacheDirectory)?.let { patch.fileName to it }
        }.toMap()
}
