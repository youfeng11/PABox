package com.youfeng.pabox.steam.install

import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path

/** Presents the active Steam job and distinguishes network transfers from verification and writes. */
class SteamInstallProgress(runtime: Path) {
    enum class Phase { PREPARING, VERIFYING, DOWNLOADING, STAGING, FINISHING, SYNCING_SAVES }

    data class Status(@JvmField val phase: Phase, @JvmField val percent: Int, val runtimeOnly: Boolean = false)

    // The game manifest combines both jobs. The content log reports each one's share.
    private data class Job(val downloaded: Long, val download: Long, val staged: Long, val stage: Long)

    private var gameJob: Job? = null
    private var runtimeJob: Job? = null

    private fun runtimeTransfer(): Job? {
        val game = gameJob ?: return null
        if (game.downloaded != game.download || game.staged != game.stage) return null
        return runtimeJob?.takeIf { it.downloaded < it.download || it.staged < it.stage }
    }

    private val contentLog = runtime.resolve("profile/Steam/logs/content_log.txt")
    private val manifest = SteamGameInstallation.steamAppManifest(runtime)
    private var logOffset = contentLog.toFile().length()
    private var phase = Phase.PREPARING
    private var downloadTotal = -1L
    private var downloadBaseline = 0L
    private var lastDownloaded = -1L

    fun read(): Status {
        try {
            RandomAccessFile(contentLog.toFile(), "r").use { log ->
                if (logOffset > log.length()) {
                    logOffset = 0
                    resetJobs()
                    phase = Phase.PREPARING
                }
                log.seek(logOffset)
                while (log.filePointer < log.length()) {
                    val line = log.readLine() ?: break
                    val end = log.filePointer
                    log.seek(end - 1)
                    if (log.read() != 10) break // Finish a partial event on the next poll.
                    logOffset = end
                    observe(line)
                }
            }
        } catch (_: IOException) {
            // Steam can rotate the log while an installation starts.
        }

        if (phase == Phase.DOWNLOADING || phase == Phase.STAGING) {
            try {
                return status(Files.readAllBytes(manifest).toString(Charsets.UTF_8))
            } catch (_: IOException) {
                // Steam will publish a new manifest snapshot as the job progresses.
            } catch (_: NumberFormatException) {
                // A partial manifest can contain an invalid counter.
            }
            return Status(phase, -1, runtimeOnly = runtimeTransfer() != null)
        }
        return Status(phase, -1)
    }

    private fun resetJobs() {
        gameJob = null
        runtimeJob = null
        downloadTotal = -1L
        lastDownloaded = -1L
    }

    fun observe(line: String) {
        if ("update started : download" in line) {
            val match = JOB.find(line) ?: return
            val values = match.groupValues
            val job = Job(
                values[2].toLongOrNull() ?: return, values[3].toLongOrNull() ?: return,
                values[4].toLongOrNull() ?: return, values[5].toLongOrNull() ?: return,
            )
            if (values[1] == RUNTIME_ID) runtimeJob = job else gameJob = job
            return
        }
        if ("AppID $RUNTIME_ID finished update" in line) runtimeJob = null
        val marker = line.indexOf(UPDATE)
        if (marker < 0) return
        val change = line.substring(marker + UPDATE.length).trim()
        if ("Reconfiguring" in change || change == "None") resetJobs()
        when {
            "Verifying" in change -> phase = Phase.VERIFYING
            "Committing" in change -> phase = Phase.FINISHING
            "Downloading" in change -> phase = Phase.DOWNLOADING
            "Staging" in change -> phase = Phase.STAGING
            "Preallocating" in change || "Reconfiguring" in change || "Stopping" in change ||
                (change == "None" && phase != Phase.FINISHING) -> phase = Phase.PREPARING
        }
    }

    fun status(contents: String): Status {
        var totalDownload = 0L
        var downloaded = 0L
        var totalStaging = 0L
        var staged = 0L
        for (entry in BYTES.findAll(contents)) {
            val (key, text) = entry.destructured
            val value = text.toLong()
            when (key) {
                "BytesToDownload" -> totalDownload = value
                "BytesDownloaded" -> downloaded = value
                "BytesToStage" -> totalStaging = value
                "BytesStaged" -> staged = value
            }
        }

        val game = gameJob
        val runtime = runtimeTransfer()
        if (game != null && runtime != null &&
            (phase == Phase.DOWNLOADING || phase == Phase.STAGING)
        ) {
            // A manifest snapshot may still describe just the game while Steam adds the runtime.
            if (totalDownload - game.download != runtime.download || totalStaging - game.stage != runtime.stage) {
                return Status(phase, -1, runtimeOnly = true)
            }
            if (phase == Phase.DOWNLOADING && downloaded < totalDownload) {
                return Status(phase, percent(downloaded - game.download, runtime.download), runtimeOnly = true)
            }
            return if (staged < totalStaging) {
                Status(Phase.STAGING, percent(staged - game.stage, runtime.stage), runtimeOnly = true)
            } else Status(Phase.FINISHING, -1)
        }

        if (phase == Phase.DOWNLOADING) {
            if (totalDownload == 0L && totalStaging == 0L) return Status(phase, -1)
            if (downloaded < totalDownload) {
                // Steam may credit verified local files before it starts transferring data.
                if (totalDownload != downloadTotal || downloaded < lastDownloaded) {
                    downloadTotal = totalDownload
                    downloadBaseline = downloaded
                }
                lastDownloaded = downloaded
                return Status(
                    Phase.DOWNLOADING,
                    percent(downloaded - downloadBaseline, totalDownload - downloadBaseline)
                )
            }
        }
        if (phase == Phase.DOWNLOADING || phase == Phase.STAGING) {
            return if (totalStaging > 0 && staged >= totalStaging) {
                Status(Phase.FINISHING, -1)
            } else {
                Status(Phase.STAGING, percent(staged, totalStaging))
            }
        }
        return Status(phase, -1)
    }

    private fun percent(completed: Long, total: Long): Int =
        if (total == 0L) -1 else minOf(99.0, 100.0 * completed.coerceAtLeast(0L) / total).toInt()

    companion object {
        private const val UPDATE = "AppID ${SteamGameInstallation.APP_ID} App update changed : "
        private const val RUNTIME_ID = "1070560"
        private val JOB = Regex(
            """AppID (${SteamGameInstallation.APP_ID}|$RUNTIME_ID) update started : download (\d+)/(\d+),.*stage (\d+)/(\d+)"""
        )
        private val BYTES = Regex(
            """(?m)^\s*"(BytesToDownload|BytesDownloaded|BytesToStage|BytesStaged)"\s+"(\d+)""""
        )
    }
}
