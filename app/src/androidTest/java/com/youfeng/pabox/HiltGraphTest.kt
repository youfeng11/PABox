package com.youfeng.pabox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import com.youfeng.pabox.diagnostics.DiagnosticAlerts
import com.youfeng.pabox.steam.SteamSessionRepository
import com.youfeng.pabox.ui.controls.ControlsEditorViewModel
import com.youfeng.pabox.ui.controls.GamepadViewModel
import com.youfeng.pabox.ui.desktop.SteamDesktopViewModel
import com.youfeng.pabox.ui.launcher.LauncherViewModel
import com.youfeng.pabox.ui.settings.ReportViewModel
import com.youfeng.pabox.ui.settings.SettingsViewModel
import org.junit.Assert.*
import org.junit.Test
import org.junit.Before
import kotlinx.coroutines.runBlocking
import com.youfeng.pabox.data.settings.PreferenceFiles
import androidx.test.platform.app.InstrumentationRegistry

/** Exercise the real application graph and Activity default factory, without starting a game. */
class HiltGraphTest {
    @Before fun loadSettings() = runBlocking {
        PreferenceFiles.get(InstrumentationRegistry.getInstrumentation().targetContext).awaitReady()
    }

    private fun models(activity: LauncherActivity): List<ViewModel> {
        val provider = ViewModelProvider(activity)
        return listOf(
            provider[LauncherViewModel::class.java], provider[SettingsViewModel::class.java],
            provider[SteamDesktopViewModel::class.java], provider[GamepadViewModel::class.java],
            provider[ControlsEditorViewModel::class.java], provider[ReportViewModel::class.java],
        )
    }

    @Test fun sharedDependenciesAndViewModelsSurviveActivityRecreation() {
        lateinit var sessions: SteamSessionRepository
        lateinit var first: List<ViewModel>
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                first = models(activity)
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
                val reports = ViewModelProvider(activity)[ReportViewModel::class.java]
                assertEquals(DiagnosticAlerts.Reason.MANUAL, reports.dialog.value?.reason)
                reports.dismiss()
                assertNull((activity.application as PABoxApplication).alerts.current.value)
            }
        }
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                assertSame(sessions, activity.sessions)
                first.zip(models(activity)).forEach { (before, after) -> assertNotSame(before, after) }
            }
        }
    }
}
