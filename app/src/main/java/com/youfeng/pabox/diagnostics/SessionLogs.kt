package com.youfeng.pabox.diagnostics

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.READ

/** Only these PABox files are eligible for the local history and manual upload. */
internal object SessionLogs {
    val sessionFiles = linkedMapOf(
        "startup.log" to 64, "runtime.log" to 4,
        "state" to 1, "engine" to 1, "game-backend" to 1,
        "game.log" to 1024, "launch.log" to 128, "steam-initial-crash.log" to 128,
        "steam.log" to 192, "webhelper.log" to 192, "desktop-gpu.log" to 96,
        "audio.log" to 32, "x.log" to 64, "husk.log" to 32, "steam-shutdown.log" to 4, "workshop-trust.log" to 32, "xkb.log" to 16,
    )
    val steamFiles = listOf(
        "connection_log.txt", "content_log.txt", "cloud_log.txt", "webhelper_gpu.txt", "workshop_log.txt"
    )
    // Extract state names only. Never retain the raw sign-in log.
    val loginStep = Regex(
        """SetLoginState: (WaitingForNetwork|WaitingForServerResponse|WaitingForLibraryReady|WaitingForCredentials|Success|OfflineMode|Offline|Failed|Failure|Error|LoggedOut|Logout|NoUser) - OK"""
    )
    private val header = Regex("""^(device|soc|gpu|vulkan|android|ram|pabox|started|free space)\s*:""")
    private val tag = Regex("""\s(?:PABox[\w./-]*|SteamDesktop|SteamPrelaunch|SteamRuntime|SteamPCM|DatRepacker|WorkshopProxy|AndroidRuntime|libc|MobileGL|DEBUG)\s*:|\[launcher]""")
    private val fault = Regex("""(?i)^PABOX_TRACE |uncaught|error|fatal|failed|failure|abort|exception|crash|sig(?:segv|bus|abrt|ill)|terminated with signal|backtrace|stack trace|^\s*(?:at |#\d+|caused by:)|out of memory|timed? ?out|denied|missing|unavailable|unresolved|cannot |could not |warning|exit.code|signal \d+""")
    private val activity = Regex("""(?i)^\[box64]|^OpenGL |^Launching |^\[SteamWrapper]|MobileGL|GPU frame|AHardwareBuffer|AImageReader|EGL_|GL_VERSION|GL_VENDOR|VK_ERROR|libGL|libEGL|libGLES|dlopen|undefined symbol|not found|permission denied|cannot link|segmentation fault|killed|game.touch|patch|GL_RENDERER|gpu_compositing|rasterization|swiftshader|ANGLE|Vulkan|download|connect|install|sync|update|workshop|retry|resolution|frame time| fps\b""")
    val sensitive = Regex(
        """(?i)password|passwd|secret|cookie|authorization|bearer|token|credential|session.?id|account|login|api.?key|authkey|command.line|argv|userdata|\.prison\b|savegames|chat|friends|persona|ticket|steamguard|steamid|access.key|private.key|set-cookie|[?&]\w+=|CONSOLE\("""
    )
    val privateValue = Regex(
        """(?i)(?<!\S)\S+@\S+|(?:https?|steam|wss?|file)://\S+|\b\d{15,}\b|\b(?:\d{1,3}\.){3}\d{1,3}\b|(?:[\da-f]{0,4}:){3,}[\da-f:]+|/(?:storage|sdcard|home|data|mnt|proc/self)/\S+|\b[a-z0-9_-]{32,}\b"""
    )

