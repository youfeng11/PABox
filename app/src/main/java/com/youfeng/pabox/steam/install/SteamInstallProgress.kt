package com.youfeng.pabox.steam.install

import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path

/** Presents the active Steam job and distinguishes network transfers from verification and writes. */
class SteamInstallProgress(runtime: Path) {
    enum class Phase { PREPARING, VERIFYING, DOWNLOADING, STAGING, FINISHING, SYNCING_SAVES }

    data class Status(@JvmField val phase: Phase, @JvmField val percent: Int)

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
                    phase = Phase.PREPARING
                }
                log.seek(logOffset)
                while (true) observe(log.readLine() ?: break)
                logOffset = log.filePointer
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
        }
        return Status(phase, -1)
    }

    fun observe(line: String) {
        val marker = line.indexOf(UPDATE)
        if (marker < 0) return
        val change = line.substring(marker + UPDATE.length)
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
        if (total == 0L) -1 else minOf(99.0, 100.0 * completed / total).toInt()

    companion object {
        private const val UPDATE = "AppID ${SteamGameInstallation.APP_ID} App update changed : "
        private val BYTES = Regex(
            """(?m)^\s*"(BytesToDownload|BytesDownloaded|BytesToStage|BytesStaged)"\s+"(\d+)""""
        )
    }
}
