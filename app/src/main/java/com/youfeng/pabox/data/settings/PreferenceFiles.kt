package com.youfeng.pabox.data.settings

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One DataStore owner per file, including callers outside Hilt such as the gamepad handler. */
internal class PreferenceFiles internal constructor(
    private val appContext: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val writeFailure = MutableStateFlow<Exception?>(null)
    val failures = writeFailure.asStateFlow()

    private fun file(name: String, vararg legacy: String) = StoredPreferences(
        PreferenceDataStoreFactory.create(
            migrations = legacy.map { SharedPreferencesMigration(appContext, it) },
            scope = scope,
            produceFile = { appContext.preferencesDataStoreFile(name) },
        ),
        scope,
    ) { failure ->
        Log.e("PABox/Settings", "Cannot persist $name; retrying without dropping pending edits", failure)
        writeFailure.value = failure
    }

    // Current PABox values take precedence over values from the pre-rename application.
    val launcher = file("launcher", LauncherPreferences.PREFS_NAME, "com.rimdroid.PREFS")
    val gamepad = file("gamepad", "pridroid_gamepad")
    val startup = file("startup", "steam_startup_times")
    val diagnostics = file("diagnostics", "diagnostic-alerts")

    suspend fun awaitReady() {
        launcher.awaitReady()
        gamepad.awaitReady()
        startup.awaitReady()
        diagnostics.awaitReady()
    }

    suspend fun flush() {
        launcher.flush()
        gamepad.flush()
        startup.flush()
        diagnostics.flush()
    }

    companion object {
        private val instances = ConcurrentHashMap<String, PreferenceFiles>()
        fun get(context: Context): PreferenceFiles {
            val app = context.applicationContext
            return instances.computeIfAbsent(app.filesDir.absolutePath) { PreferenceFiles(app) }
        }
    }
}
