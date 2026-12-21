package com.youfeng.pabox.data.settings

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LauncherPreferences internal constructor(internal val storage: StoredPreferences) {
    @Inject constructor(@ApplicationContext context: Context) : this(PreferenceFiles.get(context).launcher)

    fun areDependenciesInstalled(): Boolean =
        storage.getBoolean(KEY_DEPENDENCIES_INSTALLED, false) &&
            storage.getInt(KEY_BUNDLE_VERSION, 0) >= BUNDLE_VERSION

    fun setDependenciesInstalled(value: Boolean) {
        storage.edit {
            putBoolean(KEY_DEPENDENCIES_INSTALLED, value)
            putInt(KEY_BUNDLE_VERSION, if (value) BUNDLE_VERSION else 0)
        }
    }

    companion object {
        private const val KEY_DEPENDENCIES_INSTALLED = "areDependenciesInstalled"
        private const val KEY_BUNDLE_VERSION = "dependenciesBundleVersion"
        private const val BUNDLE_VERSION = 12
    }
}
