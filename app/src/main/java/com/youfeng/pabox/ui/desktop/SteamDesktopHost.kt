package com.youfeng.pabox.ui.desktop

import android.graphics.SurfaceTexture
import android.util.Size
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.Composable
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.youfeng.pabox.R
import com.youfeng.pabox.SteamGpuOutput
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.gamepatch.GameTouchProtocol
import com.youfeng.pabox.gamepatch.GameTouchProtocol.HIDE_PREVIEW
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_ARMED
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_CANCEL
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_PREVIEW
import com.youfeng.pabox.input.Binding
import com.youfeng.pabox.input.GameTouchLayout
import com.youfeng.pabox.input.GamepadHandler
import com.youfeng.pabox.input.InputControlsView
import com.youfeng.pabox.steam.SteamDesktopConfig
import com.youfeng.pabox.steam.X11GpuPresenter
import com.youfeng.pabox.steam.session.DesktopSessionWorker
import com.youfeng.pabox.steam.session.DesktopUpdate
import com.youfeng.pabox.ui.controls.ControlsEditorViewModel
import com.youfeng.pabox.ui.controls.GamepadViewModel
import com.youfeng.pabox.ui.settings.SettingsViewModel
import java.nio.file.Path
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Activity-scoped owner of the native surfaces and Android input callbacks. */
internal class SteamDesktopHost(
    private val activity: AppCompatActivity,
    private val model: SteamDesktopViewModel,
    private val settings: SettingsViewModel,
    private val workerFactory: DesktopSessionWorker.Factory,
    private val controlsFactory: InputControlsView.Factory,
    private val mapper: GamepadViewModel,
    private val editor: ControlsEditorViewModel,
    private val onReturn: () -> Unit,
) : DesktopSessionWorker.Output {
    private val window get() = activity.window
    private fun runOnUiThread(action: () -> Unit) = activity.runOnUiThread { if (!closed) action() }
    private lateinit var contents: GameTouchLayout

    fun canOpen(destination: DesktopMode): Boolean {
        if (closed || runtimeFailed || !worker.accepts(destination)) return false
        val launched = desktopConfig ?: return false
        val current = activity.windowManager.currentWindowMetrics.desktopConfig(settings.state.value)
        return launched.canReuse(current, worker.gameRunning || gameVisible)
    }

    val preparingClient get() = worker.preparingClient

    private lateinit var worker: DesktopSessionWorker
    private var desktopJob: Job? = null
    private var desktopConfig: SteamDesktopConfig? = null
    @Volatile private var closed = false
    private lateinit var input: DesktopInput
    private val desktop get() = input.view
    private lateinit var clientOutput: TextureView
    private val gpuOutput = SteamGpuOutput(activity)
    private val clientOpen get() = worker.clientOpen
    private val gameRequested get() = worker.route.gameRequested
    private val desktopUi = SteamDesktopUi(controlsFactory)
    private lateinit var controlOverlay: InputControlsView
    private var returningToLauncher = false
    private var returnWhenResumed = false
    private var runtimeFailed = false
    private lateinit var gamepad: GamepadHandler
    private val touchAdaptation get() = settings.state.value.touchAdaptation
    private val frameRateLimit get() = settings.state.value.frameRate
    private val gameVisible get() = model.state.value.gameVisible
    private var resumed = false
    private val feedback = GameFrameFeedback(model::setFps, { frameRateLimit.fps }) {
        input.refreshBuildArea()
        refreshMapTool()
    }
    private val refreshEscapeFeedback = object : Runnable {
        override fun run() {
            controlOverlay.removeCallbacks(this)
            if (closed || !resumed || !gameVisible || clientOpen || !model.isDesktop ||
                !touchAdaptation || !controlOverlay.inEscapeMode) return
            controlOverlay.setEscapeFeedback(worker.escapeState()?.escapeFeedback ?: 0L)
            controlOverlay.postOnAnimation(this)
        }
    }

    fun handleBack() {
        when {
            !model.isDesktop -> closeToolPage()
            clientOpen -> closeClientPage()
            gameVisible && touchAdaptation && worker.panState()?.mapTool == GameTouchProtocol.CLEAR_ROOMS ->
                input.bindings.requestPlacement(PLACE_CANCEL, PLACE_ARMED)
            gameVisible && touchAdaptation && model.state.value.mapTool != null -> chooseMapTool(null)
            gameVisible -> if (!touchAdaptation || !input.bindings.requestPlacement(GameTouchProtocol.EXIT_BUILD, PLACE_PREVIEW)) {
                input.bindings.tapBinding(Binding.KEY_ESCAPE, -1, -1)
            }
            else -> returnToLauncher()
        }
    }

    fun create(destination: DesktopMode) {
        worker = workerFactory.create(destination, this)
        model.start(destination)
        contents = GameTouchLayout(activity).apply {
            setBackgroundColor(activity.getColor(R.color.pabox_desktop_background))
            isMotionEventSplittingEnabled = true
        }
        contents.addView(gpuOutput, fillParent())
        clientOutput = TextureView(activity).apply {
            visibility = View.INVISIBLE
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                    worker.clientTarget = X11GpuPresenter.Target(Surface(texture), width, height)
                }

                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                    worker.clientTarget?.let { worker.clientTarget = X11GpuPresenter.Target(it.surface, width, height) }
                }

                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    val surface = worker.clientTarget?.surface
                    worker.clientTarget = null
                    surface?.release()
                    desktop.invalidate()
                    return true
                }
            }
        }
        contents.addView(clientOutput, fillParent())
        controlOverlay = controlsFactory.create(activity, 1f).apply {
            visibility = View.GONE
            onControlsVisibilityChanged = model::setControlsVisible
        }
        input = DesktopInput(
            activity, worker, controlOverlay, clientOutput, model.state, settings.state,
            openTouchToolsMenu = { model.showMenu(DesktopMenu.TouchTools) },
            onToggleKeyboard = ::toggleGameKeyboard,
        )
        desktop.visibility = View.INVISIBLE
        contents.addView(desktop, fillParent())
        contents.addView(controlOverlay, fillParent())
        contents.routeControls(controlOverlay, desktop) {
            gameVisible && touchAdaptation && controlOverlay.inEscapeMode &&
                controlOverlay.isVisible && !controlOverlay.isEditMode()
        }
        gamepad = GamepadHandler(controlOverlay, mapper::savedKeys)
        desktop.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                view: View, left: Int, top: Int, right: Int, bottom: Int,
                oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int
            ) {
                val width = right - left
                val height = bottom - top
                if (width <= 0 || height <= 0) return
                view.removeOnLayoutChangeListener(this)
                launchDesktop(width, height)
            }
        })
        refreshGameInput()
    }

    @Composable
    fun Content() {
        desktopUi.Content(
            contents, ::toggleGameKeyboard, { model.showMenu(DesktopMenu.Controls) }, ::closeClientPage,
            model, settings, mapper, editor, ::handleStatusAction, ::handleMenuAction,
            onMapTool = ::chooseMapTool, onToolBack = ::closeToolPage, onControlsSaved = ::reloadControlLayout,
        )
    }

    fun open(destination: DesktopMode) {
        returningToLauncher = false
        returnWhenResumed = false
        val running = worker.gameRunning
        val requested = worker.open(destination)
        model.request(destination, running)
        if (destination.runsGame()) {
            showDesktop(running && gameVisible, running, if (running) "game" else "preparing")
        } else {
            showDesktop(false, false, requireNotNull(requested.client).phase)
        }
    }

    private fun fillParent() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
    )

    private fun launchDesktop(width: Int, height: Int) {
        if (closed || desktopJob != null) return
        val config = SteamDesktopConfig.forViewport(width, height, settings.state.value)
        desktopConfig = config
        desktopJob = activity.lifecycleScope.launch(CoroutineName("steam-desktop")) { worker.run(config) }
    }

    fun focusChanged() = refreshGameInput()
    fun start() = worker.setStopped(false)
    fun stop() = worker.setStopped(true)

    fun resume() {
        resumed = true
        worker.setResumed(true)
        if (returnWhenResumed && model.isDesktop) {
            returnWhenResumed = false
            returnToLauncher()
            return
        }
        reloadControlLayout()
        refreshGameInput()
        refreshFeedback()
    }

    fun pause() {
        resumed = false
        worker.setResumed(false)
        refreshGameInput()
        refreshFeedback()
    }

    private fun reloadControlLayout() {
        if (closed || activity.isDestroyed) return
        controlOverlay.loadFromPrefsOrDefault()
        worker.panState()?.roomToolEnabled = touchAdaptation
        if (!touchAdaptation) {
            input.bindings.requestPlacement(HIDE_PREVIEW, PLACE_PREVIEW)
            input.refreshBuildArea()
            refreshMapTool()
        }
    }

    private fun openToolPage(page: SteamPage) {
        WindowCompat.getInsetsController(window, desktop).hide(WindowInsetsCompat.Type.ime())
        model.showPage(page)
        refreshGameInput()
        refreshFeedback()
    }

    private fun closeToolPage() {
        if (model.isDesktop) return
        if (model.state.value.page == SteamPage.Gamepad) mapper.cancel()
        model.showPage(SteamPage.Desktop)
        if (returnWhenResumed && resumed) {
            returnWhenResumed = false
            returnToLauncher()
        } else {
            refreshGameInput()
            refreshFeedback()
        }
    }

    private fun refreshGameInput() {
        if (!::gamepad.isInitialized) return
        val nativePage = model.isDesktop
        if (!touchAdaptation || !gameVisible || clientOpen) worker.escapeState()?.clearEscapeTarget()
        controlOverlay.isVisible = nativePage && gameVisible
        desktop.isFocusableInTouchMode = nativePage
        desktop.isFocusable = nativePage
        if (nativePage && resumed && gameVisible && activity.hasWindowFocus()) {
            desktop.requestFocus()
            gamepad.start()
        } else {
            gamepad.stop()
            input.cancelInput()
            controlOverlay.resetAll()
            input.bindings.releaseAll()
        }
        refreshEscapeFeedback.run()
    }

    fun dispatchKeyEvent(event: KeyEvent): Boolean =
        (model.state.value.page == SteamPage.Gamepad && desktopUi.handleToolKey(event)) ||
            (model.isDesktop && gameVisible && activity.hasWindowFocus() && gamepad.onKey(event))

    fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        (model.isDesktop && gameVisible && activity.hasWindowFocus() && gamepad.onMotion(event))

    private fun toggleGameKeyboard() {
        val controller = WindowCompat.getInsetsController(window, desktop)
        val ime = WindowInsetsCompat.Type.ime()
        if (desktop.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true) {
            controller.hide(ime)
        } else {
            desktop.requestFocus()
            controller.show(ime)
        }
    }

    private fun chooseMapTool(tool: MapTool?) {
        if (!gameVisible || !touchAdaptation) return
        val state = worker.panState() ?: return
        if (state.mapTool == 0 || controlOverlay.inCharacterMode) return
        input.cancelInput()
        if (tool == MapTool.MultiSelect) {
            if (state.selectedStaff > 0) state.queuePlacement(GameTouchProtocol.TOGGLE_STAFF_MULTI, 0, 0)
            return
        }
        val command = when (tool) {
            MapTool.CancelJobs -> GameTouchProtocol.CANCEL_JOBS
            MapTool.Move -> return
            else -> GameTouchProtocol.CLEAR_UNITS
        }
        // Draw/erase use the current desktop tool, so don't reset the toolbar when changing strokes.
        if (command != GameTouchProtocol.CLEAR_UNITS || state.selectingArea || state.selectedStaff > 0) {
            state.queuePlacement(command, 0, 0)
        }
        model.showMapTool(true, tool, state.mapTool == GameTouchProtocol.MAP_ROUTES)
    }

    private fun refreshMapTool() {
        val state = if (touchAdaptation && gameVisible && !clientOpen) worker.panState() else null
        val kind = state?.mapTool ?: 0
        val routes = kind == GameTouchProtocol.MAP_ROUTES
        val selectedStaff = state?.selectedStaff ?: 0
        val tool = when {
            kind == 0 -> null
            // Leave the size label and the floating confirmation row unobstructed.
            state?.hasPlacement(PLACE_PREVIEW) == true && state.selectingArea -> null
            kind == GameTouchProtocol.CANCEL_JOBS -> MapTool.CancelJobs
            selectedStaff > 0 -> MapTool.Move
            else -> model.state.value.mapTool?.takeIf { it == MapTool.Inspect || routes && it.usesPointer }
        }
        model.showMapTool(kind != 0, tool, routes, selectedStaff, state?.staffMultiselect == true)
    }

    private fun handleMenuAction(action: ControlAction) {
        when (action) {
            ControlAction.TouchTools -> model.showMenu(DesktopMenu.TouchTools)
            ControlAction.ToggleControls -> controlOverlay.toggleControlsHidden()
            ControlAction.Edit -> openToolPage(SteamPage.Controls)
            ControlAction.Gamepad -> openToolPage(SteamPage.Gamepad)
            ControlAction.Keyboard -> desktop.post(::toggleGameKeyboard)
            ControlAction.TogglePan -> settings.toggleDragPan()
            ControlAction.Resolution -> model.showMenu(DesktopMenu.Resolution)
            ControlAction.FrameRate -> model.showMenu(DesktopMenu.FrameRate)
            ControlAction.ToggleFullscreen -> settings.setFullscreen(!settings.state.value.fullscreen)
            ControlAction.ToggleFps -> {
                settings.setFpsVisible(!settings.state.value.showFps)
                refreshFeedback()
            }
        }
    }

    private fun handleStatusAction(action: StatusAction) {
        when (action) {
            StatusAction.OpenAccount -> open(DesktopMode.ACCOUNT)
            StatusAction.SwitchAccount -> worker.switchAccount()
            StatusAction.RetryLicense -> model.retryLicense()
            StatusAction.PlayOffline -> worker.playOffline()
            StatusAction.RetryConnection -> {
                worker.retryConnection()
                model.retryLicense()
            }
            StatusAction.RetryLaunch -> {
                model.retryLicense()
                open(DesktopMode.GAME)
            }
            StatusAction.ReturnHome -> returnToLauncher()
            StatusAction.KeepWaiting -> worker.keepWaiting()
            StatusAction.UseLocalSaves -> worker.useLocalSaves()
        }
    }

    private fun refreshFeedback() {
        val playing = gameVisible && resumed && model.isDesktop && !clientOpen
        feedback.update(overlay = playing && touchAdaptation, fps = playing && settings.state.value.showFps)
    }

    private fun openWorkshop(url: String) {
        if (closed || clientOpen || !gameVisible || returningToLauncher) return
        worker.openWorkshop(url)
        showDesktop(false, false, "workshop")
    }

    private fun closeClientPage() {
        activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(desktop.windowToken, 0)
        val resumeGame = worker.closeClient()
        refreshGameInput()
        if (resumeGame) model.setControls(false, false, false) else returnToLauncher()
    }

    private fun returnToLauncher() {
        if (closed || returningToLauncher) return
        worker.cancelPending()
        returningToLauncher = true
        onReturn()
    }

    override fun onUpdate(update: DesktopUpdate) = runOnUiThread {
        when (update) {
            is DesktopUpdate.RuntimeProgress -> model.preparingRuntime(gameRequested, update.percent)
            DesktopUpdate.Staging -> model.staging()
            DesktopUpdate.StartingSteam -> model.startingSteam()
            is DesktopUpdate.Connected -> input.sourceSize = Size(update.width, update.height)
            is DesktopUpdate.Screen -> {
                if (resumed && !returningToLauncher && update.route == worker.route) {
                    with(update.presentation) { showDesktop(visible, game, phase) }
                }
            }
            is DesktopUpdate.Avatar -> {
                contents.cancelTouches()
                input.cancelInput()
                controlOverlay.setAvatarMode(update.mode)
                refreshEscapeFeedback.run()
            }
            is DesktopUpdate.Workshop -> openWorkshop(update.url)
            is DesktopUpdate.Archive -> if (gameRequested && !clientOpen) model.preparingArchive(update.name)
            is DesktopUpdate.InstallProgress -> model.showInstallStatus(update.status)
            DesktopUpdate.GameFailed -> model.gameFailure()
            DesktopUpdate.ReturnHome -> if (!gameRequested && !clientOpen && !returningToLauncher) {
                if (resumed && model.isDesktop) returnToLauncher() else returnWhenResumed = true
            }
            DesktopUpdate.Stopped -> {
                runtimeFailed = true
                returnToLauncher()
            }
            is DesktopUpdate.Failed -> {
                runtimeFailed = true
                showDesktop(false, false, "")
                model.failed(gameRequested, update.clientDownload, update.serious)
            }
        }
    }

    override fun startGpu(socket: Path, record: (String) -> Unit) {
        gpuOutput.start(socket, object : SteamGpuOutput.Listener {
            override val frameRateLimit get() = this@SteamDesktopHost.frameRateLimit
            override fun frameSubmitted() = feedback.frameSubmitted()
            override fun onGpuEvent(event: String) = record(event)
            override fun displayingFrames(displaying: Boolean) {
                if (closed) return
                worker.gpuFrameVisible = displaying
                desktop.invalidate()
            }
        })
    }

    override fun stopGpu() = gpuOutput.close()

    private fun showDesktop(visible: Boolean, startingGame: Boolean, phase: String) {
        if (closed) return
        model.present(visible, startingGame, phase, worker.route.client)
        clientOutput.visibility = if (visible && !startingGame) View.VISIBLE else View.INVISIBLE
        desktop.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        desktop.invalidate()
        desktop.pointerIcon = if (gameVisible || (visible && (phase == "workshop" || phase == "account"))) {
            PointerIcon.getSystemIcon(activity, PointerIcon.TYPE_NULL)
        } else {
            null
        }
        refreshGameInput()
        refreshFeedback()
    }

    fun destroy() {
        if (closed) return
        pause()
        closed = true
        controlOverlay.removeCallbacks(refreshEscapeFeedback)
        worker.close()
        desktopJob?.cancel()
    }
}
