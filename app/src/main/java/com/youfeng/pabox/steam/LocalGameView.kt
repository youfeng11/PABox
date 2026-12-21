package com.youfeng.pabox.steam

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Session-owned game directory. HOME and the Steam installation stay in their original locations. */
internal object LocalGameView {
    fun prepare(session: Path, game: Path, overlays: Map<String, Path>) {
        val view = Files.createTempDirectory(session, "local-game-")
        Files.newDirectoryStream(game).use { entries ->
            for (entry in entries) {
                val name = entry.fileName.toString()
                val target = overlays[name] ?: entry
                val link = view.resolve(name)
                if (name == "PrisonArchitect.x86_64") {
                    // The translator resolves the binary before the game locates its adjacent data files.
                    try {
                        Files.createLink(link, target.toRealPath())
                    } catch (_: IOException) {
                        // Some Android kernels deny hard links even within the same app cache.
                        Files.copy(target, link)
                        if (!link.toFile().setExecutable(true, true)) throw IOException("Cannot prepare game executable")
                    }
                } else {
                    Files.createSymbolicLink(link, target.toAbsolutePath())
                }
            }
        }
        for (name in overlays.keys) {
            if (!Files.isRegularFile(view.resolve(name))) throw IOException("Missing local game overlay: $name")
        }
        val temp = session.resolve("local-game-path.new")
        Files.write(temp, view.toString().toByteArray())
        Files.move(temp, session.resolve("local-game-path"), ATOMIC_MOVE, REPLACE_EXISTING)
    }
}
