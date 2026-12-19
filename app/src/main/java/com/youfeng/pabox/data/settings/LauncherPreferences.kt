package com.youfeng.pabox.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LauncherPreferences @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSharedPrefs(): SharedPreferences = prefs

    fun areDependenciesInstalled(): Boolean =
        prefs.getBoolean(KEY_DEPENDENCIES_INSTALLED, false) &&
            prefs.getInt(KEY_BUNDLE_VERSION, 0) >= BUNDLE_VERSION

    fun setDependenciesInstalled(value: Boolean) {
        prefs.edit {
            putBoolean(KEY_DEPENDENCIES_INSTALLED, value)
            putInt(KEY_BUNDLE_VERSION, if (value) BUNDLE_VERSION else 0)
        }
    }

    fun getRenderScalePercent(): Int = prefs.getInt("render_scale_pct", 100).coerceIn(RENDER_SCALE_ABS_MIN, 100)

    fun getControlsJson(): String? = prefs.getString("input_controls", null)

    internal fun getEscapeControlsJson(): String? = prefs.getString("escape_controls", null)
    internal fun getEscapeControlsVersion(): Int = prefs.getInt("escape_controls_version", 1)

    internal fun getControlsLayoutVersion(): Int = prefs.getInt("input_controls_version", 1)

    fun getThemeMode(): Int = prefs.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    fun isHapticFeedback(): Boolean = prefs.getBoolean("haptic", false)

    companion object {
        internal const val PREFS_NAME = "com.youfeng.pabox.PREFS"
        private const val KEY_DEPENDENCIES_INSTALLED = "areDependenciesInstalled"
        private const val KEY_BUNDLE_VERSION = "dependenciesBundleVersion"
        private const val BUNDLE_VERSION = 12
        const val RENDER_SCALE_ABS_MIN = 25
        internal const val CONTROLS_LAYOUT_VERSION = 2
    }
}
