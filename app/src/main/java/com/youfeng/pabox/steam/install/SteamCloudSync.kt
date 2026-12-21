package com.youfeng.pabox.steam.install

import com.youfeng.pabox.domain.launch.CloudState
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Path

/** Follows this client's download log, retaining incomplete lines until Steam finishes writing. */
internal class SteamCloudSync(private val path: Path, private val now: () -> Long = System::nanoTime) {
    private val tag = "[AppID ${SteamGameInstallation.APP_ID}] "
    private var offset = path.toFile().length()
    private var lastProgress: Long? = null
    private var failed = false
    private var ignored = false
    private var stalled = false

    @Synchronized
    fun status(): CloudState {
        val time = now()
        try {
            val size = path.toFile().length()
            if (size < offset) offset = 0
            if (size > offset) RandomAccessFile(path.toFile(), "r").use { log ->
                log.seek(offset)
                while (log.filePointer < size) {
                    val line = log.readLine() ?: break
                    val end = log.filePointer
                    log.seek(end - 1)
                    if (log.read() != 10) break
                    offset = end
                    val message = line.substringAfter(tag, "")
                    when {
                        message.startsWith("Starting sync (down,") -> {
                            ignored = false
                            failed = false
                            lastProgress = time
                        }
                        message.startsWith("Download complete, result OK") ||
                            message.startsWith("Currently already synced") ||
                            message.startsWith("Successfully synced") -> {
                            lastProgress = null
                            ignored = false
                            failed = false
                        }
                        message.startsWith("Download complete, result ") ||
                            message.startsWith("Download failed") || message.startsWith("Download canceled") ->
                            failed = true
                        message.startsWith("Downloading ") || message.startsWith("Downloaded ") ->
                            if (lastProgress != null) lastProgress = time
                    }
                }
            }
        } catch (_: IOException) {
            // A log can be rotated mid-read. Keep the pending transfer and retry on the next poll.
        }
        val last = lastProgress
        stalled = !ignored && (failed || (last != null && time - last >= STALL_NS))
        return when {
            stalled -> CloudState.STALLED
            ignored || last == null -> CloudState.IDLE
            else -> CloudState.DOWNLOADING
        }
    }

    @Synchronized
    fun keepWaiting() {
        if (!stalled) return
        stalled = false
        failed = false
        lastProgress = now()
    }

    @Synchronized
    fun continueWithLocalSaves() {
        if (stalled) {
            ignored = true
            stalled = false
        }
    }

    private companion object {
        const val STALL_NS = 90_000_000_000L
    }
}
