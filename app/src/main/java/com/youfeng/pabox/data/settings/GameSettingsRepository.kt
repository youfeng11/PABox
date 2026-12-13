package com.youfeng.pabox.data.settings

import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class GameSettings(
    val quality: RenderQuality = RenderQuality.BALANCED,
    val frameRate: FrameRateLimit = FrameRateLimit.DEFAULT,
    val showFps: Boolean = false,
    val touchAdaptation: Boolean = true,
    val fullscreen: Boolean = true,
    val dragPan: Boolean = false,
    val settingsPosition: Offset = Offset(1f, 1f),
    val fpsPosition: Offset? = null,
    val editorPosition: Offset? = null,
    val editorScale: Float = 1f,
)

/** Shared by the launcher and the in-game menu. Only changed preferences are written. */
internal class GameSettingsRepository(
    initial: GameSettings,
    private val persist: (GameSettings, GameSettings) -> Unit,
) {
    private val current = MutableStateFlow(initial)
    val state = current.asStateFlow()

    @Synchronized
    fun change(transform: (GameSettings) -> GameSettings) {
        val previous = current.value
        val next = transform(previous)
        if (previous == next) return
        persist(previous, next)
        current.value = next
    }

    companion object {
        fun from(store: InstanceSettings) = GameSettingsRepository(
            GameSettings(
                quality = RenderQuality.from(store),
                frameRate = store.getFrameRateLimit(),
                showFps = store.isFpsVisible(),
                touchAdaptation = store.usesTouchAdaptation(),
                fullscreen = store.isFullscreen(),
                dragPan = store.isDragPan(),
                settingsPosition = store.getSettingsButtonPosition(),
                fpsPosition = store.getFpsPosition(),
                editorPosition = store.getEditorMenuPosition(),
                editorScale = store.getEffectiveRenderScale(),
            )
        ) { old, new ->
            if (old.quality != new.quality) store.setRenderScalePercent(new.quality.preferenceValue)
            if (old.frameRate != new.frameRate) store.setFrameRateLimit(new.frameRate)
            if (old.showFps != new.showFps) store.setFpsVisible(new.showFps)
            if (old.fullscreen != new.fullscreen) store.setFullscreen(new.fullscreen)
            if (old.touchAdaptation != new.touchAdaptation) store.setTouchAdaptation(new.touchAdaptation)
            if (old.dragPan != new.dragPan) store.setDragPan(new.dragPan)
            if (old.settingsPosition != new.settingsPosition) store.setSettingsButtonPosition(new.settingsPosition)
            if (old.fpsPosition != new.fpsPosition) new.fpsPosition?.let(store::setFpsPosition)
            if (old.editorPosition != new.editorPosition) new.editorPosition?.let(store::setEditorMenuPosition)
        }
    }
}
