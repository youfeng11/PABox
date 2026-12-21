package com.youfeng.pabox.data.settings

class LauncherPreferences internal constructor(internal val storage: StoredPreferences) {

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
