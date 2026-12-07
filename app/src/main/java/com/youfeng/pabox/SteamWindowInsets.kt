package com.youfeng.pabox

import android.graphics.Insets
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

object SteamWindowInsets {
    @JvmStatic
    fun prepareFullscreen(window: Window, content: View) {
        window.setBackgroundDrawableResource(R.color.pabox_desktop_background)
        window.setDecorFitsSystemWindows(false)
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        content.setOnApplyWindowInsetsListener { view, insets ->
            val padding = Insets.max(displaySafeInsets(insets), insets.getInsets(WindowInsets.Type.ime()))
            view.setPadding(padding.left, padding.top, padding.right, padding.bottom)
            insets
        }
        hideSystemBars(window)
    }

    internal fun displaySafeInsets(insets: WindowInsets): Insets {
        val cutout = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout())
        return insets.displayCutout?.let { Insets.max(cutout, it.waterfallInsets) } ?: cutout
    }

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
