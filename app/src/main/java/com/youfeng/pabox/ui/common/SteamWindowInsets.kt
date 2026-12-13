package com.youfeng.pabox.ui.common

import android.content.res.Configuration
import android.view.Window
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

object SteamWindowInsets {
    fun update(window: Window, desktop: Boolean, fullscreen: Boolean) {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            val bars = WindowInsetsCompat.Type.systemBars()
            // The desktop background stays dark even when the launcher uses the light theme.
            val night = window.context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val lightBars = !desktop && night != Configuration.UI_MODE_NIGHT_YES
            isAppearanceLightStatusBars = lightBars
            isAppearanceLightNavigationBars = lightBars
            if (desktop && fullscreen) {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(bars)
            } else {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                show(bars)
            }
        }
    }
}
