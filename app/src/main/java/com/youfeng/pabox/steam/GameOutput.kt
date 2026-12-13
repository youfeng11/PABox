package com.youfeng.pabox.steam

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/** Only software renderers put game pixels in the X11 desktop. */
internal enum class GameOutput {
    WAITING, GPU, X11;

    companion object {
        fun select(windowVisible: Boolean, gpuReady: Boolean, engine: Path): GameOutput {
            if (!windowVisible) return WAITING
            if (gpuReady) return GPU
            // The launcher writes "game" before choosing a renderer and can fall back mid-launch.
            val name = try {
                Files.readAllBytes(engine).toString(Charsets.US_ASCII).trim()
            } catch (_: IOException) {
                return WAITING
            }
            return when (name) {
                "box64", "qemu" -> X11
                else -> WAITING
            }
        }
    }
}
