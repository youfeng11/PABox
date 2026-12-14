package com.youfeng.pabox

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.youfeng.pabox.data.settings.FrameRateLimit
import com.youfeng.pabox.diagnostics.DiagnosticAlerts
import com.youfeng.pabox.ui.settings.LogUploadDialog
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.common.SteamWindowInsets
import com.youfeng.pabox.ui.controls.ControlsEditorViewModel
import com.youfeng.pabox.ui.controls.GamepadViewModel
import com.youfeng.pabox.ui.desktop.SteamDesktopViewModel
import com.youfeng.pabox.ui.launcher.DesktopDestination
import com.youfeng.pabox.ui.launcher.LauncherAction
import com.youfeng.pabox.ui.launcher.LauncherContent
import com.youfeng.pabox.ui.launcher.LauncherViewModel
import com.youfeng.pabox.ui.settings.SettingsViewModel

class LauncherActivity : AppCompatActivity() {
    private val dependencies get() = (application as PABoxApplication).container
    private val launcher by viewModels<LauncherViewModel> {
        viewModelFactory { initializer { LauncherViewModel(dependencies.launcher, createSavedStateHandle()) } }
    }
    private val settings by viewModels<SettingsViewModel> {
        viewModelFactory { initializer { SettingsViewModel(dependencies.settings) } }
    }
    private val desktopModel by viewModels<SteamDesktopViewModel> {
        viewModelFactory { initializer { SteamDesktopViewModel(dependencies.strings, dependencies.startup, dependencies.launcher) } }
    }
    private val mapper by viewModels<GamepadViewModel> {
        viewModelFactory { initializer { GamepadViewModel(dependencies.inputTools, createSavedStateHandle()) } }
    }
    private val editor by viewModels<ControlsEditorViewModel> {
        viewModelFactory { initializer { ControlsEditorViewModel(dependencies.inputTools) } }
    }
    private var host by mutableStateOf<SteamDesktopHost?>(null)
    private var desktopActive = false
    private val prelaunchOwner = Any()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = back()
        })
        val transparentBars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = transparentBars, navigationBarStyle = transparentBars)
        window.isNavigationBarContrastEnforced = false
        // Keep a single edge-to-edge window. Each screen handles its own insets.
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        setContent {
            PABoxTheme {
                val ui by launcher.state.collectAsStateWithLifecycle()
                val preferences by settings.state.collectAsStateWithLifecycle()
                val diagnostic by DiagnosticAlerts.current.collectAsStateWithLifecycle()
                LaunchedEffect(ui.desktop) { showDestination(ui.desktop) }
                LaunchedEffect(ui.desktop != null) {
                    SteamWindowInsets.update(window, ui.desktop != null)
                }
                LaunchedEffect(ui.closing) {
                    if (ui.closing) closeApplication()
                }
                LauncherContent(ui, preferences, launcher::dispatch, settings::applyChange, ::openGitHub, ::back) {
                    // A SurfaceView attached during portrait layout can keep its old crop after rotation.
                    BoxWithConstraints(
                        Modifier.fillMaxSize().background(colorResource(R.color.pabox_desktop_background))
                    ) {
                        if (maxWidth >= maxHeight || isInMultiWindowMode) host?.Content()
                    }
                }
                if (!ui.closing) diagnostic?.let { reason ->
                    LogUploadDialog(reason) { DiagnosticAlerts.dismiss(reason) }
                }
            }
        }
    }

    private fun back() {
        if (desktopActive) host?.handleBack() else launcher.dispatch(LauncherAction.Back)
    }

    private fun showDestination(destination: DesktopDestination?) {
        if (destination == null) {
            if (!desktopActive) return
            desktopActive = false
            if (host?.preparingClient == true) {
                host?.destroy()
                host = null
            } else host?.pause()
            WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            window.attributes = window.attributes.apply { preferredRefreshRate = 0f }
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            launcher.resume()
            return
        }
        desktopActive = true
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            preferredRefreshRate = FrameRateLimit.DEFAULT.fps.toFloat()
        }
        val existing = host
        if (existing == null || !existing.canOpen(destination)) {
            existing?.destroy()
            host = SteamDesktopHost(this, desktopModel, settings, dependencies.sessions, mapper, editor, launcher::leaveDesktop).apply {
                create(destination)
            }
        } else existing.open(destination)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) host?.resume()
    }

    private fun closeApplication() {
        host?.destroy()
        host = null
        dependencies.sessions.closeAll(prelaunchOwner) {
            if (!isDestroyed && !isFinishing) finishAffinity()
        }
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing) return
        host?.start()
        dependencies.sessions.setStopped(prelaunchOwner, false)
        // A new installation still starts through the explicit install action.
        if (host == null) {
            dependencies.sessions.prelaunch(windowManager.currentWindowMetrics)
        }
    }

    override fun onStop() {
        host?.stop()
        dependencies.sessions.setStopped(prelaunchOwner, true)
        super.onStop()
    }

    override fun onDestroy() {
        host?.destroy()
        if (!isChangingConfigurations) dependencies.sessions.closePrelaunch(prelaunchOwner)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (desktopActive) host?.resume()
        else if (!isFinishing) launcher.resume()
    }

    override fun onPause() {
        if (desktopActive) host?.pause()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) SteamWindowInsets.update(window, desktopActive)
        if (desktopActive) host?.focusChanged()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        (desktopActive && host?.dispatchKeyEvent(event) == true) || super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        (desktopActive && host?.dispatchGenericMotionEvent(event) == true) || super.dispatchGenericMotionEvent(event)

    private fun openGitHub() {
        val link = Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/youfeng11/PABox"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            startActivity(link)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.launcher_github_open_error, Toast.LENGTH_SHORT).show()
        }
    }
}
