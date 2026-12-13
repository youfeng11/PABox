package com.youfeng.pabox.ui.common

import android.view.Window
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

object SteamWindowInsets {
    @JvmStatic
    fun hideStatusBar(window: Window) = hide(window, WindowInsetsCompat.Type.statusBars())

    @JvmStatic
    fun hideSystemBars(window: Window) = hide(window, WindowInsetsCompat.Type.systemBars())

    private fun hide(window: Window, types: Int) {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(types)
        }
    }
}
