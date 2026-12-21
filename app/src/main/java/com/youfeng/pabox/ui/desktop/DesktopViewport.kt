package com.youfeng.pabox.ui.desktop

import android.view.WindowInsets
import android.view.WindowMetrics
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.steam.SteamDesktopConfig

internal fun WindowMetrics.desktopConfig(settings: GameSettings): SteamDesktopConfig {
    // Match the desktop padding before projecting the launcher viewport into landscape.
    var width = bounds.width()
    var height = bounds.height()
    if (!settings.fullscreen) {
        val cutout = windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
        width = (width - cutout.left - cutout.right).coerceAtLeast(1)
        height = (height - cutout.top - cutout.bottom).coerceAtLeast(1)
    }
    return SteamDesktopConfig.forViewport(maxOf(width, height), minOf(width, height), settings)
}
