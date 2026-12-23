package com.youfeng.pabox.steam

import android.os.SystemClock
import android.util.Log
import com.youfeng.pabox.data.settings.FrameRateLimit
import com.youfeng.pabox.steam.install.InstallFooter
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path

/** X11 sockets, mapped pixels and EGL resources are confined to one blocking worker.
 * The game uses X11 for input only. Its frames never enter the desktop texture.
 */
internal class DesktopFrames private constructor(
    val display: SteamX11Display,
    val controls: SteamX11Display,
    private val frames: X11FrameCapture,
    private val renderer: X11GpuPresenter,
    private val web: WebFrames,
    private val target: () -> X11GpuPresenter.Target?,
) {
    private val layout = display::webLayers
    private var lastCapture = 0L
    private var refresh = true

    fun invalidate() { refresh = true }

    fun render(visible: Boolean, deadline: Long, footer: InstallFooter? = null): Boolean {
        val surface = if (visible) target() else null
        if (surface == null || !surface.surface.isValid) {
            frames.pause()
            renderer.close()
            lastCapture = 0L
            val wait = (deadline - SystemClock.uptimeMillis()).coerceAtLeast(0L)
            Thread.sleep(if (visible) minOf(wait, 16L) else wait)
            return false
        }
        val mapped = frames.acquire()
        val force = refresh || renderer.needsFrame(surface) || (mapped == null && footer != null)
        val timeout = if (footer != null || force || renderer.pending(web)) 0
            else (deadline - SystemClock.uptimeMillis()).coerceAtLeast(0L).toInt()
        val dirty = mapped == null || frames.awaitDamage(timeout) || force
        if (footer == null && !dirty && !renderer.pending(web) && frames.damage?.layoutChanged != true) return false
        lastCapture = FrameRateLimit.FPS_120.awaitNextFrame(lastCapture)
        if (target() !== surface) return false
        val pixels = if (!dirty) null else mapped ?: display.captureFrame(force || renderer.pending(web))
            ?.let { ByteBuffer.wrap(it) } ?: return false
        renderer.present(surface, pixels, if (force) null else frames.damage, web, layout, footer)
        frames.damage?.clear()
        refresh = false
        return true
    }

    companion object {
        internal fun displaySocket(directory: Path): Path {
            val number = Files.newBufferedReader(directory.resolve("x-display")).use { it.readLine() }
            if (number.isNullOrEmpty() || number.any { it !in '0'..'9' }) {
                throw IOException("Invalid Xvfb display number")
            }
            return directory.resolve(".X11-unix/X$number")
        }

        fun run(
            session: SteamDesktopSession,
            active: () -> Boolean,
            target: () -> X11GpuPresenter.Target?,
            connected: (DesktopFrames) -> Unit,
        ) {
            val ready = session.directory.resolve("x-display")
            while (active() && !Files.exists(ready)) Thread.sleep(100)
            if (!active()) return
            val path = displaySocket(session.directory).toString()
            SteamX11Display(path).use { display ->
                SteamX11Display(path).use { controls ->
                    controls.enableInput()
                    if (session.usesSteam) {
                        val mode = if (controls.enableTouchpad(session.activeSteamScale)) "xi2" else "wheel"
                        session.recordStartup("stage=steam-scroll mode=$mode")
                    }
                    X11FrameCapture(
                        map = { display.mapFramebuffer(session.directory.resolve("framebuffer/Xvfb_screen0")) },
                        watch = { SteamX11Display.watchFrames(path, session.webFrames) },
                        onFailure = { Log.w("SteamDesktop", "X11 capture optimization unavailable", it) },
                    ).use { frames ->
                        X11GpuPresenter(display.width, display.height).use { renderer ->
                            connected(DesktopFrames(display, controls, frames, renderer, session.webFrames, target))
                        }
                    }
                }
            }
        }
    }
}
