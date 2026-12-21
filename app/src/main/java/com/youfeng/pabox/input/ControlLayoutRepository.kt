package com.youfeng.pabox.input

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.youfeng.pabox.data.settings.InstanceSettings
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Touch, escape and classic controls each have their own saved layout. */
@Singleton
internal class ControlLayoutRepository private constructor(
    private val assets: AssetManager,
    private val instance: InstanceSettings?,
) {
    // Standalone views can render the bundled layouts without opening an app profile.
    constructor(context: Context) : this(context.assets, null)

    @Inject
    constructor(@ApplicationContext context: Context, instance: InstanceSettings) : this(context.assets, instance)

    val haptics get() = instance?.isHapticFeedback() ?: false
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
        val saved = when {
            !touchAdaptation -> instance?.getClassicControlsJson()
            inEscapeMode -> instance?.getEscapeControlsJson()
            else -> instance?.getControlsJson()
        }
        return saved?.let(::parse) ?: defaults(touchAdaptation, inEscapeMode)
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
        val instance = instance ?: return
        when {
            !touchAdaptation -> instance.setClassicControlsJson(json)
            inEscapeMode -> instance.setEscapeControlsJson(json)
            else -> instance.setControlsJson(json)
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
