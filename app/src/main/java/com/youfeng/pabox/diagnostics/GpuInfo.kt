package com.youfeng.pabox.diagnostics

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import java.util.Locale

/** Detects the GPU by reading the renderer and vendor strings from the system GLES driver. */
class GpuInfo(
    @JvmField val renderer: String?,
    @JvmField val vendor: String?,
    @JvmField val adrenoSeries: Int,
    @JvmField val adrenoModel: Int
) {
    fun isAdreno(): Boolean = adrenoModel > 0

    fun isPowerVr(): Boolean {
        val rendererName = renderer.orEmpty().lowercase(Locale.ROOT)
        val vendorName = vendor.orEmpty().lowercase(Locale.ROOT)
        return "powervr" in rendererName || "imagination" in rendererName ||
            "powervr" in vendorName || "imagination" in vendorName
    }

    fun isKnownGpu(): Boolean = renderer != null && renderer.trim { it <= ' ' }.isNotEmpty()

    fun displayName(): String = renderer ?: "unknown GPU"

    companion object {
        private val ADRENO_MODEL = Regex("""(?i)\badreno(?:\s*\(tm\))?[^0-9]{0,24}(\d{3,4})\b""")
        @Volatile private var cached: GpuInfo? = null

        /** Probe with a 1×1 offscreen buffer. Retry on a later call if EGL fails. */
        @JvmStatic
        fun query(): GpuInfo {
            cached?.let { return it }
            return synchronized(GpuInfo::class.java) {
                cached ?: queryUncached().also { if (it.isKnownGpu()) cached = it }
            }
        }

        private fun queryUncached(): GpuInfo {
            var renderer: String? = null
            var vendor: String? = null
            var display = EGL14.EGL_NO_DISPLAY
            var context = EGL14.EGL_NO_CONTEXT
            var surface = EGL14.EGL_NO_SURFACE
            try {
                display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                val version = IntArray(2)
                if (EGL14.eglInitialize(display, version, 0, version, 1)) {
                    val configAttributes = intArrayOf(
                        EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                        EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT, EGL14.EGL_NONE
                    )
                    val configs = arrayOfNulls<EGLConfig>(1)
                    val count = IntArray(1)
                    if (EGL14.eglChooseConfig(display, configAttributes, 0, configs, 0, 1, count, 0) &&
                        count[0] > 0
                    ) {
                        val contextAttributes = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
                        context = EGL14.eglCreateContext(
                            display, configs[0], EGL14.EGL_NO_CONTEXT, contextAttributes, 0
                        )
                        val surfaceAttributes = intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE)
                        surface = EGL14.eglCreatePbufferSurface(display, configs[0], surfaceAttributes, 0)
                        if (context !== EGL14.EGL_NO_CONTEXT && surface !== EGL14.EGL_NO_SURFACE &&
                            EGL14.eglMakeCurrent(display, surface, surface, context)
                        ) {
                            renderer = GLES20.glGetString(GLES20.GL_RENDERER)
                            vendor = GLES20.glGetString(GLES20.GL_VENDOR)
                        }
                    }
                }
            } catch (_: Throwable) {
                // The system driver remains the fallback after an EGL probe failure.
            } finally {
                runCatching {
                    if (display !== EGL14.EGL_NO_DISPLAY) {
                        EGL14.eglMakeCurrent(
                            display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
                        )
                        if (surface !== EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                        if (context !== EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                        EGL14.eglTerminate(display)
                    }
                }
            }
            val model = parseAdrenoModel(renderer)
            val series = if (model >= 1000) model / 1000 else model / 100
            return GpuInfo(renderer, vendor, series, model)
        }

        @JvmStatic
        fun parseAdrenoModel(renderer: String?): Int =
            renderer?.let { ADRENO_MODEL.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0
    }
}
