package com.youfeng.pabox.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.github.luben.zstd.Zstd
import com.github.luben.zstd.ZstdCompressCtx
import com.youfeng.pabox.data.ReportRepository
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.Buffer
import okio.ByteString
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
                val trace = if (Build.VERSION.SDK_INT >= 31 && info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                    try {
                        info.traceInputStream?.use(AndroidTombstone::read).orEmpty()
                    } catch (_: IOException) {
                        "" // A tombstone can expire while the report is being prepared.
                    } catch (_: RuntimeException) {
                        "" // An unavailable system trace must not hide other exit reports.
                    }
                } else ""
                "Exit " + info.timestamp + " " + reason + " status=" + info.status +
                    " pssKiB=" + info.pss + " rssKiB=" + info.rss + "\n" + trace
            }
        } catch (_: RuntimeException) {
            ""
        }
        return exits + SessionLogs.snapshot(context.filesDir, context.cacheDir, context.noBackupFilesDir.resolve("reports"))
    }

    // Concatenated Zstd frames bound the native level-22 workspace. Fit the
    // reviewed UTF-8 report to the actual wire limit, cutting only at line ends.
    fun compress(report: String, limit: Int = MAX_UPLOAD_BYTES): ByteString {
        val input = report.toByteArray()
        val output = Buffer()
        var start = 0
        ZstdCompressCtx().use { ctx ->
            ctx.setLevel(Zstd.maxCompressionLevel()).setChecksum(true)
            while (start < input.size) {
                var end = minOf(input.size, start + BLOCK)
                while (end < input.size && end > start && input[end - 1] != 10.toByte()) end--
                if (end == start) break
                var frame = ctx.compress(input.copyOfRange(start, end))
                val remaining = limit - output.size.toInt()
                if (frame.size > remaining) {
                    // Use the observed compression ratio to fit a partial last frame.
                    while (frame.size > remaining) {
                        val length = (end - start).toLong() * remaining * 95 / (frame.size * 100L)
                        end = start + length.toInt()
                        while (end > start && input[end - 1] != 10.toByte()) end--
                        if (end == start) return output.readByteString()
                        frame = ctx.compress(input.copyOfRange(start, end))
                    }
                    output.write(frame)
                    break
                }
                output.write(frame)
                start = end
            }
        }
        return output.readByteString()
    }

    private val client by lazy {
        OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false).retryOnConnectionFailure(false).build()
    }

    suspend fun upload(data: ByteString): String {
        require(data.size in 1..MAX_UPLOAD_BYTES)
        val request = Request.Builder()
            .url("https://pabox-logs.youfeng11.workers.dev/upload")
            .header("User-Agent", "PABox-Diagnostics/1.0")
            .post(data.toRequestBody("application/zstd".toMediaType())).build()
        return suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWith(Result.failure(e))
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching { response.use(::parseResponse) })
                }
            })
        }
    }

    private fun parseResponse(response: Response): String {
        if (response.code == 429) throw ReportRepository.RateLimited(response.header("Retry-After") != null)
        if (response.code != 201) throw IOException("HTTP " + response.code)
        val id = JSONObject(response.peekBody(1024).string()).getString("id")
        if (!id.matches(Regex("PA-[A-F0-9]{16}"))) throw IOException("Invalid report ID")
        return id
    }
}
