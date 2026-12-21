package com.youfeng.pabox.ui.launcher

import android.content.pm.ActivityInfo
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.colorResource
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.youfeng.pabox.R
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.steam.SteamSessionRepository
import com.youfeng.pabox.ui.common.SteamWindowInsets
import com.youfeng.pabox.ui.desktop.SteamDesktopHost
import com.youfeng.pabox.ui.desktop.desktopConfig
import com.youfeng.pabox.ui.settings.SettingsViewModel
import kotlinx.coroutines.launch

/** One window owns one host. A hidden host may still have a live Steam session. */
internal class LauncherDesktop(
    private val activity: AppCompatActivity,
    private val launcher: LauncherViewModel,
    private val settings: SettingsViewModel,
    private val sessions: SteamSessionRepository,
    private val createHost: () -> SteamDesktopHost,
) : DefaultLifecycleObserver {
    private val window get() = activity.window
    private val ownerToken = Any()
    private var host by mutableStateOf<SteamDesktopHost?>(null)
    private var active = false

    @Composable
    fun Content() {
        // Attaching a SurfaceView before rotation can retain a portrait crop.
        BoxWithConstraints(Modifier.fillMaxSize().background(colorResource(R.color.pabox_desktop_background))) {
            if (maxWidth >= maxHeight || activity.isInMultiWindowMode) host?.Content()
        }
    }

    fun back() {
        if (active) host?.handleBack() else launcher.dispatch(LauncherAction.Back)
    }

    fun showDestination(destination: DesktopMode?) {
        if (destination == null) {
            if (!active) return
            active = false
            if (host?.preparingClient == true) {
                host?.destroy()
                host = null
            } else host?.pause()
            WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            launcher.resume()
        } else {
            active = true
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            val existing = host
            if (existing == null || !existing.canOpen(destination)) {
                existing?.destroy()
                host = createHost().apply { create(destination) }
            } else existing.open(destination)
            if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) host?.resume()
        }
        SteamWindowInsets.update(window, active)
    }

    fun closeApplication() {
        host?.destroy()
        host = null
        activity.lifecycleScope.launch {
            sessions.closeAll(ownerToken)
            if (!activity.isDestroyed && !activity.isFinishing) activity.finishAffinity()
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        if (activity.isFinishing || launcher.state.value.closing) return
        host?.start()
        sessions.setStopped(ownerToken, false)
        if (host == null && launcher.state.value.desktop == null) {
            sessions.prelaunch(activity.windowManager.currentWindowMetrics.desktopConfig(settings.state.value))
        }
    }

    override fun onResume(owner: LifecycleOwner) {
        if (activity.isFinishing || launcher.state.value.closing) return
        if (active) host?.resume() else launcher.resume()
    }

    override fun onPause(owner: LifecycleOwner) {
        if (active) host?.pause()
    }

    override fun onStop(owner: LifecycleOwner) {
        host?.stop()
        sessions.setStopped(ownerToken, true)
    }

    override fun onDestroy(owner: LifecycleOwner) {
        host?.destroy()
        host = null
        if (!activity.isChangingConfigurations) sessions.closePrelaunch(ownerToken)
    }

    fun focusChanged(hasFocus: Boolean) {
        if (hasFocus) SteamWindowInsets.update(window, active)
        if (active) host?.focusChanged()
    }

    fun dispatchKeyEvent(event: KeyEvent) = active && host?.dispatchKeyEvent(event) == true
    fun dispatchGenericMotionEvent(event: MotionEvent) = active && host?.dispatchGenericMotionEvent(event) == true
}
