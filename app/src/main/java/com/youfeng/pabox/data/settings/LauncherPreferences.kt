package com.youfeng.pabox.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate

class LauncherPreferences private constructor(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getSharedPrefs(): SharedPreferences = prefs

    fun areDependenciesInstalled(): Boolean =
        prefs.getBoolean(KEY_DEPENDENCIES_INSTALLED, false) &&
            prefs.getInt(KEY_BUNDLE_VERSION, 0) >= BUNDLE_VERSION

    fun setDependenciesInstalled(value: Boolean) {
        prefs.edit()
            .putBoolean(KEY_DEPENDENCIES_INSTALLED, value)
            .putInt(KEY_BUNDLE_VERSION, if (value) BUNDLE_VERSION else 0)
            .apply()
    }

    fun getRenderScalePercent(): Int = prefs.getInt("render_scale_pct", 72).coerceIn(RENDER_SCALE_ABS_MIN, 100)

    fun getControlsJson(): String? = prefs.getString("input_controls", null)

    internal fun getEscapeControlsJson(): String? = prefs.getString("escape_controls", null)
    internal fun getEscapeControlsVersion(): Int = prefs.getInt("escape_controls_version", 1)
    internal fun setEscapeControlsJson(json: String) {
        prefs.edit().putString("escape_controls", json).putInt("escape_controls_version", 4).apply()
    }

    internal fun getControlsLayoutVersion(): Int = prefs.getInt("input_controls_version", 1)

    fun setControlsJson(json: String) {
        prefs.edit().putString("input_controls", json)
            .putInt("input_controls_version", CONTROLS_LAYOUT_VERSION).apply()
    }

    fun getThemeMode(): Int = prefs.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    fun isHapticFeedback(): Boolean = prefs.getBoolean("haptic", false)

    companion object {
        internal const val PREFS_NAME = "com.youfeng.pabox.PREFS"
        private const val KEY_DEPENDENCIES_INSTALLED = "areDependenciesInstalled"
        private const val KEY_BUNDLE_VERSION = "dependenciesBundleVersion"
        private const val BUNDLE_VERSION = 12
        const val RENDER_SCALE_ABS_MIN = 25
        internal const val CONTROLS_LAYOUT_VERSION = 2
        private var singleton: LauncherPreferences? = null

        @JvmStatic
        fun init(context: Context) {
            singleton = LauncherPreferences(context.applicationContext)
        }

        @JvmStatic
        fun getSingleton(): LauncherPreferences? = singleton

        @JvmStatic
        fun requireSingleton(): LauncherPreferences =
            checkNotNull(singleton) { "LauncherPreferences is not initialized" }
    }
}
