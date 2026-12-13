package com.youfeng.pabox.diagnostics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuInfoTest {

    @Test
    fun detectsPowerVrFromRenderer() {
        val gpu = GpuInfo("PowerVR B-Series BXM-8-256", "Imagination Technologies", 0, 0)
        assertTrue(gpu.isPowerVr())
    }

    @Test
    fun detectsImgRendererFromVendor() {
        val gpu = GpuInfo("IMG BXM-8-256", "Imagination Technologies", 0, 0)
        assertTrue(gpu.isPowerVr())
    }

    @Test
    fun doesNotClassifyAdrenoOrMaliAsPowerVr() {
        assertFalse(GpuInfo("Adreno (TM) 750", "Qualcomm", 7, 750).isPowerVr())
        assertFalse(GpuInfo("Mali-G57 MC2", "ARM", 0, 0).isPowerVr())
    }
}
