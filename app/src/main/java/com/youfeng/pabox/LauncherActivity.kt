package com.youfeng.pabox

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ActivityInfo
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
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.youfeng.pabox.data.settings.FrameRateLimit
import com.youfeng.pabox.data.settings.LauncherPreferences
import com.youfeng.pabox.data.settings.PreferenceFiles
import com.youfeng.pabox.diagnostics.LogShare
import com.youfeng.pabox.input.InputControlsView
import com.youfeng.pabox.steam.SteamSessionRepository
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.common.SteamWindowInsets
import com.youfeng.pabox.ui.controls.ControlsEditorViewModel
import com.youfeng.pabox.ui.controls.GamepadViewModel
import com.youfeng.pabox.ui.desktop.SteamDesktopViewModel
import com.youfeng.pabox.ui.launcher.DesktopDestination
import com.youfeng.pabox.ui.launcher.LauncherAction
import com.youfeng.pabox.ui.launcher.LauncherContent
import com.youfeng.pabox.ui.launcher.LauncherViewModel
import com.youfeng.pabox.ui.settings.LogUploadDialog
import com.youfeng.pabox.ui.settings.ReportViewModel
import com.youfeng.pabox.ui.settings.SettingsViewModel
import dagger.hilt.android.AndroidEntryPoint
import dagger.Lazy
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@AndroidEntryPoint
class LauncherActivity : AppCompatActivity() {
    @Inject internal lateinit var sessionProvider: Lazy<SteamSessionRepository>
    @Inject internal lateinit var controlsFactory: InputControlsView.Factory
    internal val sessions get() = sessionProvider.get()
    private var settingsLoaded by mutableStateOf(false)
    private var settingsError by mutableStateOf<Exception?>(null)
    private var loadAttempt by mutableStateOf(0)

    private val launcher by viewModels<LauncherViewModel>()
    private val settings by viewModels<SettingsViewModel>()
    private val desktopModel by viewModels<SteamDesktopViewModel>()
    private val mapper by viewModels<GamepadViewModel>()
    private val editor by viewModels<ControlsEditorViewModel>()
    private val reports by viewModels<ReportViewModel>()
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
                LaunchedEffect(loadAttempt) {
                    try {
                        PreferenceFiles.get(applicationContext).awaitReady()
                        AppCompatDelegate.setDefaultNightMode(LauncherPreferences(applicationContext).getThemeMode())
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        android.util.Log.e("PABox/Settings", "Cannot load settings", failure)
                        settingsError = failure
                        return@LaunchedEffect
                    }
                    settingsLoaded = true
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) startSession()
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) launcher.resume()
                }
                if (!settingsLoaded) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                    if (settingsError != null) AlertDialog(
                        onDismissRequest = {},
                        text = { Text(stringResource(R.string.settings_load_failed)) },
                        confirmButton = {
                            TextButton(onClick = { settingsError = null; loadAttempt++ }) {
                                Text(stringResource(R.string.settings_retry))
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { finish() }) { Text(stringResource(android.R.string.cancel)) }
                        },
                    )
                    return@PABoxTheme
                }
                val ui by launcher.state.collectAsStateWithLifecycle()
                val preferences by settings.state.collectAsStateWithLifecycle()
                val diagnostic by reports.dialog.collectAsStateWithLifecycle()
                LaunchedEffect(ui.desktop) { showDestination(ui.desktop) }
                LaunchedEffect(ui.desktop != null) {
                    SteamWindowInsets.update(window, ui.desktop != null)
                }
                LaunchedEffect(ui.closing) {
                    if (ui.closing) closeApplication()
                }
                LauncherContent(ui, preferences, launcher::dispatch, settings::applyChange, ::openGitHub, ::back, reports::open) {
                    // A SurfaceView attached during portrait layout can keep its old crop after rotation.
                    BoxWithConstraints(
                        Modifier.fillMaxSize().background(colorResource(R.color.pabox_desktop_background))
                    ) {
                        if (maxWidth >= maxHeight || isInMultiWindowMode) host?.Content()
                    }
                }
                if (!ui.closing) diagnostic?.let { dialog ->
                    LogUploadDialog(dialog, reports::upload, ::copyReportId, reports::dismiss) { snapshot ->
                        val send = LogShare.intent(applicationContext, snapshot)
                        startActivity(Intent.createChooser(send, getString(R.string.report_share)))
                    }
                }
            }
        }
    }

    private fun back() {
        if (!settingsLoaded) { finish(); return }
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
            host = SteamDesktopHost(this, desktopModel, settings, sessions, controlsFactory, mapper, editor, launcher::leaveDesktop).apply {
                create(destination)
            }
        } else existing.open(destination)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) host?.resume()
    }

    private fun closeApplication() {
        host?.destroy()
        host = null
        lifecycleScope.launch {
            sessions.closeAll(prelaunchOwner)
            if (!isDestroyed && !isFinishing) finishAffinity()
        }
    }

    override fun onStart() {
        super.onStart()
        if (isFinishing || !settingsLoaded) return
        startSession()
    }

    private fun startSession() {
        host?.start()
        sessions.setStopped(prelaunchOwner, false)
        // A new installation still starts through the explicit install action.
        if (host == null) {
            sessions.prelaunch(windowManager.currentWindowMetrics)
        }
    }

    override fun onStop() {
        host?.stop()
        if (settingsLoaded) sessions.setStopped(prelaunchOwner, true)
        super.onStop()
    }

    override fun onDestroy() {
        host?.destroy()
        if (settingsLoaded && !isChangingConfigurations) sessions.closePrelaunch(prelaunchOwner)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (desktopActive) host?.resume()
        else if (!isFinishing && settingsLoaded) launcher.resume()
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
