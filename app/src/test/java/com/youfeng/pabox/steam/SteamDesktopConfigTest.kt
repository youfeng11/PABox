package com.youfeng.pabox.steam

import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.data.settings.RenderQuality
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class SteamDesktopConfigTest {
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
