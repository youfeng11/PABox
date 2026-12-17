package com.youfeng.pabox.diagnostics

import android.content.Context
import android.os.Process
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Records startup and live Android logs, retaining two previous launcher sessions. */
object LauncherLog {
    const val FILE = "launcher.log"
    const val PREV = "launcher.prev.log"
    const val PREV2 = "launcher.prev2.log"
    private const val TAG = "PABox/LauncherLog"
    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val STREAM_HEADER = "--- logcat (this app, threadtime, *:I) ---\n"

    private val lock = Any()
    private var file: File? = null
    private var output: OutputStream? = null
    private var size = 0L
    private var header = ""
    @Volatile private var logStatus = "not started"

    @JvmStatic
    fun status(): String = logStatus

    @JvmStatic
    internal fun init(context: Context, alerts: DiagnosticAlerts) {
        val started = System.currentTimeMillis()
        val app = context.applicationContext
        synchronized(lock) {
            if (file != null) return
            val directory = app.filesDir
            rotate(directory)
            file = File(directory, FILE)
            header = "=== PABox launcher log ===\n" +
                "started       : ${timestamp("yyyy-MM-dd HH:mm:ss Z")}\n" +
                "pid           : ${Process.myPid()}\n" +
                "pabox         : ${ReportInfo.buildId()}\n"
            openFresh(header)
            if (output != null) logStatus = "header written, logcat stream starting"
        }

        // The full report probes EGL and reads /proc, so run it outside the UI thread.
        Thread({
            LogShare.prune(app.cacheDir)
            runCatching { alerts.checkPreviousRun(app, started) }
                .onFailure { Log.w(TAG, "Cannot read previous exit reason", it) }
            val full = try {
                ReportInfo.header(app)
            } catch (failure: Throwable) {
                "(report header failed: $failure)\n"
            }
            synchronized(lock) {
                header += full + STREAM_HEADER
                writeLocked(full + STREAM_HEADER)
            }
            streamLogcat()
        }, "pd-launcher-log").apply {
            isDaemon = true
            start()
        }
    }

    @JvmStatic
    fun line(message: String?) {
        if (message == null) return
        val time = timestamp("MM-dd HH:mm:ss.SSS")
        synchronized(lock) { writeLocked("$time [launcher] $message\n") }
    }

    private fun rotate(directory: File) {
        val current = File(directory, FILE)
        val previous = File(directory, PREV)
        val oldest = File(directory, PREV2)
        if (previous.isFile) {
            oldest.delete()
            if (!previous.renameTo(oldest)) previous.delete()
        }
        if (current.isFile && !current.renameTo(previous)) current.delete()
    }

    private fun closeOutput() {
        val stream = output ?: return
        output = null
        try {
            stream.close()
        } catch (failure: IOException) {
            Log.w(TAG, "Failed to close launcher log", failure)
        }
    }

    private fun openFresh(first: String) {
        closeOutput()
        try {
            output = FileOutputStream(file, false)
            size = 0
            writeLocked(first)
        } catch (failure: Throwable) {
            output = null
            logStatus = "cannot open $file: $failure"
            Log.w(TAG, "launcher.log open failed", failure)
        }
    }

    private fun writeLocked(line: String) {
        if (output == null) return
        val bytes = line.toByteArray(Charsets.UTF_8)
        if (size + bytes.size > MAX_BYTES) {
            openFresh(
                "(launcher.log reached ${MAX_BYTES shr 20} MB at ${timestamp("MM-dd HH:mm:ss")}" +
                    "; earlier lines of this session were dropped)\n$header"
            )
        }
        val stream = output ?: return
        try {
            stream.write(bytes)
            stream.flush()
            size += bytes.size
        } catch (failure: Throwable) {
            closeOutput()
            logStatus = "write failed: $failure"
        }
    }

    /** Retry the main buffer when a ROM does not allow the default logcat stream. */
    private fun streamLogcat() {
        val commands = listOf(
            listOf("logcat", "-v", "threadtime", "*:I"),
            listOf("logcat", "-b", "main", "-v", "threadtime", "*:I")
        )
        for (args in commands) {
            val command = args.joinToString(" ")
            var lines = 0L
            val started = System.currentTimeMillis()
            var process: java.lang.Process? = null
            try {
                val stream = ProcessBuilder(args).redirectErrorStream(true).start()
                process = stream
                logStatus = "streaming: $command"
                stream.inputStream.bufferedReader(Charsets.UTF_8).useLines { records ->
                    for (record in records) {
                        synchronized(lock) { writeLocked("$record\n") }
                        lines++
                    }
                }
            } catch (failure: Throwable) {
                line("logcat '$command' failed: $failure")
            } finally {
                process?.destroy()
            }
            val duration = System.currentTimeMillis() - started
            line("logcat '$command' ended after $lines lines, ${duration / 1000} s")
            if (lines > 200 && duration > 5000) {
                logStatus = "logcat stream ended after $lines lines ($command)"
                return
            }
        }
        logStatus = "logcat stream unavailable — only [launcher] lines are recorded"
    }

    private fun timestamp(pattern: String): String = SimpleDateFormat(pattern, Locale.US).format(Date())
}
