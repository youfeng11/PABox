package com.youfeng.pabox.steam

import android.content.res.Resources
import android.view.WindowInsets
import android.view.WindowMetrics
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.data.settings.RenderQuality
import java.util.Locale
import kotlin.math.roundToInt

internal data class SteamDesktopConfig(
    val screenWidth: Int,
    val screenHeight: Int,
    val gameUiScale: String,
    val steamUiScale: String,
    val locale: Locale,
) {
    // The desktop and WebHelper read the scale once, before the first installation dialog opens.
    // Keep room for the title, language selector, agreement text and both footer buttons.
    fun installationScale(): String {
        val requested = steamUiScale.toFloatOrNull() ?: 1f
        val fit = minOf(requested, screenHeight / 680f, screenWidth / 720f).coerceAtLeast(0.6f)
        return if (fit == requested) steamUiScale else String.format(Locale.ROOT, "%.3f", fit)
    }

    companion object {
        fun forLauncher(metrics: WindowMetrics, settings: GameSettings): SteamDesktopConfig {
            val bounds = metrics.bounds
            // Match the desktop padding before projecting the launcher viewport into landscape.
            var width = bounds.width()
            var height = bounds.height()
            if (!settings.fullscreen) {
                val cutout = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
                width = (width - cutout.left - cutout.right).coerceAtLeast(1)
                height = (height - cutout.top - cutout.bottom).coerceAtLeast(1)
            }
            return forViewport(maxOf(width, height), minOf(width, height), settings)
        }

        fun forViewport(
            width: Int, height: Int, settings: GameSettings,
            locale: Locale = Resources.getSystem().configuration.locales[0],
        ): SteamDesktopConfig {
            val baseScale = minOf(1f, 1920f / width, 600f / height)
            val smoothScale = baseScale * 0.75f
            val sharpScale = minOf(1f, SteamX11Display.MAX_FRAME_WIDTH.toFloat() / width,
                SteamX11Display.MAX_FRAME_HEIGHT.toFloat() / height)
            val scale = when (settings.quality) {
                RenderQuality.SMOOTH -> smoothScale
                RenderQuality.BALANCED -> (smoothScale + sharpScale) / 2f
                RenderQuality.SHARP -> sharpScale
            }
            val interfaceScale = scale / baseScale
            // Steam's menus and web pages need larger touch targets than the game UI.
            val steamInterfaceScale = interfaceScale * 1.25f
            return SteamDesktopConfig(
                screenWidth = maxOf(1, (width * scale).roundToInt()),
                screenHeight = maxOf(1, (height * scale).roundToInt()),
                gameUiScale = String.format(Locale.ROOT, "%.6f", settings.uiScalePercent / 100f * interfaceScale),
                steamUiScale = if (steamInterfaceScale > 1f) {
                    String.format(Locale.ROOT, "%.3f", steamInterfaceScale)
                } else "",
                locale = locale,
            )
        }
    }
}
