package com.youfeng.pabox.steam

import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.data.settings.RenderQuality
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class SteamDesktopConfigTest {
    @Test fun setupLeavesVerticalRoomForSteamWithoutChangingGameResolution() {
        val dali = SteamDesktopConfig(1873, 865, "1.44", "1.802", Locale.CHINA)
        assertEquals("1.272", dali.installationScale())
        assertEquals("1.802", dali.steamUiScale)
        for (quality in RenderQuality.entries) {
            val config = SteamDesktopConfig.forViewport(2772, 1280, GameSettings(quality = quality), Locale.CHINA)
            val scale = config.installationScale().toFloatOrNull() ?: 1f
            assertTrue(config.screenHeight / scale >= 679)
            assertTrue(config.screenWidth / scale >= 719)
            assertTrue(scale <= (config.steamUiScale.toFloatOrNull() ?: 1f))
        }
    }

    @Test fun viewportFollowsSettingsSnapshotAndKeepsLocaleIndependentDecimals() {
        val settings = GameSettings(quality = RenderQuality.SMOOTH, uiScalePercent = 110)
        val smooth = SteamDesktopConfig.forViewport(1920, 1080, settings, Locale.GERMANY)
        assertEquals(800, smooth.screenWidth)
        assertEquals(450, smooth.screenHeight)
        assertEquals("0.825000", smooth.gameUiScale)
        assertEquals(Locale.GERMANY, smooth.locale)
        val sharp = SteamDesktopConfig.forViewport(1920, 1080, settings.copy(quality = RenderQuality.SHARP), Locale.GERMANY)
        assertEquals(1920, sharp.screenWidth)
        assertEquals(1080, sharp.screenHeight)
        assertEquals("1.980000", sharp.gameUiScale)
        assertTrue(sharp.steamUiScale.toFloat() > sharp.gameUiScale.toFloat())
    }
}
