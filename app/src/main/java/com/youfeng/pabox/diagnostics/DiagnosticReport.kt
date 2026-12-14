package com.youfeng.pabox.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import com.github.luben.zstd.Zstd
import com.github.luben.zstd.ZstdCompressCtx
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** Only the user-reviewed snapshot is compressed. LauncherLog keeps its plaintext files. */
internal object DiagnosticReport {
    const val MAX_UPLOAD_BYTES = 4 * 1024 * 1024
    private const val BLOCK = 1024 * 1024

    fun snapshot(context: Context): String {
        val exits = try {
            val manager = context.getSystemService(ActivityManager::class.java)
            manager.getHistoricalProcessExitReasons(context.packageName, 0, 3).joinToString("") { info ->
                val reason = when (info.reason) {
                    ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
                    ApplicationExitInfo.REASON_CRASH -> "crash"
                    ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
                    ApplicationExitInfo.REASON_ANR -> "ANR"
                    ApplicationExitInfo.REASON_SIGNALED -> "signal"
                    ApplicationExitInfo.REASON_USER_REQUESTED -> "user requested"
                    else -> "reason=" + info.reason
                }
                "Exit " + info.timestamp + " " + reason + " status=" + info.status +
                    " pssKiB=" + info.pss + " rssKiB=" + info.rss + "\n"
            }
        } catch (_: RuntimeException) {
            ""
        }
        return exits + SessionLogs.snapshot(context.filesDir, context.cacheDir, context.noBackupFilesDir.resolve("reports"))
    }

    // Concatenated Zstd frames bound the native level-22 workspace. Fit the
    // reviewed UTF-8 report to the actual wire limit, cutting only at line ends.
    fun compress(report: String, limit: Int = MAX_UPLOAD_BYTES): ByteArray {
        val input = report.toByteArray()
        val output = ByteArrayOutputStream()
        var start = 0
        ZstdCompressCtx().use { ctx ->
            ctx.setLevel(Zstd.maxCompressionLevel()).setChecksum(true)
            while (start < input.size) {
                var end = minOf(input.size, start + BLOCK)
                while (end < input.size && end > start && input[end - 1] != 10.toByte()) end--
                if (end == start) break
                var frame = ctx.compress(input.copyOfRange(start, end))
                val remaining = limit - output.size()
                if (frame.size > remaining) {
                    // Use the observed compression ratio to fit a partial last frame.
                    while (frame.size > remaining) {
                        val length = (end - start).toLong() * remaining * 95 / (frame.size * 100L)
                        end = start + length.toInt()
                        while (end > start && input[end - 1] != 10.toByte()) end--
                        if (end == start) return output.toByteArray()
                        frame = ctx.compress(input.copyOfRange(start, end))
                    }
                    output.write(frame)
                    break
                }
                output.write(frame)
                start = end
            }
        }
        return output.toByteArray()
    }

    private val client by lazy {
        OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false).retryOnConnectionFailure(false).build()
    }

    class RateLimited(val daily: Boolean) : IOException()

    fun upload(data: ByteArray): String {
        require(data.size in 1..MAX_UPLOAD_BYTES)
        val request = Request.Builder()
            .url("https://pabox-logs.youfeng11.workers.dev/upload")
            .header("User-Agent", "PABox-Diagnostics/1.0")
            .post(data.toRequestBody("application/zstd".toMediaType())).build()
        return client.newCall(request).execute().use { response ->
            if (response.code == 429) throw RateLimited(response.header("Retry-After") != null)
            if (response.code != 201) throw IOException("HTTP " + response.code)
            val id = JSONObject(response.peekBody(1024).string()).getString("id")
            if (!id.matches(Regex("PA-[A-F0-9]{16}"))) throw IOException("Invalid report ID")
            id
        }
    }
}
