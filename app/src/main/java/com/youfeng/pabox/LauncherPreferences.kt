package com.youfeng.pabox

import android.content.Context
import android.content.SharedPreferences
import androidx.appcompat.app.AppCompatDelegate

class LauncherPreferences private constructor(context: Context) {
    private val prefs = context.getSharedPreferences(C.shprefs.NAME, Context.MODE_PRIVATE)

    fun getSharedPrefs(): SharedPreferences = prefs

    fun areDependenciesInstalled(): Boolean =
        prefs.getBoolean(C.shprefs.keys.ARE_DEPENDENCIES_INSTALLED, false) &&
            prefs.getInt(C.shprefs.keys.DEPENDENCIES_BUNDLE_VERSION, 0) >= C.deps.BUNDLE_VERSION

    fun setDependenciesInstalled(value: Boolean) {
        prefs.edit()
            .putBoolean(C.shprefs.keys.ARE_DEPENDENCIES_INSTALLED, value)
            .putInt(C.shprefs.keys.DEPENDENCIES_BUNDLE_VERSION, if (value) C.deps.BUNDLE_VERSION else 0)
            .apply()
    }

    fun getRenderScalePercent(): Int = prefs.getInt("render_scale_pct", 72).coerceIn(RENDER_SCALE_ABS_MIN, 100)

    @Suppress("UNUSED_PARAMETER")
    fun getEffectiveRenderScale(surfaceW: Int, surfaceH: Int): Float = getRenderScalePercent() / 100f

    fun getControlsJson(): String? = prefs.getString("input_controls", null)

    internal fun getEscapeControlsJson(): String? = prefs.getString("escape_controls", null)
    internal fun getEscapeControlsVersion(): Int = prefs.getInt("escape_controls_version", 1)
    internal fun setEscapeControlsJson(json: String) {
        prefs.edit().putString("escape_controls", json).putInt("escape_controls_version", 3).apply()
    }

    internal fun getControlsLayoutVersion(): Int = prefs.getInt("input_controls_version", 1)

    fun setControlsJson(json: String) {
        prefs.edit().putString("input_controls", json)
            .putInt("input_controls_version", CONTROLS_LAYOUT_VERSION).apply()
    }

    fun getThemeMode(): Int = prefs.getInt("theme_mode", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    fun isHapticFeedback(): Boolean = prefs.getBoolean("haptic", false)

    companion object {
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
