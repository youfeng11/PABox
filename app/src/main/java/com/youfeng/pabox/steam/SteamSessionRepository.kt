package com.youfeng.pabox.steam

import android.app.Application
import android.view.WindowMetrics
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.di.ApplicationScope
import com.youfeng.pabox.steam.account.SteamAccountSession
import com.youfeng.pabox.steam.account.SteamAccountState
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Owns the client process, including handoff from prelaunch and serialized cleanup.
 * Native process and frame operations are blocking and run on the dedicated session thread.
 */
@Singleton
internal class SteamSessionRepository @Inject constructor(
    private val app: Application,
    private val settings: GameSettingsRepository,
    private val accounts: SteamAccountSession,
    private val prelauncher: SteamPrelaunch,
    private val factory: SteamDesktopSession.Factory,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    fun prelaunch(metrics: WindowMetrics) {
        prelauncher.start(app, SteamDesktopConfig.forLauncher(metrics, settings.state.value))
    }

    // Closing pipes, proxies and the native process must not block Activity teardown.
    fun shutdown(session: SteamDesktopSession) {
        scope.launch { session.close() }
    }

    fun viewport(width: Int, height: Int) = SteamDesktopConfig.forViewport(width, height, settings.state.value)
    fun setStopped(owner: Any, stopped: Boolean) = prelauncher.setLauncherStopped(owner, stopped)
    fun closePrelaunch(owner: Any) = prelauncher.closeFromLauncher(owner)
    suspend fun closeAll(owner: Any) = prelauncher.closeAll(owner)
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
        prelauncher.containerLock.withDesktopSession(cancelled) {
            val usesSteam = mode.selectClient(initialAccount, accounts.state.value) {
                SteamRuntimeProvisioner.canPrelaunch(SteamRuntimeProvisioner.location(app))
            }
            val running = prelauncher.claim(config, usesSteam)
            var previous = -1
            val session = running?.session ?: factory.prepare(mode, usesSteam, cancelled, { complete, total ->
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

// The preceding Steam session can spend up to 45 seconds flushing cloud saves.
// A second launcher must never wait forever or take ownership of a live session.
internal inline fun ReentrantLock.withDesktopSession(
    cancelled: () -> Boolean,
    timeoutMillis: Long = 65_000,
    block: () -> Unit,
) {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
    while (!tryLock()) {
        if (cancelled()) return
        val remaining = deadline - System.nanoTime()
        if (remaining <= 0) throw IOException("Timed out waiting for desktop session")
        if (tryLock(minOf(remaining, TimeUnit.MILLISECONDS.toNanos(250)), TimeUnit.NANOSECONDS)) break
    }
    try {
        if (!cancelled()) block()
    } finally {
        unlock()
    }
}
