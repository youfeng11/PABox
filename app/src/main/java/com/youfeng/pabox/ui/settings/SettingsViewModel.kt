package com.youfeng.pabox.ui.settings

import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.ViewModel
import com.youfeng.pabox.data.settings.FrameRateLimit
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.data.settings.GameUiScale
import com.youfeng.pabox.data.settings.MobileGLBackend
import com.youfeng.pabox.data.settings.OverlayPosition
import com.youfeng.pabox.data.settings.ResolutionScale
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

internal sealed interface SettingChange {
    data class Resolution(val value: Int) : SettingChange
    data class UiScale(val value: Int) : SettingChange
    data class SteamCpus(val mask: Long) : SettingChange
    data class GameCpus(val mask: Long) : SettingChange
    data class FrameRate(val value: FrameRateLimit) : SettingChange
    data class Backend(val value: MobileGLBackend) : SettingChange
    data class PreferMobileGL(val value: Boolean) : SettingChange
    data class DebugMode(val value: Boolean) : SettingChange
    data class Fullscreen(val value: Boolean) : SettingChange
    data class FpsVisible(val value: Boolean) : SettingChange
    data class TouchAdaptation(val value: Boolean) : SettingChange
}

@HiltViewModel
internal class SettingsViewModel @Inject constructor(private val repository: GameSettingsRepository) : ViewModel() {
    val state = repository.state
    fun applyChange(change: SettingChange) = when (change) {
        is SettingChange.Resolution -> setResolution(change.value)
        is SettingChange.UiScale -> repository.change { it.copy(uiScalePercent = GameUiScale.normalize(change.value)) }
        is SettingChange.SteamCpus -> repository.change { it.copy(steamCpus = change.mask) }
        is SettingChange.GameCpus -> repository.change { it.copy(gameCpus = change.mask) }
        is SettingChange.FrameRate -> setFrameRate(change.value)
        is SettingChange.Backend -> repository.change { it.copy(mobileGLBackend = change.value) }
        is SettingChange.PreferMobileGL -> repository.change { it.copy(preferMobileGL = change.value) }
        is SettingChange.DebugMode -> repository.change { it.copy(debugMode = change.value) }
        is SettingChange.Fullscreen -> setFullscreen(change.value)
        is SettingChange.FpsVisible -> setFpsVisible(change.value)
        is SettingChange.TouchAdaptation -> setTouchAdaptation(change.value)
    }

    fun setResolution(value: Int) = repository.change { it.copy(resolutionPercent = ResolutionScale.clamp(value)) }
    fun setFrameRate(value: FrameRateLimit) = repository.change { it.copy(frameRate = value) }
    fun setFullscreen(value: Boolean) = repository.change { it.copy(fullscreen = value) }
    fun setFpsVisible(value: Boolean) = repository.change { it.copy(showFps = value) }
    fun setTouchAdaptation(value: Boolean) = repository.change { it.copy(touchAdaptation = value) }
    fun toggleDragPan() = repository.change { it.copy(dragPan = !it.dragPan) }
    fun moveSettings(value: Offset) = repository.change { it.copy(settingsPosition = OverlayPosition(value.x, value.y)) }
    fun moveEditor(value: Offset) = repository.change { it.copy(editorPosition = OverlayPosition(value.x, value.y)) }
}
