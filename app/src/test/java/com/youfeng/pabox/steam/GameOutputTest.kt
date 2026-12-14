package com.youfeng.pabox.steam

import com.youfeng.pabox.data.settings.MobileGLBackend
import org.junit.Assert.*
import org.junit.Test

class GameOutputTest {
    @Test fun requiresBothWindowAndGpuFrame() {
        assertFalse(GameOutput.ready(false, false))
        assertFalse(GameOutput.ready(false, true))
        assertFalse(GameOutput.ready(true, false))
        assertTrue(GameOutput.ready(true, true))
    }

    @Test fun eachRequestUsesOneExplicitEngine() {
        assertEquals("mobileglues", GameOutput.engine(false, MobileGLBackend.GLES))
        assertEquals("mobileglues", GameOutput.engine(false, MobileGLBackend.VULKAN))
        assertEquals("mobilegl", GameOutput.engine(true, MobileGLBackend.GLES))
        assertEquals("mobilegl-vulkan", GameOutput.engine(true, MobileGLBackend.VULKAN))
    }
}
