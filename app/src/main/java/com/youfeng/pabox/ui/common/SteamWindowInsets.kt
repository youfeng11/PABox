package com.youfeng.pabox.ui.common

import android.view.Window
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

object SteamWindowInsets {
    fun setImmersive(window: Window, immersive: Boolean) {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            val bars = WindowInsetsCompat.Type.systemBars()
            if (immersive) {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(bars)
            } else {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
                show(bars)
            }
        }
    }
}
