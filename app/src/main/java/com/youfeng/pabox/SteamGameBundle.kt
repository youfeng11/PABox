package com.youfeng.pabox

import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.util.Properties
import java.util.function.BooleanSupplier
import java.util.zip.ZipInputStream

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
        if (index.getProperty("version") != "1") throw IOException("Unsupported bundled game")
        val expectedFiles = index.getProperty("files")?.toIntOrNull()?.takeIf { it > 0 }
            ?: throw IOException("Invalid bundled game file count")
        val expectedBytes = index.getProperty("bytes")?.toLongOrNull()?.takeIf { it > 0 }
            ?: throw IOException("Invalid bundled game size")
        val executables = index.getProperty("executables", "").lineSequence().filter(String::isNotEmpty).toSet()
        Files.createDirectories(target.parent)
        val staging = target.parent.resolve(".pabox-game-bundle")
        deleteStaging(staging)
        Files.createDirectory(staging)
        try {
            val seen = HashSet<String>()
            val buffer = ByteArray(64 * 1024)
            var files = 0
            var bytes = 0L
            openAsset("steam-game/game.zip.part").use { source ->
                ZipInputStream(source.buffered()).use { zip ->
                    while (true) {
                        if (cancelled.asBoolean) throw IOException("Game installation cancelled")
                        val entry = zip.nextEntry ?: break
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
                                    val count = zip.read(buffer)
                                    if (count < 0) break
                                    if (count.toLong() > expectedBytes - bytes) throw IOException("Bundled game exceeds its size")
                                    output.write(buffer, 0, count)
                                    bytes += count
                                }
                            }
                            if (name in executables && !destination.toFile().setExecutable(true, true)) {
                                throw IOException("Cannot set game executable permissions")
                            }
                        }
                        zip.closeEntry()
                    }
                }
            }
            if (files != expectedFiles || bytes != expectedBytes ||
                !Files.isExecutable(staging.resolve("PrisonArchitect.x86_64")) ||
                !Files.isRegularFile(staging.resolve("main.dat"))
            ) throw IOException("Incomplete bundled Linux game")
            if (cancelled.asBoolean) throw IOException("Game installation cancelled")
            // No replacement: an existing Steam installation always takes precedence.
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
