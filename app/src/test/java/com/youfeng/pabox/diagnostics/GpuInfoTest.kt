package com.youfeng.pabox.diagnostics

import org.junit.Assert.*
import org.junit.Test

class GpuInfoTest {
    @Test fun unavailableRendererIsNotCachedAsADevice() {
        for (renderer in listOf(null, "", "   ")) {
            val gpu = GpuInfo(renderer, null)
            assertFalse(gpu.isKnownGpu())
            assertEquals("unknown GPU", gpu.displayName())
        }
    }

    @Test fun preservesTheDriverRendererName() {
        val gpu = GpuInfo("Mali-G610 MC6", "ARM")
        assertTrue(gpu.isKnownGpu())
        assertEquals("Mali-G610 MC6", gpu.displayName())
    }
}
