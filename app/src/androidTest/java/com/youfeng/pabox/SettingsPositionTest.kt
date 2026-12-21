package com.youfeng.pabox

import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.runBlocking
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.data.settings.InstanceSettings
import com.youfeng.pabox.data.settings.LauncherPreferences
import com.youfeng.pabox.data.settings.OverlayPosition
import com.youfeng.pabox.ui.settings.SettingsViewModel
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsPositionTest {
    @Test
    fun restoresMergedButtonPositionWhenReopeningSettings() {
        val name = "overlay-position-test"
        val prefix = "inst:$name:"
        val preferences = LauncherPreferences(testPreferences(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext).launcher)
        val prefs = preferences.storage
        runBlocking { prefs.awaitReady() }
        fun reopen() = SettingsViewModel(GameSettingsRepository.from(InstanceSettings(name, preferences)))
        fun clearFixture() {
            prefs.edit { prefs.keys().filter { it.startsWith(prefix) }.forEach { remove(it) } }
            runBlocking { prefs.flush() }
        }

        clearFixture()
        try {
            assertEquals(OverlayPosition(1f, 1f), reopen().state.value.settingsPosition)
            val settings = reopen()
            val moved = Offset(0.15f, 0.85f)
            settings.moveSettings(moved)
            settings.setFpsVisible(true)
            assertEquals(OverlayPosition(moved.x, moved.y), reopen().state.value.settingsPosition)
            reopen().setFpsVisible(false)
            assertEquals(OverlayPosition(moved.x, moved.y), reopen().state.value.settingsPosition)
        } finally {
            clearFixture()
        }
    }
}
