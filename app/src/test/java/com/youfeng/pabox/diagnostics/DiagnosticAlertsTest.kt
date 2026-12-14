package com.youfeng.pabox.diagnostics

import android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED
import android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
import android.app.ApplicationExitInfo
import com.youfeng.pabox.diagnostics.DiagnosticAlerts.Reason
import java.io.IOException
import java.net.SocketTimeoutException
import org.junit.Assert.*
import org.junit.Test

class DiagnosticAlertsTest {
    @Test fun distinguishesCrashesFromNormalExitsAndBackgroundReclamation() {
        fun alerts(reason: Int, signal: Int = 0, importance: Int = IMPORTANCE_FOREGROUND) =
            DiagnosticAlerts.unexpectedExit(reason, signal, importance)
        assertTrue(alerts(ApplicationExitInfo.REASON_CRASH))
        assertTrue(alerts(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertTrue(alerts(ApplicationExitInfo.REASON_ANR))
        assertTrue(alerts(ApplicationExitInfo.REASON_SIGNALED, 11))
        assertTrue(alerts(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertFalse(alerts(ApplicationExitInfo.REASON_LOW_MEMORY, importance = IMPORTANCE_CACHED))
        assertFalse(alerts(ApplicationExitInfo.REASON_SIGNALED, 9))
        assertFalse(alerts(ApplicationExitInfo.REASON_USER_REQUESTED))
        assertFalse(alerts(ApplicationExitInfo.REASON_EXIT_SELF))
    }

    @Test fun waitsForRetriesAndIgnoresNonfatalFailures() {
        assertTrue(DiagnosticAlerts.terminalGameFailure("game-failed", "game", false))
        assertTrue(DiagnosticAlerts.terminalGameFailure("steam-init-failed", "game", false))
        assertFalse(DiagnosticAlerts.terminalGameFailure("steam-init-failed", "game", true))
        assertFalse(DiagnosticAlerts.terminalGameFailure("game-failed", "game-failed", false))
        assertFalse(DiagnosticAlerts.terminalGameFailure("idle", "game", false))
        assertFalse(DiagnosticAlerts.terminalGameFailure("account-required", "game", false))
        assertFalse(DiagnosticAlerts.seriousFailure(IOException(SocketTimeoutException())))
        assertFalse(DiagnosticAlerts.seriousFailure(InterruptedException()))
        assertTrue(DiagnosticAlerts.seriousFailure(IOException("Steam runtime exited")))
    }

    @Test fun repeatedErrorsDoNotReplaceAnOpenReport() {
        DiagnosticAlerts.show(Reason.GAME)
        DiagnosticAlerts.show(Reason.RUNTIME)
        assertEquals(Reason.GAME, DiagnosticAlerts.current.value)
        DiagnosticAlerts.dismiss(Reason.RUNTIME)
        assertEquals(Reason.GAME, DiagnosticAlerts.current.value)
        DiagnosticAlerts.dismiss(Reason.GAME)
        assertNull(DiagnosticAlerts.current.value)
    }
}
