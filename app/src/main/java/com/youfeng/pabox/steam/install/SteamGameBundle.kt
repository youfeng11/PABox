package com.youfeng.pabox.steam.install

import com.github.luben.zstd.ZstdInputStream
import com.youfeng.pabox.game.GAME_EXECUTABLE
import com.youfeng.pabox.game.GameFiles
import com.youfeng.pabox.steam.copyResource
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
        // Prebuilt archives (v3) are passed through without reading their TAR contents in CI.
        val prebuilt = index.getProperty("version") == "3"
        if ((!prebuilt && index.getProperty("version") != "2") || index.getProperty("compression") != "zstd") {
            throw IOException("Unsupported bundled game format")
        }
        val fileLimit = if (prebuilt) 10_000 else index.getProperty("files")?.toIntOrNull()?.takeIf { it > 0 }
            ?: throw IOException("Invalid bundled game file count")
        val byteLimit = if (prebuilt) 8L * 1024 * 1024 * 1024 else index.getProperty("bytes")?.toLongOrNull()?.takeIf { it > 0 }
            ?: throw IOException("Invalid bundled game size")
        Files.createDirectories(target.parent)
        val staging = target.parent.resolve(".pabox-game-bundle")
        deleteStaging(staging)
        Files.createDirectory(staging)
        try {
            val seen = HashSet<String>()
            val selected = GameFiles.required.toSet() + "PrisonArchitect"
            var root: String? = null
            var files = 0
            var bytes = 0L
            openAsset("steam-game/game.tar.zst.part").use { source ->
                ZstdInputStream(source).buffered(64 * 1024).use { compressed ->
                    TarArchiveInputStream(compressed).use { tar ->
                        while (true) {
                            if (cancelled.asBoolean) throw IOException("Game installation cancelled")
                            val entry = tar.nextEntry ?: break
                            if (entry.isSymbolicLink || entry.isLink || entry.isSparse || (!entry.isFile && !entry.isDirectory)) {
                                throw IOException("Unexpected bundled game entry")
                            }
                            var name = entry.name.removeSuffix("/")
                            if (name.isEmpty() || name.contains('\\') || name.contains(':') ||
                                name.split('/').any { it.isEmpty() || it == "." || it == ".." } ||
                                !seen.add(name)
                            ) throw IOException("Invalid bundled game entry")
                            if (entry.size !in 0L..(byteLimit - bytes)) throw IOException("Bundled game exceeds its size")
                            bytes += entry.size
                            if (prebuilt) {
                                if (seen.size > fileLimit) throw IOException("Too many bundled game entries")
                                if (entry.isDirectory) continue
                                val relative = if (name in selected) name else name.substringAfter('/')
                                if (relative !in selected) continue
                                val prefix = name.removeSuffix(relative)
                                if (root != null && root != prefix) throw IOException("Ambiguous game archive roots")
                                root = prefix
                                name = relative
                            }
                            val destination = staging.resolve(name).normalize()
                            if (!destination.startsWith(staging)) throw IOException("Game entry is outside staging")
                            if (entry.isDirectory) {
                                Files.createDirectories(destination)
                            } else {
                                if (++files > fileLimit) throw IOException("Unexpected bundled game files")
                                Files.createDirectories(destination.parent)
                                tar.copyResource(destination, entry.size) {
                                    if (cancelled.asBoolean) throw IOException("Game installation cancelled")
                                }
                                val executable = entry.mode and 64 != 0 || (prebuilt && name == GAME_EXECUTABLE)
                                if (executable && !destination.toFile().setExecutable(true, true)) {
                                    throw IOException("Cannot set game executable permissions")
                                }
                            }
                        }
                        // TAR can end before its compressed frame. Read the footer to validate
                        // the Zstandard checksum and detect truncated or damaged packages.
                        val footer = ByteArray(8192)
                        while (compressed.read(footer) >= 0) {
                            if (cancelled.asBoolean) throw IOException("Game installation cancelled")
                        }
                    }
                }
            }
            if ((!prebuilt && (files != fileLimit || bytes != byteLimit)) ||
                !GameFiles.complete(staging.toFile())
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
