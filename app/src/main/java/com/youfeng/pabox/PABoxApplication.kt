package com.youfeng.pabox

import android.app.Application
import android.util.Log
import com.youfeng.pabox.data.settings.PreferenceFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import com.youfeng.pabox.diagnostics.DiagnosticAlerts
import com.youfeng.pabox.diagnostics.LauncherLog
import dagger.hilt.android.HiltAndroidApp
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.util.Date
import javax.inject.Inject

@HiltAndroidApp
class PABoxApplication : Application() {
    @Inject internal lateinit var alerts: DiagnosticAlerts
    private val settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        installCrashLogger()
        val process = getProcessName()
        if (process == null || process == packageName) LauncherLog.init(this, alerts)
        settingsScope.launch {
            PreferenceFiles.get(this@PABoxApplication).failures.collect {
                if (it != null) alerts.show(DiagnosticAlerts.Reason.RUNTIME)
            }
        }
    }

    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val logFile = File(filesDir, CRASH_LOG)
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                Log.e(TAG, "Uncaught exception on thread '${thread.name}'", error)
                runCatching {
                    PrintWriter(FileWriter(logFile, true)).use { writer ->
                        writer.println("=== UNCAUGHT ${Date()}  thread='${thread.name}' ===")
                        error.printStackTrace(writer)
                        writer.println()
                        if (writer.checkError()) Log.w(TAG, "Could not flush crash log")
                    }
                }.onFailure { Log.w(TAG, "Could not write crash log", it) }
                runCatching {
                    LauncherLog.line("UNCAUGHT on thread '${thread.name}': ${Log.getStackTraceString(error)}")
                }.onFailure { Log.w(TAG, "Could not append crash to launcher log", it) }
            } finally {
                previous?.uncaughtException(thread, error)
            }
        }
    }

    companion object {
        private const val TAG = "PABox"
        const val CRASH_LOG = "crash_uncaught.log"
    }
}
