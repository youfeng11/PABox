package com.youfeng.pabox.data.settings

/** Saved game display and input preferences. */
class InstanceSettings(instanceName: String, launcher: LauncherPreferences) {
    private val preferences = launcher.storage
    private val prefix = "inst:$instanceName:"

    internal fun steamCpus() = preferences.getLong(prefix + "steam_cpus", 0L)
    internal fun gameCpus() = preferences.getLong(prefix + "game_cpus", 0L)

    internal fun setSteamCpus(mask: Long) {
        preferences.edit { putLong(prefix + "steam_cpus", mask) }
    }

    internal fun setGameCpus(mask: Long) {
        preferences.edit { putLong(prefix + "game_cpus", mask) }
    }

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

    private fun savedPosition(name: String): OverlayPosition? {
        val x = preferences.getFloat(prefix + name + "_x", Float.NaN)
        val y = preferences.getFloat(prefix + name + "_y", Float.NaN)
        if (!x.isFinite() || !y.isFinite()) return null
        return OverlayPosition(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))
    }

    internal fun getSettingsButtonPosition(): OverlayPosition = savedPosition("settings_button") ?: OverlayPosition(1f, 1f)

    internal fun setSettingsButtonPosition(position: OverlayPosition) {
        preferences.edit {
            putFloat(prefix + "settings_button_x", position.x)
            putFloat(prefix + "settings_button_y", position.y)
        }
    }

    internal fun getEditorMenuPosition(): OverlayPosition? = savedPosition("editor_menu")

    internal fun setEditorMenuPosition(position: OverlayPosition) {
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

    fun isHapticFeedback(): Boolean = preferences.getBoolean(prefix + "haptic", false)

    fun getRenderScalePercent(): Int =
        ResolutionScale.clamp(preferences.getInt(prefix + "render_scale_pct", ResolutionScale.DEFAULT))

    fun setRenderScalePercent(percent: Int) {
        preferences.edit { putInt(prefix + "render_scale_pct", ResolutionScale.clamp(percent)) }
    }

    fun getControlsJson(): String? = preferences.getString(prefix + "controls", null)

    fun setControlsJson(json: String) {
        preferences.edit { putString(prefix + "controls", json) }
    }

    internal fun getClassicControlsJson(): String? = preferences.getString(prefix + "classic_controls", null)

    internal fun setClassicControlsJson(json: String) {
        preferences.edit { putString(prefix + "classic_controls", json) }
    }

    internal fun getEscapeControlsJson(): String? = preferences.getString(prefix + "escape_controls", null)

    internal fun setEscapeControlsJson(json: String) {
        preferences.edit { putString(prefix + "escape_controls", json) }
    }
}
