package com.youfeng.pabox

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.lifecycleScope
import com.youfeng.pabox.diagnostics.LogShare
import com.youfeng.pabox.input.InputControlsView
import com.youfeng.pabox.steam.SteamSessionRepository
import com.youfeng.pabox.steam.session.DesktopSessionWorker
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.controls.ControlsEditorViewModel
import com.youfeng.pabox.ui.controls.GamepadViewModel
import com.youfeng.pabox.ui.desktop.SteamDesktopHost
import com.youfeng.pabox.ui.desktop.SteamDesktopViewModel
import com.youfeng.pabox.ui.launcher.AppStartup
import com.youfeng.pabox.ui.launcher.AppStartupViewModel
import com.youfeng.pabox.ui.launcher.LauncherDesktop
import com.youfeng.pabox.ui.launcher.LauncherRoute
import com.youfeng.pabox.ui.launcher.LauncherViewModel
import com.youfeng.pabox.ui.launcher.StartupScreen
import com.youfeng.pabox.ui.settings.ReportViewModel
import com.youfeng.pabox.ui.settings.SettingsViewModel
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@AndroidEntryPoint
class LauncherActivity : AppCompatActivity() {
    @Inject internal lateinit var sessions: SteamSessionRepository
    @Inject internal lateinit var workerFactory: DesktopSessionWorker.Factory
    @Inject internal lateinit var controlsFactory: InputControlsView.Factory
    private val startup by viewModels<AppStartupViewModel>()

    private val launcher by viewModels<LauncherViewModel>()
    private val settings by viewModels<SettingsViewModel>()
    private val desktopModel by viewModels<SteamDesktopViewModel>()
    private val mapper by viewModels<GamepadViewModel>()
    private val editor by viewModels<ControlsEditorViewModel>()
    private val reports by viewModels<ReportViewModel>()
    private var desktop by mutableStateOf<LauncherDesktop?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = desktop?.back() ?: finish()
        })
        val transparentBars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparentBars, navigationBarStyle = transparentBars)
        window.isNavigationBarContrastEnforced = false
        // Keep a single edge-to-edge window. Each screen handles its own insets.
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        lifecycleScope.launch {
            startup.state.first { it == AppStartup.Ready }
            if (isFinishing || isDestroyed) return@launch
            // addObserver catches up if the first disk read finished after onResume.
            desktop = LauncherDesktop(this@LauncherActivity, launcher, settings, sessions) {
                SteamDesktopHost(this@LauncherActivity, desktopModel, settings, workerFactory, controlsFactory,
                    mapper, editor, launcher::leaveDesktop)
            }.also(lifecycle::addObserver)
        }
        setContent {
            PABoxTheme {
                val windowHost = desktop
                if (windowHost == null) StartupScreen(startup, ::finish)
                else LauncherRoute(launcher, settings, reports, windowHost, ::openGitHub, ::copyReportId) { snapshot ->
                    val send = LogShare.intent(applicationContext, snapshot)
                    startActivity(Intent.createChooser(send, getString(R.string.report_share)))
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        desktop?.focusChanged(hasFocus)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        desktop?.dispatchKeyEvent(event) == true || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        desktop?.dispatchGenericMotionEvent(event) == true || super.dispatchGenericMotionEvent(event)

    private fun copyReportId(id: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("PABox", id))
    }

    private fun openGitHub() {
        val link = Intent(Intent.ACTION_VIEW, "https://github.com/youfeng11/PABox".toUri())
            .addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            startActivity(link)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.launcher_github_open_error, Toast.LENGTH_SHORT).show()
        }
    }
}
