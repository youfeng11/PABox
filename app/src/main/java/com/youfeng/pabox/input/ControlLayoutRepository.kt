package com.youfeng.pabox.input

import android.content.res.AssetManager
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.youfeng.pabox.data.settings.InstanceSettings
import com.youfeng.pabox.data.settings.LauncherPreferences

/** Reads, migrates and persists the three existing control layouts. */
internal class ControlLayoutRepository(private val assets: AssetManager, instanceName: String?) {
    private val instance = instanceName?.let(::InstanceSettings)
    val haptics get() = instance?.isHapticFeedback() ?: (LauncherPreferences.getSingleton()?.isHapticFeedback() == true)
    val touchEnabled get() = instance?.usesTouchAdaptation() ?: true
    fun encode(elements: List<ControlElementDescription>) = GSON.toJson(elements)

    private val classicLayout by lazy { readLayout(CLASSIC_ASSET) }
    private val defaultLayout by lazy { readLayout(DEFAULT_ASSET) }
    private val escapeLayout by lazy { readLayout(ESCAPE_ASSET) }

    private fun parse(json: String): List<ControlElementDescription?>? = try {
        GSON.fromJson(json, LAYOUT_TYPE)
    } catch (error: Exception) {
        Log.w(TAG, "parse layout failed: ${error.message}")
        null
    }

    fun load(touchAdaptation: Boolean, inEscapeMode: Boolean): List<ControlElementDescription?> {
        if (touchAdaptation && inEscapeMode) {
            val saved = (instance?.getEscapeControlsJson()
                ?: LauncherPreferences.getSingleton()?.getEscapeControlsJson())?.let(::parse)
            val version = instance?.getEscapeControlsVersion()
                ?: LauncherPreferences.getSingleton()?.getEscapeControlsVersion() ?: 1
            val additions = if (saved != null) escapeLayout.filter { description ->
                val binding = description?.bindings?.firstOrNull()
                val required = (version < 2 && binding == Binding.CYCLE_ESCAPE_TARGET.name) ||
                    (version < 3 && binding == Binding.END_ESCAPE_FIGHT.name) ||
                    (version < 4 && binding == Binding.PICK_UP_FLOOR_ITEM.name)
                required && saved.none { it?.bindings?.firstOrNull() == binding }
            } else emptyList()
            if (saved != null && version < 3) {
                saved.filterNotNull().filter { it.type == "WASD_STICK" &&
                    it.bindings?.toList() == listOf("KEY_W", "KEY_D", "KEY_S", "KEY_A") }
                    .forEach { it.sprint = true }
            }
            val layout = if (saved != null) saved + additions else escapeLayout
            if (saved != null && version < 4) save(true, true, GSON.toJson(layout))
            return layout
        }
        if (!touchAdaptation) {
            val saved = instance?.getClassicControlsJson()?.let(::parse)
            return saved?.also(::addDefaultIcons) ?: classicLayout
        }
        val launcher = LauncherPreferences.getSingleton()
        val saved = (instance?.getControlsJson() ?: launcher?.getControlsJson())?.let(::parse)
        if (saved == null) return defaultLayout

        addDefaultIcons(saved)
        val version = instance?.getControlsLayoutVersion() ?: launcher?.getControlsLayoutVersion() ?: 1
        return if (version >= LauncherPreferences.CONTROLS_LAYOUT_VERSION) {
            saved
        } else if (GSON.toJson(saved) == GSON.toJson(classicLayout)) {
            defaultLayout
        } else {
            val place = Binding.CONFIRM_PLACEMENT.name
            val defaultPlacement = defaultLayout.find { it?.bindings?.firstOrNull() == place }
            val needsPlacement = saved.none { it?.bindings?.firstOrNull() == place }
            if (needsPlacement && defaultPlacement != null) saved + defaultPlacement else saved
        }
    }

    /** Restore icons to older layouts when both the original button label and binding still match. */
    private fun addDefaultIcons(descriptions: List<ControlElementDescription?>) {
        val icons = mutableMapOf<String, String>()
        for (description in classicLayout) {
            val key = description?.let(::buttonIconKey) ?: continue
            val icon = description.icon ?: continue
            icons[key] = icon
        }
        for (description in descriptions) {
            if (description == null || description.icon != null) continue
            val key = buttonIconKey(description) ?: continue
            description.icon = icons[key]
        }
    }

    private fun buttonIconKey(description: ControlElementDescription): String? {
        val label = description.text ?: return null
        val bindings = description.bindings ?: return null
        if (description.type != "BUTTON" || bindings.isEmpty()) return null
        return "$label|${bindings[0]}"
    }

    fun defaults(touchAdaptation: Boolean, inEscapeMode: Boolean) = when {
        !touchAdaptation -> classicLayout
        inEscapeMode -> escapeLayout
        else -> defaultLayout
    }

    private fun readLayout(asset: String): List<ControlElementDescription?> = try {
        assets.open(asset).bufferedReader().use { input ->
            parse(input.readText()).orEmpty()
        }
    } catch (error: Exception) {
        Log.e(TAG, "control layout asset read failed: ${error.message}")
        emptyList()
    }

    fun save(touchAdaptation: Boolean, inEscapeMode: Boolean, json: String) {
        if (touchAdaptation && inEscapeMode) {
            if (instance != null) instance.setEscapeControlsJson(json)
            else LauncherPreferences.getSingleton()?.setEscapeControlsJson(json)
            return
        }
        if (instance != null) {
            val settings = instance
            if (touchAdaptation) settings.setControlsJson(json)
            else settings.setClassicControlsJson(json)
        } else {
            LauncherPreferences.getSingleton()?.setControlsJson(json)
        }
    }

    companion object {
        private const val DEFAULT_ASSET = "default_controls.json"
        private const val ESCAPE_ASSET = "escape_controls.json"
        private const val CLASSIC_ASSET = "classic_controls.json"
        private const val TAG = "PABox/Controls"
        private val GSON = Gson()
        private val LAYOUT_TYPE = object : TypeToken<ArrayList<ControlElementDescription?>>() {}.type
    }
}
