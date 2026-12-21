package com.youfeng.pabox.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One prompt per incident, independent of the current launcher/desktop screen. */
@Singleton
internal class DiagnosticAlerts @Inject constructor() {
    enum class Reason { MANUAL, PREVIOUS_CRASH, GAME, RUNTIME }
    private val pending = MutableStateFlow<Reason?>(null)
    val current = pending.asStateFlow()

    fun show(reason: Reason) {
        pending.compareAndSet(null, reason)
    }

    fun dismiss(reason: Reason) {
        pending.compareAndSet(reason, null)
    }

    companion object {
        fun terminalGameFailure(phase: String, previous: String, retrying: Boolean) =
            phase != previous && !retrying && (phase == "game-failed" || phase == "steam-init-failed")

        fun seriousFailure(error: Throwable): Boolean =
            error is IOException && generateSequence<Throwable>(error) { it.cause }.none {
                it is UnknownHostException || it is SocketException || it is SocketTimeoutException ||
                    it is SSLException || it is InterruptedException
            }

        fun unexpectedExit(reason: Int, status: Int, importance: Int): Boolean = when (reason) {
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE,
            ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> true
            ApplicationExitInfo.REASON_SIGNALED -> status in setOf(4, 5, 6, 7, 8, 11) // Exclude SIGKILL and SIGTERM.
            ApplicationExitInfo.REASON_LOW_MEMORY ->
                importance in 1..ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
            else -> false
        }
    }
}
