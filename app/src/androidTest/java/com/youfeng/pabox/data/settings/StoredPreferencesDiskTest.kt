package com.youfeng.pabox.data.settings

import androidx.compose.ui.geometry.Offset
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StoredPreferencesDiskTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun open(file: File, scope: CoroutineScope) = StoredPreferences(
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }), scope,
    ) { throw AssertionError(it) }

    @Test fun restoresSettingsLayoutsAndPairedPositionsAfterReopen() = runBlocking {
        val file = File(temporary.root, "settings.preferences_pb")
        var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var prefs = open(file, scope)
            prefs.awaitReady()
            var store = InstanceSettings("prison", LauncherPreferences(prefs))
            store.setRenderScalePercent(64)
            store.setPreferMobileGL(true)
            store.setMobileGLBackend(MobileGLBackend.VULKAN)
            store.setFullscreen(false)
            store.setTouchAdaptation(false)
            store.setFpsVisible(true)
            store.setSettingsButtonPosition(Offset(0.2f, 0.8f))
            store.setEditorMenuPosition(Offset(0.4f, 0.6f))
            store.setClassicControlsJson("classic-layout")
            store.setControlsJson("touch-layout")
            store.setEscapeControlsJson("escape-layout")
            withTimeout(10_000) { prefs.flush() }
            scope.coroutineContext[Job]!!.cancelAndJoin()
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            prefs = open(file, scope)
            prefs.awaitReady()
            store = InstanceSettings("prison", LauncherPreferences(prefs))
            val settings = GameSettingsRepository.from(store).state.value
            assertEquals(64, settings.resolutionPercent)
            assertEquals(MobileGLBackend.VULKAN, settings.mobileGLBackend)
            assertTrue(settings.preferMobileGL)
            assertFalse(settings.fullscreen)
            assertFalse(settings.touchAdaptation)
            assertTrue(settings.showFps)
            assertEquals(Offset(0.2f, 0.8f), settings.settingsPosition)
            assertEquals(Offset(0.4f, 0.6f), settings.editorPosition)
            assertEquals("classic-layout", store.getClassicControlsJson())
            assertEquals("touch-layout", store.getControlsJson())
            assertEquals("escape-layout", store.getEscapeControlsJson())
            assertEquals(2, store.getControlsLayoutVersion())
            assertEquals(4, store.getEscapeControlsVersion())
        } finally { scope.coroutineContext[Job]!!.cancelAndJoin() }
    }

    @Test fun concurrentEditsPersistAllUpdatesAndRemoveKeys() = runBlocking {
        val file = File(temporary.root, "concurrent.preferences_pb")
        var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            var prefs = open(file, scope)
            prefs.awaitReady()
            coroutineScope {
                repeat(100) {
                    launch(Dispatchers.Default) {
                        prefs.edit {
                            val next = prefs.getInt("count", 0) + 1
                            putInt("count", next)
                            putInt("paired", next)
                        }
                    }
                }
            }
            assertEquals(100, prefs.getInt("count", 0))
            withTimeout(10_000) { prefs.flush() }
            scope.coroutineContext[Job]!!.cancelAndJoin()
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            prefs = open(file, scope)
            prefs.awaitReady()
            assertEquals(100, prefs.getInt("count", 0))
            assertEquals(100, prefs.getInt("paired", 0))
            prefs.edit { remove("paired"); putString("layout", null) }
            withTimeout(10_000) { prefs.flush() }
            assertFalse(prefs.contains("paired"))
            assertNull(prefs.getString("layout", null))
        } finally { scope.coroutineContext[Job]!!.cancelAndJoin() }
    }

}
