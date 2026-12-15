package com.youfeng.pabox

import android.app.Application
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import com.youfeng.pabox.data.settings.LauncherPreferences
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
    @Inject internal lateinit var preferences: LauncherPreferences

    override fun onCreate() {
        super.onCreate()
        installCrashLogger()
        val process = getProcessName()
        if (process == null || process == packageName) LauncherLog.init(this, alerts)
        migrateLegacyPreferences()
        AppCompatDelegate.setDefaultNightMode(preferences.getThemeMode())
    }

    /** Merge missing values from the pre-rename preferences, then remove the old file on commit. */
    private fun migrateLegacyPreferences() {
        val current = getSharedPreferences(LauncherPreferences.PREFS_NAME, MODE_PRIVATE)
        if (current.getBoolean(PREFS_MIGRATION_KEY, false)) return

        val legacy = getSharedPreferences(LEGACY_PREFS_NAME, MODE_PRIVATE)
        val editor = current.edit()
        var copied = 0

        for ((key, value) in legacy.all) {
            if (current.contains(key)) continue
            when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is Float -> editor.putFloat(key, value)
                is Set<*> -> {
                    val strings = value.filterIsInstance<String>()
                    if (strings.size != value.size) continue
                    editor.putStringSet(key, strings.toSet())
                }
                else -> continue
            }
            copied++
        }

        editor.putBoolean(PREFS_MIGRATION_KEY, true)
        if (editor.commit()) {
            val deleted = deleteSharedPreferences(LEGACY_PREFS_NAME)
            Log.i(TAG, "Migrated $copied legacy preference(s); old file deleted=$deleted")
        } else {
            Log.e(TAG, "Legacy preferences migration commit failed; keeping old file")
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
        private const val LEGACY_PREFS_NAME = "com.rimdroid.PREFS"
        private const val PREFS_MIGRATION_KEY = "_migrated_from_rimdroid_prefs_v1"
        const val CRASH_LOG = "crash_uncaught.log"
    }
}
