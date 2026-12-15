package com.youfeng.pabox.data

import android.content.Context
import com.youfeng.pabox.diagnostics.DiagnosticReport
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal interface ReportRepository {
    class RateLimited(val daily: Boolean) : IOException()

    suspend fun prepare(): ReportSnapshot
    suspend fun upload(snapshot: ReportSnapshot): String
}

internal class ReportSnapshot(val text: String) {
    // Build the preview away from composition. Never keep reports in saved state.
    val lines = text.lines()
}

@Singleton
internal class AndroidReportRepository @Inject constructor(@param:ApplicationContext private val app: Context) : ReportRepository {
    override suspend fun prepare() = withContext(Dispatchers.IO) {
        ReportSnapshot(DiagnosticReport.snapshot(app))
    }

    override suspend fun upload(snapshot: ReportSnapshot): String {
        val data = withContext(Dispatchers.Default) { DiagnosticReport.compress(snapshot.text) }
        return DiagnosticReport.upload(data)
    }
}
