package com.youfeng.pabox

import android.content.Context
import android.content.ContextWrapper
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.data.settings.InstanceSettings
import com.youfeng.pabox.data.settings.LauncherPreferences
import com.youfeng.pabox.data.settings.MobileGLBackend
import com.youfeng.pabox.data.settings.PreferenceFiles
import androidx.compose.ui.geometry.Offset
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** Synthetic legacy profiles only: never edits the user's real preferences. */
class DataStoreMigrationTest {
    @Test fun migratesAllLegacyStoresAndKeepsCurrentValuesOnRestart() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = "migration-test-" + UUID.randomUUID()
        val directory = File(base.cacheDir, prefix).apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = directory
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences("$prefix-$name", mode)
            override fun deleteSharedPreferences(name: String) = base.deleteSharedPreferences("$prefix-$name")
        }
        val sources = listOf("com.youfeng.pabox.PREFS", "com.rimdroid.PREFS", "pridroid_gamepad",
            "steam_startup_times", "diagnostic-alerts")
        var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val gamePrefix = "inst:prison:"
        try {
            assertTrue(context.getSharedPreferences(sources[0], 0).edit()
                .putInt(gamePrefix + "render_scale_pct", 72)
                .putString(gamePrefix + "mobilegl_backend", "DirectVulkan")
                .putBoolean(gamePrefix + "prefer_mobilegl", true)
                .putFloat(gamePrefix + "settings_button_x", 0.3f)
                .putFloat(gamePrefix + "settings_button_y", 0.7f)
                .putString(gamePrefix + "controls", "touch-layout")
                .putInt(gamePrefix + "controls_version", 2)
                .putString(gamePrefix + "escape_controls", "escape-layout")
                .putInt(gamePrefix + "escape_controls_version", 4)
                .putBoolean("areDependenciesInstalled", true)
                .putInt("dependenciesBundleVersion", 12)
                .commit())
            assertTrue(context.getSharedPreferences(sources[1], 0).edit()
                .putInt(gamePrefix + "render_scale_pct", 30)
                .putBoolean(gamePrefix + "show_fps", true).commit())
            assertTrue(context.getSharedPreferences(sources[2], 0).edit()
                .putString("button_mapping", "1,2,3,4,5,6,7,8,9,10,11").commit())
            assertTrue(context.getSharedPreferences(sources[3], 0).edit()
                .putBoolean("game_shown", true).putLong("GAME_latest", 12_345).commit())
            assertTrue(context.getSharedPreferences(sources[4], 0).edit().putLong("started", 123L).commit())
            var files = PreferenceFiles(context, scope)
            files.awaitReady()
            fun verify() {
                val launcher = LauncherPreferences(files.launcher)
                val store = InstanceSettings("prison", launcher)
                val settings = GameSettingsRepository.from(store).state.value
                assertEquals(72, settings.resolutionPercent)
                assertTrue(settings.showFps)
                assertTrue(settings.preferMobileGL)
                assertEquals(MobileGLBackend.VULKAN, settings.mobileGLBackend)
                assertEquals(Offset(0.3f, 0.7f), settings.settingsPosition)
                assertEquals("touch-layout", store.getControlsJson())
                assertEquals("escape-layout", store.getEscapeControlsJson())
                assertTrue(launcher.areDependenciesInstalled())
                assertEquals("1,2,3,4,5,6,7,8,9,10,11", files.gamepad.getString("button_mapping", null))
                assertTrue(files.startup.getBoolean("game_shown", false))
                assertEquals(12_345L, files.startup.getLong("GAME_latest", 0))
                assertEquals(123L, files.diagnostics.getLong("started", 0))
            }
            verify()
            val instance = InstanceSettings("prison", LauncherPreferences(files.launcher))
            assertTrue(!instance.isDebugMode())
            GameSettingsRepository.from(instance).change { it.copy(debugMode = true, uiScalePercent = 125) }
            sources.forEach { assertTrue(context.getSharedPreferences(it, 0).all.isEmpty()) }
            files.launcher.edit { putInt(gamePrefix + "max_fps", 45) }
            files.flush()
            scope.coroutineContext[Job]!!.cancelAndJoin()
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            files = PreferenceFiles(context, scope)
            files.awaitReady()
            verify()
            val reopened = InstanceSettings("prison", LauncherPreferences(files.launcher))
            assertEquals(125, GameSettingsRepository.from(reopened).state.value.uiScalePercent)
            assertTrue(GameSettingsRepository.from(reopened).state.value.debugMode)
            assertEquals(45, files.launcher.getInt(gamePrefix + "max_fps", 0))
        } finally {
            scope.coroutineContext[Job]!!.cancelAndJoin()
            sources.forEach { context.deleteSharedPreferences(it) }
            directory.deleteRecursively()
        }
    }
}
