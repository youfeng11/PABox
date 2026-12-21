package com.youfeng.pabox.data.settings

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import com.youfeng.pabox.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal fun interface SettingsLoader {
    suspend fun awaitReady()
}

/** The application component owns all four DataStores and their ordered writers. */
@Singleton
internal class PreferenceFiles @Inject constructor(
    @param:ApplicationContext private val appContext: Context,
    @param:ApplicationScope private val scope: CoroutineScope,
) : SettingsLoader {
    private val writeFailure = MutableStateFlow<Exception?>(null)
    val failures = writeFailure.asStateFlow()

    private fun file(name: String) = StoredPreferences(
        PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { appContext.preferencesDataStoreFile(name) },
        ),
        scope,
    ) { failure ->
        Log.e("PABox/Settings", "Cannot persist $name; retrying without dropping pending edits", failure)
        writeFailure.value = failure
    }

    val launcher = file("launcher")
    val gamepad = file("gamepad")
    val startup = file("startup")
    val diagnostics = file("diagnostics")

    override suspend fun awaitReady() {
        try {
            launcher.awaitReady()
            gamepad.awaitReady()
            startup.awaitReady()
            diagnostics.awaitReady()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.e("PABox/Settings", "Cannot load settings", failure)
            throw failure
        }
    }

    suspend fun flush() {
        launcher.flush()
        gamepad.flush()
        startup.flush()
        diagnostics.flush()
    }
}
