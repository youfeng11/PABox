package com.youfeng.pabox.steam

import com.youfeng.pabox.data.settings.GameSettings
import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

class SteamDesktopConfigTest {
    @Test fun resolutionDefaultsToFullSizeAndClampsToSupportedRange() {
        assertEquals(100, GameSettings().resolutionPercent)
        for ((percent, width, height) in listOf(
            Triple(0, 480, 270), Triple(25, 480, 270), Triple(50, 960, 540),
            Triple(75, 1440, 810), Triple(100, 1920, 1080), Triple(150, 1920, 1080),
        )) {
            val config = SteamDesktopConfig.forViewport(1920, 1080,
                GameSettings(resolutionPercent = percent), Locale.CHINA)
            assertEquals(width, config.screenWidth)
            assertEquals(height, config.screenHeight)
        }
    }

    @Test fun setupLeavesVerticalRoomForSteamWithoutChangingGameResolution() {
        val dali = SteamDesktopConfig(1873, 865, "1.44", "1.802", Locale.CHINA)
        assertEquals("1.272", dali.installationScale())
        assertEquals("1.802", dali.steamUiScale)
        for (percent in listOf(75, 85, 100)) {
            val config = SteamDesktopConfig.forViewport(2772, 1280, GameSettings(resolutionPercent = percent), Locale.CHINA)
            val scale = config.installationScale().toFloatOrNull() ?: 1f
            assertTrue(config.screenHeight / scale >= 679)
            assertTrue(config.screenWidth / scale >= 719)
            assertTrue(scale <= (config.steamUiScale.toFloatOrNull() ?: 1f))
        }
    }

    @Test fun idleSessionMustRestartAfterResolutionOrUiScaleChanges() {
        val settings = GameSettings(resolutionPercent = 75)
        val initial = SteamDesktopConfig.forViewport(2460, 1080, settings, Locale.CHINA)
        for (percent in listOf(25, 100)) {
            val updated = SteamDesktopConfig.forViewport(2460, 1080, settings.copy(resolutionPercent = percent), Locale.CHINA)
            assertFalse(initial.canReuse(updated, gameRunning = false))
            assertTrue(initial.canReuse(updated, gameRunning = true))
            assertTrue(updated.canReuse(updated, gameRunning = false))
            assertFalse(updated.canReuse(initial, gameRunning = false))
        }
        val scaled = initial.copy(gameUiScale = "2.000000")
        assertFalse(initial.canReuse(scaled, gameRunning = false))
        assertTrue(initial.canReuse(scaled, gameRunning = true))
        assertTrue(initial.canReuse(initial, gameRunning = false))
    }

    @Test fun uiScaleOnlyChangesTheGameInterface() {
        val settings = GameSettings(resolutionPercent = 75)
        val base = SteamDesktopConfig.forViewport(1920, 1080, settings, Locale.CHINA)
        val larger = SteamDesktopConfig.forViewport(1920, 1080, settings.copy(uiScalePercent = 125), Locale.CHINA)
        assertEquals(base.copy(gameUiScale = "1.687500"), larger)
        assertFalse(base.canReuse(larger, gameRunning = false))
        assertTrue(base.canReuse(larger, gameRunning = true))
    }

    @Test fun viewportFollowsSettingsSnapshotAndKeepsLocaleIndependentDecimals() {
        val settings = GameSettings(resolutionPercent = 25, uiScalePercent = 110)
        val smooth = SteamDesktopConfig.forViewport(1920, 1080, settings, Locale.GERMANY)
        assertEquals(480, smooth.screenWidth)
        assertEquals(270, smooth.screenHeight)
        assertEquals("0.495000", smooth.gameUiScale)
        assertEquals(Locale.GERMANY, smooth.locale)
        val sharp = SteamDesktopConfig.forViewport(1920, 1080, settings.copy(resolutionPercent = 100), Locale.GERMANY)
        assertEquals(1920, sharp.screenWidth)
        assertEquals(1080, sharp.screenHeight)
        assertEquals("1.980000", sharp.gameUiScale)
        assertTrue(sharp.steamUiScale.toFloat() > sharp.gameUiScale.toFloat())
    }
}
