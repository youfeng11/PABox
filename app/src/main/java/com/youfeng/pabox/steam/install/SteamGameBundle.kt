package com.youfeng.pabox.steam.install

import com.github.luben.zstd.ZstdInputStream
import com.youfeng.pabox.game.GAME_EXECUTABLE
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.Properties
import java.util.function.BooleanSupplier

/** Imports only game depot files. Steam still registers and validates the installation. */
internal object SteamGameBundle {
    @Synchronized
    fun stage(target: Path, openAsset: (String) -> InputStream, cancelled: BooleanSupplier): Boolean {
        if (Files.exists(target, NOFOLLOW_LINKS)) return false
        val index = Properties()
        try {
            openAsset("steam-game/index.properties").bufferedReader(Charsets.UTF_8).use(index::load)
        } catch (_: FileNotFoundException) {
            return false
        }
        if (index.getProperty("version") != "2" || index.getProperty("compression") != "zstd") {
            throw IOException("Unsupported bundled game format")
        }
        val expectedFiles = index.getProperty("files")?.toIntOrNull()?.takeIf { it > 0 }
            ?: throw IOException("Invalid bundled game file count")
        val expectedBytes = index.getProperty("bytes")?.toLongOrNull()?.takeIf { it > 0 }
            ?: throw IOException("Invalid bundled game size")
        Files.createDirectories(target.parent)
        val staging = target.parent.resolve(".pabox-game-bundle")
        deleteStaging(staging)
        Files.createDirectory(staging)
        try {
            val seen = HashSet<String>()
            val buffer = ByteArray(64 * 1024)
            var files = 0
            var bytes = 0L
            openAsset("steam-game/game.tar.zst.part").use { source ->
                ZstdInputStream(source.buffered()).use { compressed ->
                    TarArchiveInputStream(compressed).use { tar ->
                        while (true) {
                            if (cancelled.asBoolean) throw IOException("Game installation cancelled")
                            val entry = tar.nextEntry ?: break
                            if (entry.isSymbolicLink || entry.isLink || (!entry.isFile && !entry.isDirectory)) {
                                throw IOException("Unexpected bundled game entry")
                            }
                            val name = entry.name.removeSuffix("/")
                            if (name.isEmpty() || name.contains('\\') || name.contains(':') ||
                                name.split('/').any { it.isEmpty() || it == "." || it == ".." } ||
                                !seen.add(name)
                            ) throw IOException("Invalid bundled game entry")
                            val destination = staging.resolve(name).normalize()
                            if (!destination.startsWith(staging)) throw IOException("Game entry is outside staging")
                            if (entry.isDirectory) {
                                Files.createDirectories(destination)
                            } else {
                                if (++files > expectedFiles) throw IOException("Unexpected bundled game files")
                                Files.createDirectories(destination.parent)
                                Files.newOutputStream(destination).use { output ->
                                    while (true) {
                                        if (cancelled.asBoolean) throw IOException("Game installation cancelled")
                                        val count = tar.read(buffer)
                                        if (count < 0) break
                                        if (count.toLong() > expectedBytes - bytes) throw IOException("Bundled game exceeds its size")
                                        output.write(buffer, 0, count)
                                        bytes += count
                                    }
                                }
                                if (entry.mode and 64 != 0 && !destination.toFile().setExecutable(true, true)) {
                                    throw IOException("Cannot set game executable permissions")
                                }
                            }
                        }
                        // TAR can end before its compressed frame. Read the footer to validate
                        // the Zstandard checksum and detect truncated or damaged packages.
                        while (compressed.read(buffer) >= 0) {
                            if (cancelled.asBoolean) throw IOException("Game installation cancelled")
                        }
                    }
                }
            }
            if (files != expectedFiles || bytes != expectedBytes ||
                !Files.isExecutable(staging.resolve(GAME_EXECUTABLE)) ||
                !Files.isRegularFile(staging.resolve("main.dat"))
            ) throw IOException("Incomplete bundled Linux game")
            if (cancelled.asBoolean) throw IOException("Game installation cancelled")
            try {
                Files.move(staging, target)
            } catch (_: FileAlreadyExistsException) {
                return false
            }
            return true
        } finally {
            deleteStaging(staging)
        }
    }

    private fun deleteStaging(path: Path) {
        if (!Files.exists(path, NOFOLLOW_LINKS)) return
        Files.walk(path).use { entries ->
            entries.sorted(Comparator.reverseOrder()).forEach(Files::delete)
        }
    }
}
