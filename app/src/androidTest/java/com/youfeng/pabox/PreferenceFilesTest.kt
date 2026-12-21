package com.youfeng.pabox

import android.content.Context
import android.content.ContextWrapper
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.data.settings.InstanceSettings
import com.youfeng.pabox.data.settings.LauncherPreferences
import com.youfeng.pabox.data.settings.PreferenceFiles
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

class PreferenceFilesTest {
    @Test fun storesRemainIndependentAfterRestart() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(base.cacheDir, "preferences-" + UUID.randomUUID()).apply { mkdirs() }
        val context = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = directory
        }
        var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var files = PreferenceFiles(context, scope)
            files.awaitReady()
            val game = InstanceSettings("prison", LauncherPreferences(files.launcher))
            game.setControlsJson("custom")
            assertNull(game.getClassicControlsJson())
            assertNull(game.getEscapeControlsJson())
            game.setDebugMode(true)
            game.setUiScalePercent(125)
            files.gamepad.edit { putLong("value", 12L) }
            files.startup.edit { putLong("value", 34L) }
            files.diagnostics.edit { putLong("value", 56L) }
            files.flush()
            scope.coroutineContext[Job]!!.cancelAndJoin()
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            files = PreferenceFiles(context, scope)
            files.awaitReady()
            val reopened = InstanceSettings("prison", LauncherPreferences(files.launcher))
            assertEquals("custom", reopened.getControlsJson())
            assertNull(reopened.getClassicControlsJson())
            assertNull(reopened.getEscapeControlsJson())
            val settings = GameSettingsRepository.from(reopened).state.value
            assertEquals(125, settings.uiScalePercent)
            assertTrue(settings.debugMode)
            assertEquals(12L, files.gamepad.getLong("value", 0))
            assertEquals(34L, files.startup.getLong("value", 0))
            assertEquals(56L, files.diagnostics.getLong("value", 0))
        } finally {
            scope.coroutineContext[Job]!!.cancelAndJoin()
            directory.deleteRecursively()
        }
    }
}
