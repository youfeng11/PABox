package com.youfeng.pabox.steam

import android.content.res.Resources
import android.graphics.Insets
import android.view.WindowInsets
import android.view.WindowMetrics
import com.youfeng.pabox.data.settings.InstanceSettings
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
    companion object {
        fun forLauncher(metrics: WindowMetrics, settings: InstanceSettings): SteamDesktopConfig {
            val bounds = metrics.bounds
            val window = metrics.windowInsets
            val cutout = window.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
            // Project the cutout into landscape. System bars stay on their screen edges.
            val landscape = bounds.width() >= bounds.height()
            val edges = if (landscape) cutout else Insets.of(cutout.top, cutout.right, cutout.bottom, cutout.left)
            val insets = if (settings.isFullscreen()) edges else {
                Insets.max(edges, window.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars()))
            }
            val width = maxOf(bounds.width(), bounds.height()) - insets.left - insets.right
            val height = minOf(bounds.width(), bounds.height()) - insets.top - insets.bottom
            return forViewport(width.coerceAtLeast(1), height.coerceAtLeast(1), settings)
        }

        fun forViewport(width: Int, height: Int, settings: InstanceSettings): SteamDesktopConfig {
            val baseScale = minOf(1f, 1920f / width, 600f / height)
            val smoothScale = baseScale * 0.75f
            val sharpScale = minOf(1f, SteamX11Display.MAX_FRAME_WIDTH.toFloat() / width,
                SteamX11Display.MAX_FRAME_HEIGHT.toFloat() / height)
            val scale = when (RenderQuality.from(settings)) {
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
                gameUiScale = String.format(Locale.ROOT, "%.6f", settings.getUiScalePercent() / 100f * interfaceScale),
                steamUiScale = if (steamInterfaceScale > 1f) {
                    String.format(Locale.ROOT, "%.3f", steamInterfaceScale)
                } else "",
                locale = Resources.getSystem().configuration.locales[0],
            )
        }
    }
}
