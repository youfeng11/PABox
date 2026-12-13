package com.youfeng.pabox.steam

import android.app.Application
import android.view.WindowMetrics
import com.youfeng.pabox.data.settings.InstanceSettings
import com.youfeng.pabox.steam.account.SteamAccountSession
import com.youfeng.pabox.steam.account.SteamAccountState
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import java.io.IOException
import kotlin.concurrent.withLock

/** Owns the client process, including handoff from prelaunch and serialized cleanup.
 * Native process and frame operations are blocking and run on the dedicated session thread.
 */
internal class SteamSessionRepository(
    private val app: Application,
    private val settings: InstanceSettings,
) {
    fun prelaunch(metrics: WindowMetrics) {
        if (SteamRuntimeProvisioner.hasClient(SteamRuntimeProvisioner.location(app))) {
            SteamPrelaunch.start(app, SteamDesktopConfig.forLauncher(metrics, settings))
        }
    }

    fun viewport(width: Int, height: Int) = SteamDesktopConfig.forViewport(width, height, settings)
    fun setStopped(owner: Any, stopped: Boolean) = SteamPrelaunch.setLauncherStopped(owner, stopped)
    fun closePrelaunch(owner: Any) = SteamPrelaunch.closeFromLauncher(owner)
    fun closeAll(owner: Any, done: () -> Unit) = SteamPrelaunch.closeAll(owner, done)
    fun graphics() = SteamDesktopSession.prepareDirectGraphics(app)

    fun runSession(
        mode: SteamDesktopSession.Mode,
        config: SteamDesktopConfig,
        initialAccount: SteamAccountState,
        cancelled: () -> Boolean,
        progress: (Int) -> Unit,
        staging: () -> Unit,
        starting: () -> Unit,
        attach: (SteamDesktopSession) -> String,
        connected: (SteamDesktopSession, Process) -> Unit,
    ) {
        SteamPrelaunch.containerLock.withLock {
            if (cancelled()) return
            val usesSteam = mode.selectClient(initialAccount, SteamAccountSession.state.value) {
                SteamRuntimeProvisioner.canPrelaunch(SteamRuntimeProvisioner.location(app))
            }
            val running = SteamPrelaunch.claim(config, usesSteam)
            var previous = -1
            val session = running?.session ?: SteamDesktopSession.prepare(app, mode, usesSteam, cancelled, { complete, total ->
                val percent = if (total > 0) minOf(100L, complete * 100 / total).toInt() else 0
                if (percent != previous) {
                    previous = percent
                    progress(percent)
                }
            }, staging)
            try {
                if (cancelled()) return
                if (running == null) session.configureDesktop()
                val worker = attach(session)
                if (cancelled()) return
                val process = running?.process ?: session.start(config, worker, starting)
                connected(session, process)
                if (!cancelled()) {
                    val code = process.waitFor()
                    if (code != 0 || session.phase() !in setOf("idle", "shutdown", "account", "workshop")) {
                        throw IOException("Steam runtime exited with status $code")
                    }
                }
            } finally {
                session.close()
                try {
                    session.awaitShutdown()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
    }
}
