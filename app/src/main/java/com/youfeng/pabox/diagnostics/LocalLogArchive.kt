package com.youfeng.pabox.diagnostics

import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.READ
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Preserve line order and file boundaries without exposing arbitrary files from the profile. */
internal object LocalLogArchive {
    private val sessionNames = SessionLogs.sessionFiles.keys + setOf("steam-shutdown.log", "license-check.log")
    private val privateLine = Regex(
        """(?i)user[ _-]?name|display[ _-]?name|real[ _-]?name|steam[ _-]?id|auth[ _-]?key|access[ _-]?key|session[ _-]?id|passphrase|(?:^|\W)(?:pwd|user|email|auth|key)["']?\s*[:=]"""
    )
    private val privateField = Regex(
        """(?i)(?<!\S)\S+@\S+|\b[a-z][a-z0-9+.-]*://\S+|\bSTEAM_\d+:\d+:\d+|\[U:\d+:\d+]|(?:/data/|/home/|/storage/|/sdcard/|/mnt/|/tmp/|/data_mirror/|\b[a-z]:[\\/])[^"'\r\n]*"""
    )

    private fun redact(line: String): String {
        if (SessionLogs.sensitive.containsMatchIn(line) || privateLine.containsMatchIn(line)) return "[…]"
        return SessionLogs.privateValue.replace(privateField.replace(line, "[…]"), "[…]")
    }

    // Stop at the captured file size even if the session keeps writing.
    private fun ZipOutputStream.addLog(file: File, name: String, login: Boolean = false) {
        val path = file.toPath()
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return
        val channel = try {
            FileChannel.open(path, READ, NOFOLLOW_LINKS)
        } catch (_: IOException) {
            return // A rotating log may have disappeared.
        }
        channel.use {
            val input = object : FilterInputStream(Channels.newInputStream(channel)) {
                var remaining = channel.size()
                override fun read(bytes: ByteArray, off: Int, len: Int): Int {
                    if (remaining <= 0) return -1
                    val count = super.read(bytes, off, minOf(len.toLong(), remaining).toInt())
                    if (count > 0) remaining -= count
                    return count
                }
            }
            putNextEntry(ZipEntry(name))
            val output = bufferedWriter(Charsets.UTF_8)
            var inKey = false
            input.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (login) {
                        SessionLogs.loginStep.findAll(line).forEach { match -> output.appendLine(match.groupValues[1]) }
                    } else {
                        if ("-----BEGIN " in line && "PRIVATE KEY-----" in line) inKey = true
                        val detail = if (!inKey && file.name == "game.log") NativeCrash.format(line) else null
                        output.appendLine(if (inKey) "[…]" else detail ?: redact(line))
                        if ("-----END " in line && "PRIVATE KEY-----" in line) inKey = false
                    }
                }
            }
            output.flush()
            closeEntry()
        }
    }

    private fun ZipOutputStream.addSession(directory: File, prefix: String) {
        for (name in sessionNames) addLog(directory.resolve(name), prefix + name)
    }

    fun hasLogs(directory: File) = sessionNames.any { Files.isRegularFile(directory.resolve(it).toPath(), NOFOLLOW_LINKS) }

    fun preserve(directory: File, folder: File, stamp: Long) {
        val temp = File.createTempFile("pending-", ".tmp", folder)
        try {
            ZipOutputStream(temp.outputStream().buffered()).use { zip ->
                zip.setLevel(1)
                zip.addSession(directory, "")
            }
            Files.move(temp.toPath(), folder.resolve("session-$stamp.zip").toPath(), ATOMIC_MOVE)
        } finally {
            temp.delete()
        }
    }

    private fun ZipOutputStream.addHistory(summary: File) {
        val archive = summary.resolveSibling(summary.nameWithoutExtension + ".zip")
        val prefix = "history/" + summary.nameWithoutExtension + "/"
        if (!Files.isRegularFile(archive.toPath(), NOFOLLOW_LINKS)) {
            addLog(summary, prefix + "summary-only.txt")
            return
        }
        ZipInputStream(Files.newInputStream(archive.toPath(), READ, NOFOLLOW_LINKS).buffered()).use { source ->
            while (true) {
                val entry = source.nextEntry ?: break
                if (entry.name !in sessionNames) continue
                putNextEntry(ZipEntry(prefix + entry.name))
                source.copyTo(this)
                closeEntry()
            }
        }
    }

    fun write(file: File, files: File, cache: File, reports: File, summary: String) {
        ZipOutputStream(file.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("upload-preview.txt"))
            val preview = zip.bufferedWriter(Charsets.UTF_8)
            summary.lineSequence().forEach { preview.appendLine(redact(it)) }
            preview.flush()
            zip.closeEntry()
            listOf(LauncherLog.FILE, LauncherLog.PREV, LauncherLog.PREV2, "crash_uncaught.log").forEach { name -> zip.addLog(files.resolve(name), "launcher/$name") }
            SessionLogs.liveSessions(cache, files).forEachIndexed { i, dir -> zip.addSession(dir, "live/" + (i + 1) + "/") }
            SessionLogs.history(reports).take(3).forEach { zip.addHistory(it) }
            val profile = files.canonicalFile.resolve("steam-runtime/profile")
            val logs = profile.resolve("Steam/logs")
            if (logs.canonicalFile == logs.absoluteFile) {
                for (name in SessionLogs.steamFiles + listOf("bootstrap_log.txt", "shader_log.txt", "systemmanager.txt")) {
                    zip.addLog(logs.resolve(name), "steam/$name")
                    val previous = name.removeSuffix(".txt") + ".previous.txt"
                    zip.addLog(logs.resolve(previous), "steam/$previous")
                }
                zip.addLog(logs.resolve("steamui_login.txt"), "steam/login-states.txt", login = true)
            }
            val game = profile.resolve(".Prison Architect")
            if (game.canonicalFile == game.absoluteFile) {
                for (name in listOf("debug.txt", "debug-prev.txt")) zip.addLog(game.resolve(name), "game/$name")
            }
        }
    }
}
