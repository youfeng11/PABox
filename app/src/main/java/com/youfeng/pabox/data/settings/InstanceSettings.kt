package com.youfeng.pabox.data.settings

import androidx.compose.ui.geometry.Offset

/** Saved game display and input preferences. */
class InstanceSettings(instanceName: String, private val global: LauncherPreferences) {
    private val preferences = global.storage
    private val prefix = "inst:$instanceName:"

    fun usesTouchAdaptation(): Boolean = preferences.getBoolean(prefix + "touch_adaptation", true)

    fun setTouchAdaptation(enabled: Boolean) {
        preferences.edit { putBoolean(prefix + "touch_adaptation", enabled) }
    }

    fun isDragPan(): Boolean = preferences.getBoolean(prefix + "drag_pan", false)

    fun setDragPan(enabled: Boolean) {
        preferences.edit { putBoolean(prefix + "drag_pan", enabled) }
    }

    internal fun mobileGLBackend() = MobileGLBackend.from(preferences.getString(prefix + "mobilegl_backend", null))

    internal fun setMobileGLBackend(backend: MobileGLBackend) {
        preferences.edit { putString(prefix + "mobilegl_backend", backend.value) }
    }

    fun prefersMobileGL(): Boolean = preferences.getBoolean(prefix + "prefer_mobilegl", false)

    fun setPreferMobileGL(enabled: Boolean) {
        preferences.edit { putBoolean(prefix + "prefer_mobilegl", enabled) }
    }

    fun isDebugMode(): Boolean = preferences.getBoolean(prefix + "debug_mode", false)

    fun setDebugMode(enabled: Boolean) {
        preferences.edit { putBoolean(prefix + "debug_mode", enabled) }
    }

    fun isFullscreen(): Boolean = preferences.getBoolean(prefix + "fullscreen", true)

    fun setFullscreen(enabled: Boolean) {
        preferences.edit { putBoolean(prefix + "fullscreen", enabled) }
    }

    fun isFpsVisible(): Boolean = preferences.getBoolean(prefix + "show_fps", false)

    fun setFpsVisible(visible: Boolean) {
        preferences.edit { putBoolean(prefix + "show_fps", visible) }
    }

    fun getFrameRateLimit(): FrameRateLimit =
        FrameRateLimit.fromFps(preferences.getInt(prefix + "max_fps", FrameRateLimit.DEFAULT.fps))

    fun setFrameRateLimit(limit: FrameRateLimit) {
        preferences.edit { putInt(prefix + "max_fps", limit.fps) }
    }

    private fun savedPosition(name: String): Offset? {
        val x = preferences.getFloat(prefix + name + "_x", Float.NaN)
        val y = preferences.getFloat(prefix + name + "_y", Float.NaN)
        if (!x.isFinite() || !y.isFinite()) return null
        return Offset(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
    }

    // Before the overlays were merged, some players moved only the FPS counter.
    fun getSettingsButtonPosition(): Offset =
        savedPosition("settings_button") ?: savedPosition("fps_position") ?: Offset(1f, 1f)

    fun setSettingsButtonPosition(position: Offset) {
        preferences.edit {
            putFloat(prefix + "settings_button_x", position.x)
            putFloat(prefix + "settings_button_y", position.y)
        }
    }

    fun getEditorMenuPosition(): Offset? = savedPosition("editor_menu")

    fun setEditorMenuPosition(position: Offset) {
        preferences.edit {
            putFloat(prefix + "editor_menu_x", position.x)
            putFloat(prefix + "editor_menu_y", position.y)
        }
    }

    fun getUiScalePercent(): Int =
        GameUiScale.normalize(preferences.getInt(prefix + "ui_scale_pct", GameUiScale.DEFAULT))

    fun setUiScalePercent(percent: Int) {
        preferences.edit { putInt(prefix + "ui_scale_pct", GameUiScale.normalize(percent)) }
    }

    fun isHapticFeedback(): Boolean = preferences.getBoolean(prefix + "haptic", global.isHapticFeedback())

    fun getRenderScalePercent(defaultPercent: Int): Int =
        preferences.getInt(prefix + "render_scale_pct", defaultPercent)
            .coerceIn(LauncherPreferences.RENDER_SCALE_ABS_MIN, 100)

    fun setRenderScalePercent(percent: Int) {
        preferences.edit {
            putInt(prefix + "render_scale_pct", percent.coerceIn(LauncherPreferences.RENDER_SCALE_ABS_MIN, 100))
        }
    }

    fun getEffectiveRenderScale(): Float =
        getRenderScalePercent(global.getRenderScalePercent()) / 100f

    fun getControlsJson(): String? = preferences.getString(prefix + "controls", global.getControlsJson())

    internal fun getControlsLayoutVersion(): Int =
        if (preferences.contains(prefix + "controls")) preferences.getInt(prefix + "controls_version", 1)
        else global.getControlsLayoutVersion()

    internal fun getClassicControlsJson(): String? =
        preferences.getString(prefix + "classic_controls", null)
            ?: getControlsJson()?.takeIf { getControlsLayoutVersion() < LauncherPreferences.CONTROLS_LAYOUT_VERSION }

    internal fun setClassicControlsJson(json: String) {
        preferences.edit { putString(prefix + "classic_controls", json) }
    }

    internal fun getEscapeControlsJson(): String? = preferences.getString(prefix + "escape_controls", global.getEscapeControlsJson())

    internal fun getEscapeControlsVersion(): Int =
        if (preferences.contains(prefix + "escape_controls")) preferences.getInt(prefix + "escape_controls_version", 1)
        else global.getEscapeControlsVersion()

    internal fun setEscapeControlsJson(json: String) {
        preferences.edit {
            putString(prefix + "escape_controls", json)
            putInt(prefix + "escape_controls_version", 4)
        }
    }

    fun setControlsJson(json: String) {
        preferences.edit {
            if (!preferences.contains(prefix + "classic_controls")) {
                getClassicControlsJson()?.let { putString(prefix + "classic_controls", it) }
            }
            putString(prefix + "controls", json)
            putInt(prefix + "controls_version", LauncherPreferences.CONTROLS_LAYOUT_VERSION)
        }
    }
}
