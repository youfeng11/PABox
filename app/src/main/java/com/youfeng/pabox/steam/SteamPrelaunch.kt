package com.youfeng.pabox.steam

import android.content.Context
import android.util.Log
import com.youfeng.pabox.diagnostics.DiagnosticAlerts
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import java.io.IOException
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Starts the shared Steam client without an Activity and hands it to the desktop on request. */
internal object SteamPrelaunch {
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
        Thread({
            containerLock.withLock {
                if (attempt.cancelled) return@withLock
                if (!SteamRuntimeProvisioner.canPrelaunch(SteamRuntimeProvisioner.location(app))) {
                    synchronized(this) { if (pending === attempt) pending = null }
                    return@withLock
                }
                try {
                    val session = SteamDesktopSession.prepare(
                        app, SteamDesktopSession.Mode.IDLE, true, { attempt.cancelled }, { _, _ -> }, {},
                    )
                    attempt.session = session
                    session.configureDesktop()
                    val worker = SteamDesktopSession.prepareDirectGraphics(app)
                    attempt.process = session.start(config, worker) {}
                    if (launcherStopped && !attempt.cancelled) session.prepareForShutdown()
                    Log.i(TAG, "Steam prelaunch started at ${config.screenWidth}x${config.screenHeight}")
                } catch (failure: IOException) {
                    if (!attempt.cancelled) {
                        Log.w(TAG, "Steam prelaunch failed", failure)
                        if (failure !is SteamRuntimeProvisioner.ClientDownloadFailure &&
                            DiagnosticAlerts.seriousFailure(failure)) {
                            DiagnosticAlerts.show(DiagnosticAlerts.Reason.RUNTIME)
                        }
                    }
                    attempt.cancel()
                    drainCancelled()
                } catch (_: InterruptedException) {
                    attempt.cancel()
                    Thread.currentThread().interrupt()
                }
            }
        }, "steam-prelaunch").start()
    }

    // After handoff the desktop host handles the failure instead.
    @Synchronized
    fun onUnexpectedExit(session: SteamDesktopSession) {
        val attempt = pending ?: return
        if (!attempt.cancelled && attempt.session === session) {
            DiagnosticAlerts.show(DiagnosticAlerts.Reason.RUNTIME)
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
        attempt.cancel()
        return true
    }

    /** Call with containerLock held after cancel. */
    fun drainCancelled() {
        val attempt = synchronized(this) {
            pending?.takeIf { it.cancelled }?.also { pending = null }
        }
        attempt?.session?.awaitShutdown()
    }

    fun closeFromLauncher(launcher: Any) {
        if (!cancel(launcher)) return
        Thread({
            containerLock.withLock { drainCancelled() }
        }, "steam-prelaunch-exit").start()
    }

    fun closeAll(launcher: Any, onClosed: () -> Unit) {
        if (!cancel(launcher) && !containerLock.isLocked) {
            onClosed()
            return
        }
        Thread({
            containerLock.withLock { drainCancelled() }
            android.os.Handler(android.os.Looper.getMainLooper()).post { onClosed() }
        }, "steam-app-exit").start()
    }

    private const val TAG = "SteamPrelaunch"
}
