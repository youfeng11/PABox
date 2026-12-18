package com.youfeng.pabox.steam

import com.youfeng.pabox.diagnostics.SessionLogs
import com.youfeng.pabox.steam.runtime.HuskRuntime
import java.io.File
import java.io.IOException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ThreadLocalRandom

/** Owned by the session holding SteamPrelaunch.containerLock. Never follow links into a profile. */
internal object SessionCache {
    private const val MARKER = ".pabox-session"
    private val name = Regex("pa[0-9]{1,20}")

    fun create(cache: Path): Path {
        // Keep the guest /tmp target short enough for the Chromium SingletonSocket.
        repeat(8) {
            val path = cache.resolve("pa" + ThreadLocalRandom.current().nextInt(1_000_000))
            try {
                Files.createDirectory(path)
            } catch (_: FileAlreadyExistsException) {
                return@repeat
            }
            try {
                Files.createFile(path.resolve(MARKER))
                return path
            } catch (failure: IOException) {
                Files.deleteIfExists(path)
                throw failure
            }
        }
        throw IOException("Cannot allocate a session directory")
    }

    // Called only after the previous session (including prelaunch) has been released.
    fun reap(cache: Path, history: File? = null, legacy: Boolean = true) {
        try {
            Files.newDirectoryStream(cache, "pa*").use { entries ->
                for (path in entries) {
                    if (!name.matches(path.fileName.toString()) || !Files.isDirectory(path, NOFOLLOW_LINKS)) continue
                    val owned = Files.isRegularFile(path.resolve(MARKER), NOFOLLOW_LINKS)
                    val oldSession = legacy && Files.isRegularFile(path.resolve("start.sh"), NOFOLLOW_LINKS) &&
                        Files.isDirectory(path.resolve(".X11-unix"), NOFOLLOW_LINKS) &&
                        Files.isDirectory(path.resolve("framebuffer"), NOFOLLOW_LINKS)
                    if (owned || oldSession) release(path, history)
                }
            }
        } catch (_: IOException) {
            // An unavailable cache must not block startup.
        }
    }

    fun release(path: Path, history: File? = null) {
        if (!name.matches(path.fileName.toString()) || !Files.isDirectory(path, NOFOLLOW_LINKS)) return
        if (history != null) SessionLogs.preserve(path.toFile(), history)
        try {
            if (path.parent.fileName.toString() == "steam-runtime") HuskRuntime.unbindSession(path)
            Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (file != path.resolve(MARKER)) Files.deleteIfExists(file)
                    return FileVisitResult.CONTINUE
                }

                override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
                    if (error != null) throw error
                    if (dir == path) Files.deleteIfExists(path.resolve(MARKER))
                    Files.deleteIfExists(dir)
                    return FileVisitResult.CONTINUE
                }
            })
        } catch (_: IOException) {
            // A remaining session can be reaped on the next cold start.
        }
    }
}
