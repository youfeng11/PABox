package com.youfeng.pabox

import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.runBlocking
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.data.settings.InstanceSettings
import com.youfeng.pabox.data.settings.LauncherPreferences
import com.youfeng.pabox.ui.settings.SettingsViewModel
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsPositionTest {
    @Test
    fun restoresMergedButtonPositionWhenReopeningSettings() {
        val name = "overlay-position-test"
        val prefix = "inst:$name:"
        val preferences = LauncherPreferences(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext)
        val prefs = preferences.storage
        runBlocking { prefs.awaitReady() }
        fun reopen() = SettingsViewModel(GameSettingsRepository.from(InstanceSettings(name, preferences)))
        fun clearFixture() {
            prefs.edit { prefs.keys().filter { it.startsWith(prefix) }.forEach { remove(it) } }
            runBlocking { prefs.flush() }
        }

        clearFixture()
        try {
            assertEquals(Offset(1f, 1f), reopen().state.value.settingsPosition)
            prefs.edit {
                putFloat(prefix + "fps_position_x", 0.7f)
                putFloat(prefix + "fps_position_y", 0.2f)
            }
            val settings = reopen()
            assertEquals(Offset(0.7f, 0.2f), settings.state.value.settingsPosition)

            val moved = Offset(0.15f, 0.85f)
            settings.moveSettings(moved)
            settings.setFpsVisible(true)
            assertEquals(moved, reopen().state.value.settingsPosition)
            reopen().setFpsVisible(false)
            assertEquals(moved, reopen().state.value.settingsPosition)
        } finally {
            clearFixture()
        }
    }
}
