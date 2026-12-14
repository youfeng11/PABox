package com.youfeng.pabox.steam

import com.youfeng.pabox.data.settings.MobileGLBackend

/** X11 handles game input. Only a matching GPU frame can make the game visible. */
internal object GameOutput {
    fun ready(windowVisible: Boolean, gpuReady: Boolean) = windowVisible && gpuReady

    fun engine(useMobileGL: Boolean, backend: MobileGLBackend): String = when {
        !useMobileGL -> "mobileglues"
        backend == MobileGLBackend.VULKAN -> "mobilegl-vulkan"
        else -> "mobilegl"
    }
}
