package com.youfeng.pabox.diagnostics

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.youfeng.pabox.data.ReportSnapshot
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LogFileProvider : FileProvider()

internal object LogShare {
    private const val DIRECTORY = "shared-logs"

    fun prune(cache: File) {
        val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        cache.resolve(DIRECTORY).listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) file.delete()
        }
    }

    internal fun write(files: File, cache: File, reports: File, snapshot: ReportSnapshot): File {
        require(snapshot.text.isNotBlank())
        prune(cache)
        val directory = cache.resolve(DIRECTORY)
        if (!directory.mkdirs() && !directory.isDirectory) throw IOException("Cannot create log share directory")
        val file = File.createTempFile("PABox-logs-", ".zip", directory)
        try {
            LocalLogArchive.write(file, files, cache, reports, snapshot.text)
            return file
        } catch (failure: Exception) {
            file.delete()
            throw failure
        }
    }

    suspend fun intent(context: Context, snapshot: ReportSnapshot): Intent = withContext(Dispatchers.IO) {
        val file = write(context.filesDir, context.cacheDir, context.noBackupFilesDir.resolve("reports"), snapshot)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.logs", file)
        Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
