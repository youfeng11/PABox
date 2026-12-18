package com.youfeng.pabox.steam

import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.GLES30.*
import android.util.Log
import android.view.Surface
import com.youfeng.pabox.steam.install.InstallFooter
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer

/** Owns only the container desktop texture. All EGL calls run on the capture thread. */
internal class X11GpuPresenter(private val width: Int, private val height: Int) : Closeable {
    class Target(val surface: Surface, val width: Int, val height: Int)

    private var display = EGL_NO_DISPLAY
    private var context = EGL_NO_CONTEXT
    private var window = EGL_NO_SURFACE
    private var current: Target? = null
    private var config: EGLConfig? = null
    private var texture = 0
    private var webTexture = 0
    private var webUniform = -1
    private var program = 0
    private var layers = emptyList<WebFrames.Layer>()
    private var layoutAt = 0L
    private var ids = IntArray(0)
    private var serial = 0
    private var footerPixels: ByteBuffer? = null
    private var releaseFooterAt = 0L

    fun pending(web: WebFrames) = serial != web.serial()
    private var first = true

    fun needsFrame(target: Target) = first || current !== target

    private fun requireEgl(ok: Boolean, step: String) {
        if (!ok) throw IOException("Steam desktop EGL $step failed (0x${eglGetError().toString(16)})")
    }

    private fun shader(type: Int, code: String): Int {
        val id = glCreateShader(type)
        glShaderSource(id, code)
        glCompileShader(id)
        val result = IntArray(1)
        glGetShaderiv(id, GL_COMPILE_STATUS, result, 0)
        if (result[0] == 0) throw IOException(glGetShaderInfoLog(id))
        return id
    }

    private fun connect(target: Target) {
        if (display == EGL_NO_DISPLAY) {
            display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
            requireEgl(eglInitialize(display, null, 0, null, 0), "initialize")
            val attrs = intArrayOf(
                EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RENDERABLE_TYPE, 0x40, // EGL_OPENGL_ES3_BIT
                EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            requireEgl(eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) && count[0] > 0, "config")
            config = configs[0]
            context = eglCreateContext(display, config, EGL_NO_CONTEXT, intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE), 0)
            requireEgl(context != EGL_NO_CONTEXT, "context")
        }
        if (current?.surface !== target.surface) {
            detach()
            window = eglCreateWindowSurface(display, config, target.surface, intArrayOf(EGL_NONE), 0)
            requireEgl(window != EGL_NO_SURFACE, "window")
            requireEgl(eglMakeCurrent(display, window, window, context), "make current")
        }
        if (program == 0) {
            val vertex = shader(GL_VERTEX_SHADER, VERTEX)
            val fragment = shader(GL_FRAGMENT_SHADER, FRAGMENT)
            program = glCreateProgram()
            glAttachShader(program, vertex)
            glAttachShader(program, fragment)
            glLinkProgram(program)
            glDeleteShader(vertex)
            glDeleteShader(fragment)
            val handle = IntArray(1)
            glGetProgramiv(program, GL_LINK_STATUS, handle, 0)
            if (handle[0] == 0) throw IOException(glGetProgramInfoLog(program))
            glUseProgram(program)
            glGenTextures(1, handle, 0)
            webTexture = handle[0]
            glBindTexture(GL_TEXTURE_2D, webTexture)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            webUniform = glGetUniformLocation(program, "web")
            glGenTextures(1, handle, 0)
            texture = handle[0]
            glBindTexture(GL_TEXTURE_2D, texture)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, width, height)
            glPixelStorei(GL_UNPACK_ROW_LENGTH, width)
            Log.i("PABox/X11", "Steam desktop GPU: ${glGetString(GL_RENDERER)}, ${width}x$height")
        }
        glViewport(0, 0, target.width, target.height)
        current = target
        first = true
    }

    fun present(
        target: Target, pixels: ByteBuffer?, damage: X11Damage?, web: WebFrames,
        layout: (IntArray, Target, WebFrames) -> List<WebFrames.Layer>,
        footer: InstallFooter? = null,
    ) {
        if (!target.surface.isValid) return
        try {
            if (current !== target) connect(target)
            if (pixels != null) {
                val region = damage?.takeUnless { first || it.empty }
                val x = region?.left ?: 0
                val y = region?.top ?: 0
                val w = region?.width ?: width
                val h = region?.height ?: height
                pixels.position((y * width + x) * 4)
                glTexSubImage2D(GL_TEXTURE_2D, 0, x, y, w, h, GL_RGBA, GL_UNSIGNED_BYTE, pixels)
            }
            serial = web.serial()
            val now = android.os.SystemClock.uptimeMillis()
            val windows = web.windows()
            if (first || !ids.contentEquals(windows) || now >= layoutAt || damage?.layoutChanged == true || pixels != null) {
                ids = windows
                layers = layout(ids, target, web)
                layoutAt = now + 250
            }
            glDrawArrays(GL_TRIANGLES, 0, 3)
            if (layers.isNotEmpty()) {
                glUniform1i(webUniform, 1)
                glBindTexture(GL_TEXTURE_2D, webTexture)
                for (layer in layers) web.draw(layer)
                glViewport(0, 0, target.width, target.height)
                glBindTexture(GL_TEXTURE_2D, texture)
                glUniform1i(webUniform, 0)
            }
            val error = glGetError()
            if (error != GL_NO_ERROR) throw IOException("Steam desktop GL error 0x${error.toString(16)}")
            // Only during install confirmation, after the WebHelper layers and before swap.
            if (footer != null) {
                releaseFooterAt = now + 4_000
                footer.sample(width, height, target.width, target.height) { x, y, w, h ->
                    val size = w * h * 4
                    val bytes = footerPixels?.takeIf { it.capacity() >= size }
                        ?: ByteBuffer.allocateDirect(size).also { footerPixels = it }
                    bytes.clear()
                    glReadPixels(x, y, w, h, GL_RGBA, GL_UNSIGNED_BYTE, bytes)
                    bytes.takeIf { glGetError() == GL_NO_ERROR }
                }
            } else if (footerPixels != null && now >= releaseFooterAt) {
                footerPixels = null
            }
            requireEgl(eglSwapBuffers(display, window), "swap")
            first = false
        } catch (failure: Exception) {
            close()
            if (target.surface.isValid) throw IOException("Could not present Steam desktop", failure)
        } finally {
            pixels?.position(0)
        }
    }

    private fun detach() {
        if (window != EGL_NO_SURFACE) {
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
            eglDestroySurface(display, window)
            window = EGL_NO_SURFACE
        }
        current = null
        first = true
    }

    override fun close() {
        footerPixels = null
        detach()
        if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context)
        if (display != EGL_NO_DISPLAY) eglTerminate(display)
        context = EGL_NO_CONTEXT
        display = EGL_NO_DISPLAY
        config = null
        program = 0
        texture = 0
    }

    private companion object {
        // X11 rows run from top to bottom. XRGB bytes in the mapped file are B, G, R, padding.
        const val VERTEX = """#version 300 es
out highp vec2 uv;
void main() {
    vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
    uv = vec2(p.x, 1.0 - p.y);
}
"""
        const val FRAGMENT = """#version 300 es
precision highp float;
uniform sampler2D desktop;
uniform bool web;
in highp vec2 uv;
out vec4 color;
void main() {
    vec4 sampleColor = texture(desktop, web ? vec2(uv.x, 1.0 - uv.y) : uv);
    color = vec4(web ? sampleColor.rgb : sampleColor.bgr, 1.0);
}
"""
    }
}
