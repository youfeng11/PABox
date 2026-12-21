package com.youfeng.pabox.ui.settings

import com.youfeng.pabox.data.settings.FrameRateLimit
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.data.settings.MobileGLBackend
import org.junit.Assert.*
import org.junit.Test

class SettingsViewModelTest {
    @Test fun mobileGLBackendIsIndependentFromRendererPriority() {
        assertEquals(MobileGLBackend.GLES, MobileGLBackend.from(null))
        assertEquals(MobileGLBackend.GLES, MobileGLBackend.from("unknown"))
        var saved: String? = null
        val store = GameSettingsRepository(GameSettings()) { _, next -> saved = next.mobileGLBackend.value }
        val vm = SettingsViewModel(store)
        vm.applyChange(SettingChange.Backend(MobileGLBackend.VULKAN))
        assertEquals(MobileGLBackend.VULKAN, MobileGLBackend.from(saved))
        assertFalse(vm.state.value.preferMobileGL)
        vm.applyChange(SettingChange.PreferMobileGL(true))
        assertEquals(MobileGLBackend.VULKAN, vm.state.value.mobileGLBackend)
    }

    @Test fun mobileGlIsAnOptInPreferenceSharedByGameRequests() {
        val writes = mutableListOf<Boolean>()
        val store = GameSettingsRepository(GameSettings()) { _, next -> writes.add(next.preferMobileGL) }
        val home = SettingsViewModel(store)
        assertFalse(home.state.value.preferMobileGL)
        home.applyChange(SettingChange.PreferMobileGL(true))
        assertTrue(SettingsViewModel(store).state.value.preferMobileGL)
        home.applyChange(SettingChange.PreferMobileGL(true))
        home.applyChange(SettingChange.PreferMobileGL(false))
        assertEquals(listOf(true, false), writes)
    }

    @Test fun fullscreenDefaultsOnAndChangesAreSharedAcrossScreens() {
        val writes = mutableListOf<Boolean>()
        val store = GameSettingsRepository(GameSettings()) { _, next -> writes.add(next.fullscreen) }
        val home = SettingsViewModel(store)
        val game = SettingsViewModel(store)
        assertTrue(home.state.value.fullscreen)
        home.applyChange(SettingChange.Fullscreen(false))
        assertFalse(game.state.value.fullscreen)
        game.applyChange(SettingChange.Fullscreen(false))
        game.applyChange(SettingChange.Fullscreen(true))
        assertTrue(home.state.value.fullscreen)
        assertEquals(listOf(false, true), writes)
    }

    @Test fun gameUiScaleSnapsAndDoesNotChangeResolution() {
        val initial = GameSettings(resolutionPercent = 75)
        val model = SettingsViewModel(GameSettingsRepository(initial) { _, _ -> })
        assertEquals(100, model.state.value.uiScalePercent)
        for ((input, expected) in listOf(0 to 50, 107 to 105, 108 to 110, 200 to 150)) {
            model.applyChange(SettingChange.UiScale(input))
            assertEquals(initial.copy(uiScalePercent = expected), model.state.value)
        }
    }

    @Test fun debugModeIsOptInAndPersistsChangesOnly() {
        val writes = mutableListOf<Boolean>()
        val store = GameSettingsRepository(GameSettings()) { _, next -> writes.add(next.debugMode) }
        val settings = SettingsViewModel(store)
        assertFalse(settings.state.value.debugMode)
        settings.applyChange(SettingChange.DebugMode(true))
        settings.applyChange(SettingChange.DebugMode(true))
        assertTrue(settings.state.value.debugMode)
        settings.applyChange(SettingChange.DebugMode(false))
        assertEquals(listOf(true, false), writes)
    }

    @Test fun sharedSettingsArePersistedOnceAndImmediatelyVisibleAcrossScreens() {
        val writes = mutableListOf<GameSettings>()
        val store = GameSettingsRepository(GameSettings()) { _, next -> writes.add(next) }
        val home = SettingsViewModel(store)
        val game = SettingsViewModel(store)
        home.setFrameRate(FrameRateLimit.FPS_45)
        game.setFrameRate(FrameRateLimit.FPS_45)
        game.setFpsVisible(true)
        assertEquals(FrameRateLimit.FPS_45, game.state.value.frameRate)
        assertTrue(home.state.value.showFps)
        assertEquals(2, writes.size)
    }
}
