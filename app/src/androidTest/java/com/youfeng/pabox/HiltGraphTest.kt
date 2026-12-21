package com.youfeng.pabox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import com.youfeng.pabox.diagnostics.DiagnosticAlerts
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.steam.SteamSessionRepository
import com.youfeng.pabox.steam.session.DesktopUpdate
import com.youfeng.pabox.ui.controls.ControlsEditorViewModel
import com.youfeng.pabox.ui.controls.GamepadViewModel
import com.youfeng.pabox.ui.desktop.SteamDesktopHost
import com.youfeng.pabox.ui.desktop.SteamDesktopViewModel
import com.youfeng.pabox.ui.launcher.AppStartup
import com.youfeng.pabox.ui.launcher.AppStartupViewModel
import com.youfeng.pabox.ui.launcher.LauncherAction
import com.youfeng.pabox.ui.launcher.LauncherPage
import com.youfeng.pabox.ui.launcher.LauncherViewModel
import com.youfeng.pabox.ui.settings.ReportViewModel
import com.youfeng.pabox.ui.settings.SettingsViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

/** Exercise the real application graph and Activity default factory, without starting a game. */
class HiltGraphTest {
    // Wait for production initialization. Priming the stores here would hide cold-start races.
    private fun ActivityScenario<LauncherActivity>.awaitReady() {
        lateinit var startup: AppStartupViewModel
        onActivity { startup = ViewModelProvider(it)[AppStartupViewModel::class.java] }
        val result = runBlocking { withTimeout(15_000) { startup.state.first { it != AppStartup.Loading } } }
        assertEquals(AppStartup.Ready, result)
    }

    private fun models(activity: LauncherActivity): List<ViewModel> {
        val provider = ViewModelProvider(activity)
        return listOf(
            provider[AppStartupViewModel::class.java],
            provider[LauncherViewModel::class.java], provider[SettingsViewModel::class.java],
            provider[SteamDesktopViewModel::class.java], provider[GamepadViewModel::class.java],
            provider[ControlsEditorViewModel::class.java], provider[ReportViewModel::class.java],
        )
    }

    @Test fun destroyedHostIgnoresLateFrameAndFailureNotifications() {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.awaitReady()
            scenario.onActivity { activity ->
                val provider = ViewModelProvider(activity)
                val model = provider[SteamDesktopViewModel::class.java]
                fun host() = SteamDesktopHost(
                    activity, model, provider[SettingsViewModel::class.java],
                    activity.workerFactory, activity.controlsFactory, provider[GamepadViewModel::class.java],
                    provider[ControlsEditorViewModel::class.java], { fail("Unexpected navigation") },
                )
                // Without a layout pass no X11 or Steam connection can start.
                val first = host()
                first.create(DesktopMode.GAME)
                first.resume()
                first.pause()
                first.destroy()
                val second = host()
                second.create(DesktopMode.ACCOUNT)
                try {
                    val before = model.state.value
                    first.onUpdate(DesktopUpdate.Failed(clientDownload = true, serious = false))
                    first.onUpdate(DesktopUpdate.Stopped)
                    assertEquals(before, model.state.value)
                    assertTrue(second.preparingClient)
                } finally {
                    second.destroy()
                }
            }
        }
    }

    @Test fun sharedDependenciesAndViewModelsSurviveActivityRecreation() {
        lateinit var sessions: SteamSessionRepository
        lateinit var first: List<ViewModel>
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.awaitReady()
            scenario.onActivity { activity ->
                first = models(activity)
                ViewModelProvider(activity)[LauncherViewModel::class.java].dispatch(LauncherAction.Settings)
                sessions = activity.sessions
                val view = activity.controlsFactory.create(activity, 1f)
                assertSame(activity, view.context)
                val reports = ViewModelProvider(activity)[ReportViewModel::class.java]
                reports.open()
                val application = activity.application as PABoxApplication
                assertEquals(DiagnosticAlerts.Reason.MANUAL, application.alerts.current.value)
            }
            scenario.recreate()
            scenario.onActivity { activity ->
                assertSame(sessions, activity.sessions)
                assertSame(activity, activity.controlsFactory.create(activity, 1f).context)
                first.zip(models(activity)).forEach { (before, after) -> assertSame(before, after) }
                val launcher = ViewModelProvider(activity)[LauncherViewModel::class.java]
                assertEquals(LauncherPage.Settings, launcher.state.value.page)
                activity.onBackPressedDispatcher.onBackPressed()
                assertEquals(LauncherPage.Home, launcher.state.value.page)
                val reports = ViewModelProvider(activity)[ReportViewModel::class.java]
                assertEquals(DiagnosticAlerts.Reason.MANUAL, reports.dialog.value?.reason)
                reports.dismiss()
                assertNull((activity.application as PABoxApplication).alerts.current.value)
            }
        }
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.awaitReady()
            scenario.onActivity { activity ->
                assertSame(sessions, activity.sessions)
                first.zip(models(activity)).forEach { (before, after) -> assertNotSame(before, after) }
            }
        }
    }
}
