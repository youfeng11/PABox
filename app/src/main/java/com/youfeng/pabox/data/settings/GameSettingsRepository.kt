package com.youfeng.pabox.data.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class MobileGLBackend(val value: String) {
    GLES("DirectGLES"), VULKAN("DirectVulkan");

    companion object {
        fun from(value: String?) = entries.firstOrNull { it.value == value } ?: GLES
    }
}

/** A fraction of the available drag range, independent of pixels, density or rotation. */
internal data class OverlayPosition(val x: Float, val y: Float)

internal data class GameSettings(
    val resolutionPercent: Int = ResolutionScale.DEFAULT,
    val frameRate: FrameRateLimit = FrameRateLimit.DEFAULT,
    val showFps: Boolean = false,
    val touchAdaptation: Boolean = true,
    val debugMode: Boolean = false,
    val fullscreen: Boolean = true,
    val dragPan: Boolean = false,
    val settingsPosition: OverlayPosition = OverlayPosition(1f, 1f),
    val editorPosition: OverlayPosition? = null,
    val preferMobileGL: Boolean = false,
    val mobileGLBackend: MobileGLBackend = MobileGLBackend.GLES,
    val steamCpus: Long = 0L,
    val gameCpus: Long = 0L,
    val uiScalePercent: Int = GameUiScale.DEFAULT,
) {
    val editorScale: Float get() = resolutionPercent / 100f
}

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
                steamCpus = store.steamCpus(),
                gameCpus = store.gameCpus(),
                resolutionPercent = store.getRenderScalePercent(),
                uiScalePercent = store.getUiScalePercent(),
                frameRate = store.getFrameRateLimit(),
                showFps = store.isFpsVisible(),
                touchAdaptation = store.usesTouchAdaptation(),
                debugMode = store.isDebugMode(),
                fullscreen = store.isFullscreen(),
                preferMobileGL = store.prefersMobileGL(),
                mobileGLBackend = store.mobileGLBackend(),
                dragPan = store.isDragPan(),
                settingsPosition = store.getSettingsButtonPosition(),
                editorPosition = store.getEditorMenuPosition(),
            )
        ) { old, new ->
            if (old.steamCpus != new.steamCpus) store.setSteamCpus(new.steamCpus)
            if (old.gameCpus != new.gameCpus) store.setGameCpus(new.gameCpus)
            if (old.resolutionPercent != new.resolutionPercent) store.setRenderScalePercent(new.resolutionPercent)
            if (old.uiScalePercent != new.uiScalePercent) store.setUiScalePercent(new.uiScalePercent)
            if (old.frameRate != new.frameRate) store.setFrameRateLimit(new.frameRate)
            if (old.showFps != new.showFps) store.setFpsVisible(new.showFps)
            if (old.mobileGLBackend != new.mobileGLBackend) store.setMobileGLBackend(new.mobileGLBackend)
            if (old.preferMobileGL != new.preferMobileGL) store.setPreferMobileGL(new.preferMobileGL)
            if (old.debugMode != new.debugMode) store.setDebugMode(new.debugMode)
            if (old.fullscreen != new.fullscreen) store.setFullscreen(new.fullscreen)
            if (old.touchAdaptation != new.touchAdaptation) store.setTouchAdaptation(new.touchAdaptation)
            if (old.dragPan != new.dragPan) store.setDragPan(new.dragPan)
            if (old.settingsPosition != new.settingsPosition) store.setSettingsButtonPosition(new.settingsPosition)
            if (old.editorPosition != new.editorPosition) new.editorPosition?.let(store::setEditorMenuPosition)
        }
    }
}