    private fun read(file: File, limit: Int, head: Boolean = false): String {
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS)) return ""
        return try {
            FileChannel.open(file.toPath(), READ, NOFOLLOW_LINKS).use { channel ->
                val size = channel.size()
                val start = if (head) 0L else maxOf(0, size - limit)
                channel.position(start)
                val bytes = ByteBuffer.allocate(minOf(size, limit.toLong()).toInt())
                while (bytes.hasRemaining()) {
                    if (channel.read(bytes) <= 0) break
                }
                val text = String(bytes.array(), 0, bytes.position(), Charsets.UTF_8)
                if (start == 0L) text else text.substringAfter('\n', "")
            }
        } catch (_: IOException) {
            "" // Rotation or a closing session must not prevent a report.
        }
    }

    private fun extract(file: File, kib: Int, launcher: Boolean = false): String {
        val limit = kib * 1024
        val tail = read(file, limit)
        if (tail.isEmpty()) return ""
        val chronological = file.name == "startup.log" || file.name == "game.log" || file.name == "launch.log"
        val essential = StringBuilder()
        val recent = StringBuilder()
        val metadata = file.name in listOf("state", "engine", "game-backend", "runtime.log", "startup.log", "audio.log")
        val lines = if (file.length() > limit && (launcher || file.name == "game.log")) {
            read(file, 4096, head = true).lineSequence().filter {
                header.containsMatchIn(it) || it.startsWith("OpenGL ")
            } + tail.lineSequence()
        } else tail.lineSequence()
        for (line in lines) {
            if (file.name == "game.log") {
                val detail = NativeCrash.format(line)
                if (detail != null) {
                    if (!detail.startsWith("[")) essential.appendLine(detail)
                    continue
                }
            }
            if (line.length !in 1..2048 || sensitive.containsMatchIn(line)) continue
            val important = metadata || header.containsMatchIn(line) || fault.containsMatchIn(line) || "[launcher]" in line
            if (launcher && !header.containsMatchIn(line) && !tag.containsMatchIn(line)) continue
            if (!launcher && !important && !activity.containsMatchIn(line)) continue
            val dest = if (chronological || important) essential else recent
            dest.appendLine(privateValue.replace(line, "[…]"))
        }
        if (essential.isEmpty() && recent.isEmpty()) return ""
        return buildString {
            appendLine("=== " + file.name + " ===")
            append(essential)
            append(recent)
        }
    }

    private fun session(directory: File) = buildString {
        for ((name, kib) in sessionFiles) append(extract(File(directory, name), kib))
    }

    fun history(folder: File) = folder.listFiles().orEmpty()
        .filter { it.name.matches(Regex("""session-\d+\.log""")) && Files.isRegularFile(it.toPath(), NOFOLLOW_LINKS) }
        .sortedByDescending { it.name }

    /** Preserve before normal cleanup, crash recovery or a new launch in the same session. */
    @Synchronized
    fun preserve(directory: File, folder: File) {
        try {
            val report = session(directory)
            if (report.isEmpty() && !LocalLogArchive.hasLogs(directory)) return
            Files.createDirectories(folder.toPath())
            val latest = history(folder).firstOrNull()?.name?.removePrefix("session-")
                ?.removeSuffix(".log")?.toLongOrNull() ?: 0
            val stamp = maxOf(System.currentTimeMillis(), latest + 1)
            val target = File(folder, "session-$stamp.log")
            val pending = File(folder, "session.tmp")
            pending.writeText(report)
            Files.move(pending.toPath(), target.toPath(), ATOMIC_MOVE)
            history(folder).drop(3).forEach {
                it.resolveSibling(it.nameWithoutExtension + ".zip").delete()
                it.delete()
            }
            LocalLogArchive.preserve(directory, folder, stamp)
        } catch (_: IOException) {
            // A full disk must not block game startup or cleanup.
        }
    }

    fun liveSessions(cache: File, files: File? = null) = (cache.listFiles().orEmpty().asList() +
        files?.resolve("steam-runtime")?.listFiles().orEmpty()).filter {
        it.name.matches(Regex("pa[0-9]+")) && Files.isDirectory(it.toPath(), NOFOLLOW_LINKS) &&
            Files.isRegularFile(it.resolve(".pabox-session").toPath(), NOFOLLOW_LINKS)
    }.sortedByDescending { it.lastModified() }

    fun snapshot(files: File, cache: File, folder: File): String = buildString {
        val live = liveSessions(cache, files).firstOrNull()
        append(extract(File(files, "crash_uncaught.log"), 64))
        if (live != null) append(session(live))
        append(extract(File(files, LauncherLog.FILE), 384, launcher = true))
        append(extract(File(files, LauncherLog.PREV), 384, launcher = true))
        val previous = history(folder)
        fun archived(index: Int) {
            val file = previous.getOrNull(index) ?: return
            val text = read(file, 3 * 1024 * 1024, head = true)
            if (text.isNotBlank()) {
                appendLine("=== " + file.name + " ===")
                append(text)
            }
        }
        archived(0)
        val logs = files.canonicalFile.resolve("steam-runtime/profile/Steam/logs")
        if (logs.canonicalFile == logs.absoluteFile) {
            val events = loginStep.findAll(read(File(logs, "steamui_login.txt"), 32 * 1024))
                .map { it.groupValues[1] }.toList().takeLast(20)
            if (events.isNotEmpty()) appendLine("Steam sign-in: " + events.joinToString(" -> "))
            for (name in steamFiles) append(extract(File(logs, name), 256))
        }
        append(extract(File(files, LauncherLog.PREV2), 384, launcher = true))
        archived(1)
        archived(2)
    }
}
