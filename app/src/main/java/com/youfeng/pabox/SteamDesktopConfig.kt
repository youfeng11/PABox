package com.youfeng.pabox

import android.content.res.Resources
import android.view.WindowMetrics
import java.util.Locale
import kotlin.math.roundToInt

internal enum class RenderQuality(val preferenceValue: Int, val label: Int) {
    SMOOTH(75, R.string.steam_render_smooth),
    BALANCED(85, R.string.steam_render_balanced),
    SHARP(100, R.string.steam_render_sharp);

    companion object {
        fun from(settings: InstanceSettings): RenderQuality {
            val saved = settings.getRenderScalePercent(BALANCED.preferenceValue)
            return entries.firstOrNull { it.preferenceValue == saved } ?: BALANCED
        }
    }
}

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
            // A portrait launcher's cutout insets are not the landscape container's viewport.
            // The desktop applies its own landscape insets; do not subtract portrait insets here.
            return forViewport(maxOf(bounds.width(), bounds.height()), minOf(bounds.width(), bounds.height()), settings)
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
