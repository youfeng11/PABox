package com.youfeng.pabox.diagnostics

import android.app.ActivityManager
import android.content.Context
import com.youfeng.pabox.PABoxApplication
import com.youfeng.pabox.data.settings.PreferenceFiles
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject

/** Called once in the app's IO scope. The logger can start immediately even if DataStore is busy. */
internal class PreviousRunCheck @Inject constructor(
    @param:ApplicationContext private val context: Context,
    files: PreferenceFiles,
    private val alerts: DiagnosticAlerts,
) {
    private val prefs = files.diagnostics

    suspend fun check(started: Long) {
        prefs.awaitReady()
        val since = prefs.getLong("started", 0L)
        prefs.edit { putLong("started", started) }
        if (since <= 0 || started <= since) return
        val crash = File(context.filesDir, PABoxApplication.CRASH_LOG).lastModified()
        val exit = try {
            context.getSystemService(ActivityManager::class.java)
                .getHistoricalProcessExitReasons(context.packageName, 0, 10)
                .firstOrNull { it.processName == context.packageName && it.timestamp in since until started }
        } catch (_: RuntimeException) {
            null
        }
        if (crash in since until started || (exit != null && DiagnosticAlerts.unexpectedExit(exit.reason, exit.status, exit.importance))) {
            alerts.show(DiagnosticAlerts.Reason.PREVIOUS_CRASH)
        }
    }
}
