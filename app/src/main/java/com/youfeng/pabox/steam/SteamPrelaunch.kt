package com.youfeng.pabox.steam

import android.content.Context
import android.util.Log
import com.youfeng.pabox.di.ApplicationScope
import com.youfeng.pabox.diagnostics.DiagnosticAlerts
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import java.io.IOException
import java.util.concurrent.locks.ReentrantLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** Starts the shared Steam client without an Activity and hands it to the desktop on request. */
@Singleton
internal class SteamPrelaunch @Inject constructor(
    @param:ApplicationScope private val scope: CoroutineScope,
    private val factory: SteamDesktopSession.Factory,
    private val alerts: DiagnosticAlerts,
) {
    val containerLock = ReentrantLock()

    class Running(val session: SteamDesktopSession, val process: Process)

    private class Attempt(val config: SteamDesktopConfig) {
        @Volatile var cancelled = false
        @Volatile var session: SteamDesktopSession? = null
        var process: Process? = null // Guarded by containerLock.

        fun cancel() {
            cancelled = true
            session?.close()
        }
    }

    @Volatile private var pending: Attempt? = null
    @Volatile private var launcherStopped = false
    // Activity destruction may run *after* the replacement launcher has resumed.
    // Store only an opaque token, never the Activity or its window.
    private var owner: Any? = null

    @Synchronized
    fun start(context: Context, config: SteamDesktopConfig) {
        if (pending != null || containerLock.isLocked) return
        val attempt = Attempt(config)
        pending = attempt
        val app = context.applicationContext
        scope.launch {
            containerLock.withLock {
                if (attempt.cancelled) return@withLock
                if (!SteamRuntimeProvisioner.canPrelaunch(SteamRuntimeProvisioner.location(app))) {
                    synchronized(this@SteamPrelaunch) { if (pending === attempt) pending = null }
                    return@withLock
                }
                try {
                    val session = factory.prepare(
                        DesktopMode.IDLE, true, { attempt.cancelled }, { _, _ -> }, {},
                    )
                    attempt.session = session
                    session.configureDesktop()
                    val worker = SteamDesktopSession.prepareDirectGraphics(app)
                    attempt.process = session.start(config, worker, Runnable {}) { onUnexpectedExit(session) }
                    if (launcherStopped && !attempt.cancelled) session.prepareForShutdown()
                    Log.i(TAG, "Steam prelaunch started at ${config.screenWidth}x${config.screenHeight}")
                } catch (failure: IOException) {
                    if (!attempt.cancelled) {
                        Log.w(TAG, "Steam prelaunch failed", failure)
                        if (failure !is SteamRuntimeProvisioner.ClientDownloadFailure &&
                            DiagnosticAlerts.seriousFailure(failure)) {
                            alerts.show(DiagnosticAlerts.Reason.RUNTIME)
                        }
                    }
                    attempt.cancel()
                    drainCancelled()
                } catch (_: InterruptedException) {
                    attempt.cancel()
                    Thread.currentThread().interrupt()
                }
            }
        }
    }

    // After handoff the desktop host handles the failure instead.
    @Synchronized
    private fun onUnexpectedExit(session: SteamDesktopSession) {
        val attempt = pending ?: return
        if (!attempt.cancelled && attempt.session === session) {
            alerts.show(DiagnosticAlerts.Reason.RUNTIME)
        }
    }

    @Synchronized
    fun setLauncherStopped(launcher: Any, stopped: Boolean) {
        if (stopped && owner !== launcher) return
        if (!stopped) owner = launcher
        launcherStopped = stopped
        val session = pending?.session ?: return
        if (stopped) session.prepareForShutdown() else session.releasePreparedShutdown()
    }

    /** Call with containerLock held so no replacement can start until an unused client has exited. */
    fun claim(config: SteamDesktopConfig, usesSteam: Boolean): Running? {
        val attempt = takePending() ?: return null
        val session = attempt.session
        val process = attempt.process
        if (usesSteam && !attempt.cancelled && session != null && process?.isAlive == true && attempt.config == config) {
            session.releasePreparedShutdown()
            Log.i(TAG, "Joined prelaunched Steam")
            return Running(session, process)
        }
        if (process?.isAlive == true && attempt.config != config) {
            Log.d(TAG, "Steam prelaunch viewport changed from ${attempt.config.screenWidth}x${attempt.config.screenHeight}" +
                " to ${config.screenWidth}x${config.screenHeight}")
        }
        attempt.cancel()
        session?.awaitShutdown()
        return null
    }

    @Synchronized
    private fun takePending(): Attempt? = pending.also { pending = null }

    @Synchronized
    private fun cancel(launcher: Any): Boolean {
        if (owner !== launcher) return false
        owner = null
        val attempt = pending ?: return false
        attempt.cancelled = true
        return true
    }

    /** Call with containerLock held after cancel. */
    private fun drainCancelled() {
        val attempt = synchronized(this) {
            pending?.takeIf { it.cancelled }?.also { pending = null }
        }
        attempt?.session?.let { session ->
            session.close()
            session.awaitShutdown()
        }
    }

    fun closeFromLauncher(launcher: Any) {
        if (!cancel(launcher)) return
        scope.launch {
            containerLock.withLock { drainCancelled() }
        }
    }

    suspend fun closeAll(launcher: Any) {
        if (!cancel(launcher) && !containerLock.isLocked) return
        // Session cleanup outlives the window. The caller only waits while its Activity is alive.
        scope.async { containerLock.withLock { drainCancelled() } }.await()
    }

    private companion object { const val TAG = "SteamPrelaunch" }
}
