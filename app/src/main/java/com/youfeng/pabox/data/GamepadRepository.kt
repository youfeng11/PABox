package com.youfeng.pabox.data

import com.youfeng.pabox.data.settings.PreferenceFiles
import com.youfeng.pabox.input.GamepadMapping
import javax.inject.Inject
import javax.inject.Singleton

internal interface GamepadRepository {
    fun keys(): List<Int>
    fun save(keys: List<Int>)
    fun reset()
}

@Singleton
internal class DataStoreGamepadRepository @Inject constructor(files: PreferenceFiles) : GamepadRepository {
    private val preferences = files.gamepad

    override fun keys() = GamepadMapping.decode(preferences.getString(KEY_MAPPING, null))

    override fun save(keys: List<Int>) {
        require(keys.size == GamepadMapping.COUNT)
        preferences.edit { putString(KEY_MAPPING, keys.joinToString(",")) }
    }

    override fun reset() {
        preferences.edit { remove(KEY_MAPPING) }
    }

    private companion object { const val KEY_MAPPING = "button_mapping" }
}
