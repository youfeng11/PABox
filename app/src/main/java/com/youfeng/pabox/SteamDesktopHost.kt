package com.youfeng.pabox

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.system.ErrnoException
import android.text.InputType
import android.util.Log
import android.util.Size
import android.util.SparseIntArray
import android.view.GestureDetector
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PointerIcon
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.youfeng.pabox.data.settings.FrameRateLimit
import com.youfeng.pabox.gamepatch.GameTouchProtocol.CANCEL_DRAG
import com.youfeng.pabox.gamepatch.GameTouchProtocol.MENU_FLING
import com.youfeng.pabox.gamepatch.GameTouchProtocol.TOUCH_STOP
import com.youfeng.pabox.gamepatch.GameTouchProtocol.DRAG_BUILD
import com.youfeng.pabox.gamepatch.GameTouchProtocol.DRAG_CAMERA
import com.youfeng.pabox.gamepatch.GameTouchProtocol.DRAG_HELD
import com.youfeng.pabox.gamepatch.GameTouchProtocol.DRAG_ESCAPE
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_AREA_PREVIEW
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_AREA_REMOVAL
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_ARMED
import com.youfeng.pabox.gamepatch.GameTouchProtocol.HIDE_PREVIEW
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_CANCEL
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_CAN_CONFIRM
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_CONFIRM
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_PREVIEW
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_TAP
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_TOOLBAR
import com.youfeng.pabox.gamepatch.GameTouchProtocol.TOUCH_PAN_SUBPIXELS
import com.youfeng.pabox.gamepatch.GameTouchProtocol.TOUCH_ZOOM_LOG_UNITS
import com.youfeng.pabox.input.Binding
import com.youfeng.pabox.input.ClassicSteamTouchControls
import com.youfeng.pabox.input.EscapeContext
import com.youfeng.pabox.input.GameTouchLayout
import com.youfeng.pabox.input.GamepadHandler
import com.youfeng.pabox.input.InputControlsView
import com.youfeng.pabox.input.SteamTouchControls
import com.youfeng.pabox.steam.GameOutput
import com.youfeng.pabox.steam.SteamDesktopConfig
import com.youfeng.pabox.steam.SteamDesktopSession
import com.youfeng.pabox.steam.SteamPcmOutput
import com.youfeng.pabox.steam.SteamSessionRepository
import com.youfeng.pabox.steam.SteamX11Display
import com.youfeng.pabox.steam.X11FrameCapture
import com.youfeng.pabox.steam.account.SteamAccountState
import com.youfeng.pabox.steam.install.SteamGameInstallation
import com.youfeng.pabox.steam.install.SteamCloudSync
import com.youfeng.pabox.steam.install.SteamInstallProgress
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import com.youfeng.pabox.ui.controls.ControlsEditorViewModel
import com.youfeng.pabox.ui.controls.GamepadViewModel
import com.youfeng.pabox.ui.desktop.ControlAction
import com.youfeng.pabox.ui.desktop.DesktopCommand
import com.youfeng.pabox.ui.desktop.DesktopMenu
import com.youfeng.pabox.ui.desktop.MapTool
import com.youfeng.pabox.gamepatch.GameTouchProtocol
import com.youfeng.pabox.ui.desktop.StatusAction
import com.youfeng.pabox.ui.desktop.SteamDesktopUi
import com.youfeng.pabox.ui.desktop.SteamDesktopViewModel
import com.youfeng.pabox.ui.desktop.SteamPage
import com.youfeng.pabox.ui.launcher.DesktopDestination
import com.youfeng.pabox.ui.settings.SettingsViewModel
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.util.EnumMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

/** Activity-scoped owner of the native surfaces and Android input callbacks. */
internal class SteamDesktopHost(
    private val activity: AppCompatActivity,
    private val model: SteamDesktopViewModel,
    private val settings: SettingsViewModel,
    private val sessions: SteamSessionRepository,
    private val mapper: GamepadViewModel,
    private val editor: ControlsEditorViewModel,
    private val onReturn: () -> Unit,
) {
    private val window get() = activity.window
    private fun runOnUiThread(action: () -> Unit) = activity.runOnUiThread { if (!closed) action() }
    private lateinit var contents: GameTouchLayout
    fun canOpen(destination: DesktopDestination): Boolean {
        val session = runtimeSession ?: return false
        return !runtimeFailed && destination.mode.acceptsSession(session.usesSteam, model.account)
    }

    // A cancelled bootstrap must release the container lock before a local game can start.
    val preparingClient get() = mode == SteamDesktopSession.Mode.ACCOUNT && runtimeSession == null

    private val inputEvents = Executors.newSingleThreadExecutor()
    @Volatile private var input: SteamX11Display? = null
    @Volatile private var runtimeSession: SteamDesktopSession? = null
    @Volatile private var closed = false
    @Volatile private var activityStopped = false
    private lateinit var desktop: DesktopView
    private lateinit var workshopOutput: TextureView
    @Volatile private var workshopSurface: Surface? = null
    private var gpuOutput: SteamGpuOutput? = null
    @Volatile private var gpuFrameVisible = false
    private val clientOpen get() = model.route.client != null
    private val gameRequested get() = model.route.gameRequested
    private val desktopUi = SteamDesktopUi()
    private lateinit var controlOverlay: InputControlsView
    private lateinit var mode: SteamDesktopSession.Mode
    private val initialAccount = model.account
    @Volatile private var downloadServiceSession = 0L
    @Volatile private var observedPhase = ""
    private val refreshDesktopControls = AtomicBoolean(false)
    private val installConsent = AtomicBoolean(false)
    private var returningToLauncher = false
    private var returnWhenResumed = false
    private var runtimeFailed = false
    private lateinit var gamepad: GamepadHandler
    private val touchAdaptation get() = settings.state.value.touchAdaptation
    private val frameRateLimit get() = settings.state.value.frameRate
    private val inputUi = Handler(Looper.getMainLooper())
    private val holds = EnumMap<Binding, Int>(Binding::class.java)
    private val keyboardHolds = SparseIntArray()
    private var gameVisible = false
    @Volatile private var resumed = false
    @Volatile private var samplingFps = false
    private val gameFrames = AtomicInteger()
    private var lastFpsSample = 0L
    private val refreshFps = Runnable(::sampleFps)
    private val refreshEscapeFeedback = object : Runnable {
        override fun run() {
            controlOverlay.removeCallbacks(this)
            if (closed || !resumed || !gameVisible || clientOpen || !model.isDesktop ||
                !touchAdaptation || !controlOverlay.inEscapeMode) return
            controlOverlay.setEscapeFeedback(runtimeSession?.escapeState()?.escapeFeedback ?: 0L)
            controlOverlay.postOnAnimation(this)
        }
    }
    fun handleBack() {
        when {
            !model.isDesktop -> closeToolPage()
            clientOpen -> closeClientPage()
            gameVisible && touchAdaptation && model.state.value.mapTool != null -> chooseMapTool(null)
            gameVisible -> if (!touchAdaptation || !requestPlacement(GameTouchProtocol.EXIT_BUILD, PLACE_PREVIEW)) {
                tapBinding(Binding.KEY_ESCAPE, -1, -1)
            }
            else -> returnToLauncher()
        }
    }

    fun create(destination: DesktopDestination) {
        mode = destination.mode
        model.start(mode)
        installConsent.set(destination == DesktopDestination.Install)
        if (destination == DesktopDestination.Install) {
            downloadServiceSession = DownloadKeepAliveService.start(activity)
        }
        contents = GameTouchLayout(activity).apply {
            setBackgroundColor(activity.getColor(R.color.pabox_desktop_background))
            isMotionEventSplittingEnabled = true
        }
        desktop = DesktopView(activity).apply { visibility = View.INVISIBLE }
        if (File(activity.applicationInfo.nativeLibraryDir, "libpridroid_worker_egl_host.so").canExecute()) {
            gpuOutput = SteamGpuOutput(activity, { ready ->
                gpuFrameVisible = ready
                desktop.invalidate()
            }, ::recordGameFrame, { frameRateLimit }).also { contents.addView(it, fillParent()) }
        }
        workshopOutput = TextureView(activity).apply {
            visibility = View.INVISIBLE
            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                    workshopSurface = Surface(texture)
                }

                override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

                override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit

                override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                    val surface = workshopSurface
                    workshopSurface = null
                    surface?.release()
                    desktop.invalidate()
                    return true
                }
            }
        }
        contents.addView(workshopOutput, fillParent())
        contents.addView(desktop, fillParent())
        controlOverlay = InputControlsView(activity, 1f, SteamGameInstallation.DIRECTORY).apply {
            visibility = View.GONE
            setInputSink(object : InputControlsView.InputSink {
                override fun move(x: Int, y: Int) = movePointer(x, y)
                override fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int) {
                    val target = escapeActionTarget()
                    holdBinding(binding, pressed, target?.x ?: x, target?.y ?: y)
                }
                override fun tap(binding: Binding, x: Int, y: Int) {
                    val target = escapeActionTarget()
                    tapBinding(binding, target?.x ?: x, target?.y ?: y)
                }
                override fun toggleKeyboard() = toggleGameKeyboard()
                override fun confirmPlacement() {
                    if (touchAdaptation) requestPlacement(PLACE_CONFIRM, PLACE_CAN_CONFIRM)
                }
                override fun cancelPlacement() {
                    if (touchAdaptation) requestPlacement(PLACE_CANCEL, PLACE_PREVIEW)
                }
                override fun pickUpFloorItem() {
                    if (touchAdaptation && controlOverlay.inEscapeMode) runtimeSession?.escapeState()?.pickUpFloorItem()
                }
                override fun cycleEscapeTarget() {
                    if (touchAdaptation && controlOverlay.inEscapeMode) runtimeSession?.escapeState()?.cycleEscapeTarget()
                }
                override fun endEscapeFight() {
                    val state = runtimeSession?.escapeState() ?: return
                    if (!touchAdaptation || !controlOverlay.inEscapeMode ||
                        state.escapeFeedback.let(EscapeContext::decode)?.canEndFight != true) return
                    (controlOverlay.parent as? GameTouchLayout)?.cancelTouches()
                    desktop.cancelInput()
                    state.clearEscapeTarget()
                    controlOverlay.setEscapeFeedback(0L)
                    tapBinding(Binding.KEY_SPACE, -1, -1)
                }
            })
        }
        contents.addView(controlOverlay, fillParent())
        contents.routeControls(controlOverlay, desktop) {
            gameVisible && touchAdaptation && controlOverlay.inEscapeMode &&
                controlOverlay.visibility == View.VISIBLE && !controlOverlay.isEditMode()
        }
        gamepad = GamepadHandler(activity, controlOverlay)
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

    @androidx.compose.runtime.Composable
    fun Content() {
        desktopUi.Content(
            contents, ::toggleGameKeyboard, { model.showMenu(DesktopMenu.Controls) }, ::closeClientPage,
            model, settings, mapper, editor, ::handleStatusAction, ::handleMenuAction,
            onMapTool = ::chooseMapTool, onToolBack = ::closeToolPage, onControlsSaved = ::reloadControlLayout,
        )
    }

    fun open(destination: DesktopDestination) {
        val requested = destination.mode
        installConsent.set(destination == DesktopDestination.Install)
        returningToLauncher = false
        returnWhenResumed = false
        val newGame = requested.runsGame() && !gameRequested
        model.request(requested, observedPhase == "game")
        if (requested.runsGame()) {
            if (newGame && destination == DesktopDestination.Install) {
                downloadServiceSession = DownloadKeepAliveService.start(activity)
            }
            val running = observedPhase == "game"
            showDesktop(running && gameVisible, running, if (running) "game" else "preparing")
        } else {
            if (observedPhase == "account-required") DownloadKeepAliveService.stop(activity, downloadServiceSession)
            showDesktop(false, false, requireNotNull(model.route.client).phase)
        }
        refreshDesktopControls.set(true)
    }

    private fun fillParent() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
    )

    private fun launchDesktop(width: Int, height: Int) {
        val config = sessions.viewport(width, height)
        Thread({ runDesktop(config) }, "steam-desktop").start()
    }

    fun focusChanged() {
        refreshGameInput()
    }

    fun start() {
        activityStopped = false
        runtimeSession?.releasePreparedShutdown()
    }

    fun stop() {
        activityStopped = true
        runtimeSession?.prepareForShutdown()
    }

    fun resume() {
        resumed = true
        if (returnWhenResumed && model.isDesktop) {
            returnWhenResumed = false
            returnToLauncher()
            return
        }
        refreshDesktopControls.set(true)
        reloadControlLayout()
        refreshGameInput()
        refreshFpsDisplay()
    }

    fun pause() {
        resumed = false
        refreshGameInput()
        refreshFpsDisplay()
    }

    private fun reloadControlLayout() {
        if (closed || activity.isDestroyed) return
        controlOverlay.loadFromPrefsOrDefault()
        if (!controlOverlay.hasPlacementButton()) requestPlacement(HIDE_PREVIEW, PLACE_PREVIEW)
    }

    private fun openToolPage(page: SteamPage) {
        WindowCompat.getInsetsController(window, desktop).hide(WindowInsetsCompat.Type.ime())
        model.showPage(page)
        refreshGameInput()
        refreshFpsDisplay()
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
            refreshFpsDisplay()
        }
    }

    private fun refreshGameInput() {
        if (!::gamepad.isInitialized) return
        val nativePage = model.isDesktop
        if (!touchAdaptation || !gameVisible || clientOpen) runtimeSession?.escapeState()?.clearEscapeTarget()
        controlOverlay.visibility = if (nativePage && gameVisible) View.VISIBLE else View.GONE
        desktop.isFocusableInTouchMode = nativePage
        desktop.isFocusable = nativePage
        if (nativePage && resumed && gameVisible && activity.hasWindowFocus()) {
            desktop.requestFocus()
            gamepad.start()
        } else {
            gamepad.stop()
            desktop.cancelInput()
            controlOverlay.resetAll()
            inputUi.removeCallbacksAndMessages(null)
            for (binding in holds.keys) sendBinding(binding, false, -1, -1)
            holds.clear()
            for (index in 0 until keyboardHolds.size()) {
                val keysym = keyboardHolds.valueAt(index)
                submit { it.key(keysym, false) }
            }
            keyboardHolds.clear()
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
        val state = runtimeSession?.panState() ?: return
        if (state.mapTool == 0 || controlOverlay.inCharacterMode) return
        desktop.cancelInput()
        val command = when (tool) {
            MapTool.Select -> GameTouchProtocol.SELECT_UNITS
            MapTool.CancelJobs -> GameTouchProtocol.CANCEL_JOBS
            MapTool.Move -> return
            else -> GameTouchProtocol.CLEAR_UNITS
        }
        // Draw/erase use the current desktop tool, so don't reset the toolbar when changing strokes.
        if (command != GameTouchProtocol.CLEAR_UNITS || state.selectingArea || state.movableSelection) {
            state.queuePlacement(command, 0, 0)
        }
        model.showMapTool(true, tool, state.mapTool == GameTouchProtocol.MAP_ROUTES)
    }

    private fun refreshMapTool() {
        val state = if (touchAdaptation && gameVisible && !clientOpen) runtimeSession?.panState() else null
        val kind = state?.mapTool ?: 0
        val routes = kind == GameTouchProtocol.MAP_ROUTES
        val tool = when {
            kind == 0 -> null
            // Leave the size label and the floating confirmation row unobstructed.
            state?.hasPlacement(PLACE_PREVIEW) == true && state.selectingArea -> null
            kind == GameTouchProtocol.SELECT_UNITS -> MapTool.Select
            kind == GameTouchProtocol.CANCEL_JOBS -> MapTool.CancelJobs
            state?.movableSelection == true -> MapTool.Move
            else -> model.state.value.mapTool?.takeIf { it == MapTool.Inspect || routes && it.usesPointer }
        }
        model.showMapTool(kind != 0, tool, routes)
    }

    private fun handleMenuAction(action: ControlAction) {
        when (action) {
            ControlAction.TouchTools -> model.showMenu(DesktopMenu.TouchTools)
            ControlAction.ToggleControls -> controlOverlay.toggleControlsHidden()
            ControlAction.Edit -> openToolPage(SteamPage.Controls)
            ControlAction.Gamepad -> openToolPage(SteamPage.Gamepad)
            ControlAction.Keyboard -> desktop.post(::toggleGameKeyboard)
            ControlAction.TogglePan -> settings.toggleDragPan()
            ControlAction.Quality -> model.showMenu(DesktopMenu.Quality)
            ControlAction.FrameRate -> model.showMenu(DesktopMenu.FrameRate)
            ControlAction.ToggleFullscreen -> settings.setFullscreen(!settings.state.value.fullscreen)
            ControlAction.ToggleFps -> {
                settings.setFpsVisible(!settings.state.value.showFps)
                refreshFpsDisplay()
            }
        }
    }

    private fun handleStatusAction(action: StatusAction) {
        when (action) {
            StatusAction.OpenAccount -> {
                if (model.requests.awaitingLaunch) DownloadKeepAliveService.stop(activity, downloadServiceSession)
                open(DesktopDestination.Account)
            }
            StatusAction.SwitchAccount -> {
                if (model.requests.awaitingLaunch) DownloadKeepAliveService.stop(activity, downloadServiceSession)
                model.requests.switchAccount()
                refreshDesktopControls.set(true)
            }
            StatusAction.RetryLicense -> model.retryLicense()
            StatusAction.PlayOffline -> model.requests.playOffline()
            StatusAction.RetryConnection -> {
                model.requests.retryConnection()
                model.retryLicense()
            }
            StatusAction.RetryLaunch -> {
                model.retryLicense()
                open(DesktopDestination.Play)
            }
            StatusAction.ReturnHome -> returnToLauncher()
            StatusAction.KeepWaiting -> runtimeSession?.cloud?.keepWaiting()
            StatusAction.UseLocalSaves -> runtimeSession?.cloud?.continueWithLocalSaves()
        }
    }

    private fun refreshFpsDisplay() {
        val showFps = gameVisible && settings.state.value.showFps
        if (!showFps) model.setFps(null)
        val sample = showFps && resumed && model.isDesktop
        if (samplingFps == sample) return
        if (sample) {
            gameFrames.set(0)
            lastFpsSample = SystemClock.uptimeMillis()
            model.setFps(-1)
            samplingFps = true
            controlOverlay.postDelayed(refreshFps, FPS_SAMPLE_MILLIS)
        } else {
            samplingFps = false
            controlOverlay.removeCallbacks(refreshFps)
        }
    }

    private fun recordGameFrame() {
        if (samplingFps) gameFrames.incrementAndGet()
        if (::desktop.isInitialized) {
            desktop.refreshBuildArea()
            refreshMapTool()
        }
    }

    private fun sampleFps() {
        val now = SystemClock.uptimeMillis()
        val fps = Math.round(gameFrames.getAndSet(0) * 1000f / (now - lastFpsSample))
        lastFpsSample = now
        model.setFps(fps)
        controlOverlay.postDelayed(refreshFps, FPS_SAMPLE_MILLIS)
    }

    private fun openWorkshop(url: String) {
        if (closed || clientOpen || !gameVisible || returningToLauncher) return
        model.requests.workshopFromGame(url)
        showDesktop(false, false, "workshop")
    }

    private fun closeClientPage() {
        activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(desktop.windowToken, 0)
        val resumeGame = model.requests.closeClient()
        refreshGameInput()
        if (resumeGame) {
            model.setControls(false, false, false)
            refreshDesktopControls.set(true)
        } else {
            returnToLauncher()
        }
    }

    private fun returnToLauncher() {
        if (closed || returningToLauncher) return
        if (model.requests.awaitingLaunch || observedPhase == "account-required") {
            DownloadKeepAliveService.stop(activity, downloadServiceSession)
        }
        model.requests.cancelPending()
        returningToLauncher = true
        installConsent.set(false)
        onReturn()
    }

    private fun runDesktop(config: SteamDesktopConfig) {
        var audio: SteamPcmOutput? = null
        try {
            sessions.runSession(
                mode, config, initialAccount, cancelled = { closed },
                progress = { percent -> runOnUiThread { model.preparingRuntime(percent) } },
                staging = { runOnUiThread { model.staging() } },
                starting = { runOnUiThread {
                    if (runtimeSession?.usesSteam == true) model.startingSteam() else model.staging()
                } },
                attach = { session ->
                    runtimeSession = session
                    audio = prepareAudio(session)
                    startGpuOutput(session)
                },
                connected = { session, process -> captureDesktop(session, process, config) },
            )
            runOnUiThread {
                runtimeFailed = true
                returnToLauncher()
            }
        } catch (failure: Exception) {
            if (failure !is IOException && failure !is InterruptedException) throw failure
            if (!closed) {
                Log.w(TAG, "Unable to start Steam", failure)
                runOnUiThread {
                    runtimeFailed = true
                    showDesktop(false, false, "")
                    model.failed(clientDownload = failure is SteamRuntimeProvisioner.ClientDownloadFailure)
                }
            }
        } finally {
            DownloadKeepAliveService.stop(activity, downloadServiceSession)
            audio?.close()
            gpuOutput?.close()
            input = null
            runtimeSession = null
        }
    }

    private fun prepareAudio(session: SteamDesktopSession): SteamPcmOutput? = try {
        SteamPcmOutput.prepare(session.directory)
    } catch (failure: Exception) {
        if (failure !is IOException && failure !is ErrnoException && failure !is RuntimeException) throw failure
        Log.w(TAG, "Could not prepare Android game audio", failure)
        null
    }

    private fun captureDesktop(session: SteamDesktopSession, process: Process, config: SteamDesktopConfig) {
        if (activityStopped) session.prepareForShutdown()
        val socket = session.directory.resolve(".X11-unix/X73")
        while (!closed && process.isAlive && !Files.exists(socket)) Thread.sleep(100)
        if (!closed && process.isAlive) {
            SteamX11Display(socket.toString()).use { capture ->
                SteamX11Display(socket.toString()).use { controls ->
                    val frames = X11FrameCapture(
                        map = { capture.mapFramebuffer(session.directory.resolve("framebuffer/Xvfb_screen0")) },
                        watch = { SteamX11Display.watchFrames(socket.toString()) },
                        onFailure = { Log.w(TAG, "X11 capture fallback", it) },
                    )
                    frames.use {
                        controls.enableInput()
                        input = controls
                        runCaptureLoop(session, process, capture, frames, config)
                    }
                }
            }
        }
    }

    private fun startGpuOutput(session: SteamDesktopSession): String {
        val output = gpuOutput ?: return ""
        return try {
            val directGraphics = sessions.graphics()
            if (directGraphics.isEmpty()) return ""
            output.start(session.directory.resolve("gpu.sock"))
            directGraphics
        } catch (failure: IOException) {
            Log.w(TAG, "Could not prepare GPU frame output", failure)
            ""
        }
    }

    private fun runCaptureLoop(
        session: SteamDesktopSession, process: Process, capture: SteamX11Display, frames: X11FrameCapture,
        config: SteamDesktopConfig,
    ) {
        val (screenWidth, screenHeight) = config
        desktop.sourceSize = Size(capture.width, capture.height)
        val engine = session.directory.resolve("engine")
        var gameOutput = GameOutput.WAITING
        val steamUiScale = config.steamUiScale.toFloatOrNull() ?: 1f
        var visible = false
        var startingGame = false
        var hasShownGameWindow = false
        var lastPhase = ""
        var lastAdmissionPhase: String? = null
        var lastClient = false
        var lastCharacterMode = 0
        var lastCanConfirmPlacement = false
        var lastCanRotate = false
        var waitingForInstall = mode.runsGame() && !session.launchFilesReady
        var registrationComplete = false
        var lastInstallStatus: SteamInstallProgress.Status? = null
        var nextInstallProgressCheck = 0L
        var nextAgreementCheck = 0L
        var nextWindowCheck = 0L
        var nextSteamWindowCheck = 0L
        var steamBackgrounded = false
        var lastCapture = 0L
        var refresh = false

        while (!closed && process.isAlive) {
            val now = SystemClock.uptimeMillis()
            if (now >= nextWindowCheck) {
                val phase = session.phase()
                observedPhase = phase
                val account = if (session.usesSteam) model.account else SteamAccountState.SIGNED_OUT
                val checkInstall = waitingForInstall && phase == "install" && now >= nextInstallProgressCheck
                if (checkInstall) registrationComplete = session.isGameInstalled()
                val finishingInstall = waitingForInstall && phase == "install" && registrationComplete
                val checkCloud = (model.requests.awaitingLaunch && phase != "game" && account == SteamAccountState.READY) ||
                    finishingInstall
                val cloud = session.cloud?.takeIf { checkCloud }?.status() ?: SteamCloudSync.Status.IDLE
                when (val command = model.requests.observe(phase, account, cloud)) {
                    DesktopCommand.RecheckSteam -> model.retryLicense()
                    DesktopCommand.ReturnHome -> runOnUiThread {
                        if (!closed && !gameRequested && !clientOpen && !returningToLauncher) {
                            if (resumed && model.isDesktop) returnToLauncher() else returnWhenResumed = true
                        }
                    }
                    is DesktopCommand.Launch -> {
                        val offline = command.account == SteamAccountState.OFFLINE
                        val installed = session.prepareGameRequest(screenWidth, screenHeight, command.account)
                        // Login can finish after Play was tapped. Never infer consent from that earlier tap.
                        if (!installed && (offline || !installConsent.get())) {
                            model.requests.installationRequired(offline)
                            DownloadKeepAliveService.stop(activity, downloadServiceSession)
                            continue
                        }
                        if (installed) {
                            prepareGame(session)
                            DownloadKeepAliveService.stop(activity, downloadServiceSession)
                        }
                        waitingForInstall = !installed
                        registrationComplete = false
                        lastInstallStatus = null
                        nextInstallProgressCheck = 0
                        if (!closed && gameRequested && !clientOpen) session.openGame()
                    }
                    is DesktopCommand.Open -> session.openClient(command.destination, command.workshopUrl)
                    null -> Unit
                }
                if (session.usesSteam && phase == "game") {
                    session.consumeWorkshopRequest()?.let { url -> runOnUiThread { openWorkshop(url) } }
                }
                val route = model.route
                val workshop = route.client != null
                val admissionPhase = if (finishingInstall && cloud == SteamCloudSync.Status.STALLED)
                    "cloud-stalled" else route.admissionPhase(account)
                val blockedAccount = admissionPhase != null

                val game = !workshop && phase == "game"
                val adaptedGame = game && touchAdaptation
                val canConfirmPlacement = adaptedGame && session.placementState(PLACE_CAN_CONFIRM) != null
                if (canConfirmPlacement != lastCanConfirmPlacement) {
                    lastCanConfirmPlacement = canConfirmPlacement
                    runOnUiThread { controlOverlay.setPlacementConfirmVisible(canConfirmPlacement) }
                }
                val canRotate = adaptedGame && session.showsRotationButton()
                if (canRotate != lastCanRotate) {
                    lastCanRotate = canRotate
                    runOnUiThread { controlOverlay.setRotationVisible(canRotate) }
                }
                val inCharacterMode = if (adaptedGame) session.avatarMode() else 0
                if (inCharacterMode != lastCharacterMode) {
                    lastCharacterMode = inCharacterMode
                    runOnUiThread {
                        (controlOverlay.parent as? GameTouchLayout)?.cancelTouches()
                        desktop.cancelInput()
                        controlOverlay.setAvatarMode(inCharacterMode)
                        refreshEscapeFeedback.run()
                    }
                }
                val steamWindow = (workshop && (phase == "workshop" || phase == "account" || phase == "game")) ||
                    (waitingForInstall && phase == "install-confirm")
                val isResumed = resumed
                val ready = when {
                    !isResumed || blockedAccount -> false
                    steamWindow -> {
                        if (visible && lastPhase == phase && lastClient == workshop && now < nextSteamWindowCheck) true
                        else {
                            nextSteamWindowCheck = now + 1000L
                            capture.foregroundSteam(
                                prioritizeDialog = phase == "install-confirm", dialogTitles = session.installDialogTitles
                            )
                        }
                    }
                    game -> {
                        // SDL maps the input window before the direct renderer submits its first frame.
                        val direct = gpuFrameVisible
                        gameOutput = GameOutput.select(capture.foregroundGame(direct), direct, engine)
                        gameOutput != GameOutput.WAITING
                    }
                    else -> false
                }
                // Only scan X11 on a transition. Reopening the client must bypass the focus cache.
                val backgroundSteam = when (phase) {
                    "game" -> if (workshop) !isResumed else ready || !isResumed
                    "account", "workshop" -> !workshop || !isResumed
                    else -> false
                }
                if (session.usesSteam && backgroundSteam && !steamBackgrounded) {
                    capture.hideSteamDesktop()
                    nextSteamWindowCheck = 0L
                }
                steamBackgrounded = backgroundSteam
                if (ready && !workshop && phase == "install-confirm" && installConsent.get() && now >= nextAgreementCheck) {
                    nextAgreementCheck = now + 750
                    val agreement = session.pendingAgreementTitle()
                    val installer = session.installDialogTitle()
                    submit { display ->
                        if (resumed && !closed && observedPhase == "install-confirm" && installConsent.get()) {
                            if (agreement != null && display.acceptSteamAgreement(agreement, steamUiScale)) {
                                Log.i(TAG, "Confirmed Prison Architect agreement from the install request")
                            } else if (installer != null && display.acceptSteamInstall(installer, steamUiScale)) {
                                Log.i(TAG, "Confirmed Prison Architect installation from the install request")
                            }
                        }
                    }
                }
                if (phase == "game") installConsent.set(false)
                if (phase != lastPhase && (phase == "account-required" || phase == "game-failed" ||
                    phase == "steam-init-failed")) {
                    DownloadKeepAliveService.stop(activity, downloadServiceSession)
                }
                if (phase != "game") hasShownGameWindow = false
                else if (game && ready && !hasShownGameWindow) {
                    hasShownGameWindow = true
                    if (!session.usesSteam) {
                        try {
                            session.directory.resolve("game-window-shown").toFile().createNewFile()
                        } catch (failure: IOException) {
                            Log.w(TAG, "Cannot record local game startup", failure)
                        }
                    }
                }
                // Xvfb includes its cursor in the mapped framebuffer.
                capture.setCursorHidden(ready && workshop && steamWindow && phase != "install-confirm")
                if (refreshDesktopControls.getAndSet(false) || visible != ready || game != startingGame ||
                    workshop != lastClient || phase != lastPhase || admissionPhase != lastAdmissionPhase
                ) {
                    visible = ready
                    startingGame = game
                    lastClient = workshop
                    lastPhase = phase
                    lastAdmissionPhase = admissionPhase
                    val displayPhase = route.displayPhase(
                        phase, admissionPhase, waitingForInstall, isResumed && game && !ready && hasShownGameWindow
                    )
                    runOnUiThread {
                        if (resumed && !returningToLauncher && route == model.route) {
                            showDesktop(ready, game, if (!session.usesSteam && displayPhase.isEmpty()) "preparing" else displayPhase)
                        }
                    }
                }

                if (checkInstall && cloud != SteamCloudSync.Status.STALLED) {
                    nextInstallProgressCheck = now + 1000
                    val installStatus = when {
                        !finishingInstall -> session.installationStatus()
                        cloud == SteamCloudSync.Status.DOWNLOADING -> SteamInstallProgress.Status(
                            SteamInstallProgress.Phase.SYNCING_SAVES, -1
                        )
                        resumed -> {
                            runOnUiThread { showDesktop(false, false, "preparing") }
                            prepareGame(session)
                            waitingForInstall = false
                            DownloadKeepAliveService.stop(activity, downloadServiceSession)
                            nextWindowCheck = 0
                            continue
                        }
                        else -> SteamInstallProgress.Status(SteamInstallProgress.Phase.FINISHING, -1)
                    }
                    if (installStatus != lastInstallStatus) {
                        lastInstallStatus = installStatus
                        runOnUiThread { if (!closed) model.showInstallStatus(installStatus) }
                    }
                }
                nextWindowCheck = now + WINDOW_CHECK_MILLIS
                refresh = true
            }

            if (!visible || !resumed || (startingGame && gameOutput == GameOutput.GPU)) {
                frames.pause()
                Thread.sleep(WINDOW_CHECK_MILLIS)
                lastCapture = 0
                continue
            }

            val mapped = frames.acquire()
            val wait = if (refresh) 0 else maxOf(0L, nextWindowCheck - now).toInt()
            if (mapped != null && !frames.awaitDamage(wait) && !refresh) continue
            refresh = false
            val captureLimit = if (startingGame) frameRateLimit else FrameRateLimit.DEFAULT
            lastCapture = captureLimit.awaitNextFrame(lastCapture)
            val workshopFrame = lastClient && (lastPhase == "workshop" || lastPhase == "account" || lastPhase == "game")
            if (mapped == null || !desktop.updateMapped(
                    mapped.pixels, mapped.snapshot, capture.width, capture.height, startingGame, workshopFrame,
                )
            ) {
                if (mapped != null) frames.useImageRequests()
                capture.captureFrame()?.let { desktop.update(it, capture.width, capture.height, startingGame) }
            }
        }
    }

    private fun prepareGame(session: SteamDesktopSession) {
        session.prepareGame { archive ->
            runOnUiThread {
                if (!closed) model.preparingArchive(archive)
            }
        }
    }

    private fun showDesktop(visible: Boolean, startingGame: Boolean, phase: String) {
        if (closed) return
        model.present(visible, startingGame, phase)
        workshopOutput.visibility = if (visible && (phase == "workshop" || phase == "account")) View.VISIBLE else View.INVISIBLE
        desktop.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        desktop.invalidate()
        gameVisible = visible && startingGame
        desktop.pointerIcon = if (gameVisible || (visible && (phase == "workshop" || phase == "account"))) {
            PointerIcon.getSystemIcon(activity, PointerIcon.TYPE_NULL)
        } else {
            null
        }
        refreshGameInput()
        refreshFpsDisplay()
    }

    private fun submit(event: (SteamX11Display) -> Unit) {
        if (input == null || closed) return
        inputEvents.execute {
            val output = input ?: return@execute
            try {
                event(output)
            } catch (_: IOException) {
                Log.d(TAG, "Input connection closed")
            }
        }
    }

    private fun escapeActionTarget(): EscapeContext? =
        if (touchAdaptation && controlOverlay.inEscapeMode)
            runtimeSession?.escapeState()?.escapeFeedback?.let(EscapeContext::decode)?.takeIf { it.hasPoint }
        else null

    private fun movePointer(x: Int, y: Int) = submit { it.pointer(0, 0, x, y) }

    private fun holdBinding(binding: Binding, pressed: Boolean, x: Int, y: Int) {
        if (pressed && binding == Binding.KEY_ESCAPE && controlOverlay.inCharacterMode) {
            runtimeSession?.escapeState()?.clearEscapeTarget()
            controlOverlay.setEscapeFeedback(0L)
            controlOverlay.resetAll()
        }
        if (binding.kind == Binding.Kind.SCROLL) {
            if (pressed) submit { it.scroll(binding.code, x, y) }
            return
        }
        if (binding.kind != Binding.Kind.KEY && binding.kind != Binding.Kind.MOUSE) return
        val held = holds[binding] ?: 0
        when {
            pressed -> {
                holds[binding] = held + 1
                if (held == 0) sendBinding(binding, true, x, y)
            }
            held == 1 -> {
                holds.remove(binding)
                sendBinding(binding, false, x, y)
            }
            held > 1 -> holds[binding] = held - 1
        }
    }

    private fun requestPlacement(command: Int, requiredState: Int, x: Int = 0, y: Int = 0): Boolean {
        val state = runtimeSession?.placementState(requiredState) ?: return false
        state.queuePlacement(command, x, y)
        desktop.postDelayed({
            if (!closed) {
                controlOverlay.setPlacementConfirmVisible(
                    gameVisible && runtimeSession?.placementState(PLACE_CAN_CONFIRM) != null
                )
            }
        }, 40)
        return true
    }

    private fun tapBinding(binding: Binding, x: Int, y: Int) {
        holdBinding(binding, true, x, y)
        if (binding.kind == Binding.Kind.KEY || binding.kind == Binding.Kind.MOUSE) {
            inputUi.postDelayed({ holdBinding(binding, false, -1, -1) }, 50)
        }
    }

    private fun sendBinding(binding: Binding, pressed: Boolean, x: Int, y: Int) {
        if (binding.kind == Binding.Kind.MOUSE) {
            submit { output ->
                if (x >= 0 && y >= 0) output.pointer(if (pressed) 4 else 5, binding.code, x, y)
                else output.button(binding.code, pressed)
            }
        } else {
            val keysym = bindingKeysym(binding)
            submit { it.key(keysym, pressed) }
        }
    }

    private fun bindingKeysym(binding: Binding): Int = when (binding) {
        Binding.KEY_UP -> 0xff52
        Binding.KEY_DOWN -> 0xff54
        Binding.KEY_LEFT -> 0xff51
        Binding.KEY_RIGHT -> 0xff53
        Binding.KEY_ESCAPE -> 0xff1b
        Binding.KEY_ENTER -> 0xff0d
        Binding.KEY_TAB -> 0xff09
        Binding.KEY_BACKSPACE -> 0xff08
        Binding.KEY_DELETE -> 0xffff
        Binding.KEY_LSHIFT -> 0xffe1
        else -> if (binding.code in Binding.KEY_F1.code..Binding.KEY_F12.code) {
            0xffbe + binding.code - Binding.KEY_F1.code
        } else binding.keycode
    }

    fun destroy() {
        if (closed) return
        pause()
        closed = true
        controlOverlay.removeCallbacks(refreshFps)
        controlOverlay.removeCallbacks(refreshEscapeFeedback)
        DownloadKeepAliveService.stop(activity, downloadServiceSession)
        input = null
        runtimeSession?.close()
        inputEvents.shutdownNow()
    }

    private inner class DesktopView(context: Context) : View(context) {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val bounds = RectF()
        private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        @Volatile private var lastPreview = 0L
        @Volatile private var previewFlags = 0
        @Volatile private var areaBounds = 0L
        @Volatile private var areaSize = 0
        @Volatile private var areaRemoval = false
        private val workshopTransform = Matrix()
        @Volatile private var presentedWorkshopSurface: Surface? = null
        private var failedWorkshopSurface: Surface? = null
        // Input and overlays use X11 geometry even when no desktop pixels are captured.
        @Volatile var sourceSize: Size? = null
        private var frame: Bitmap? = null
        private var hasMappedFrame = false
        private var frameForGame = false
        private var workshopScroll = 0f
        private var mouseButtons = 0
        private val scrollStep = 24 * resources.displayMetrics.density
        private val workshopTouch = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(event: MotionEvent): Boolean {
                workshopScroll = 0f
                return true
            }

            override fun onSingleTapUp(event: MotionEvent): Boolean {
                tapBinding(Binding.MOUSE_LEFT, gameX(event.x), gameY(event.y))
                return performClick()
            }

            override fun onScroll(start: MotionEvent?, end: MotionEvent, dx: Float, dy: Float): Boolean {
                workshopScroll += dy
                val steps = (workshopScroll / scrollStep).toInt()
                if (steps != 0) {
                    scrollAt(-steps, end.x, end.y)
                    workshopScroll -= steps * scrollStep
                }
                return true
            }
        }).apply { setIsLongpressEnabled(false) }

        private val touchActions = object : SteamTouchControls.Actions {
            override fun canSelectTargets(): Boolean =
                controlOverlay.inEscapeMode && runtimeSession?.escapeState() != null
            private fun targetRadius(): Int =
                (gameX(bounds.left + 24 * resources.displayMetrics.density) - gameX(bounds.left)).coerceIn(1, 255)
            override fun selectTarget(x: Float, y: Float, context: Boolean): Boolean {
                if (!controlOverlay.inEscapeMode) return false
                val state = runtimeSession?.escapeState() ?: return false
                state.queueEscapeTarget(gameX(x), gameY(y), targetRadius(), context)
                return true
            }
            override fun dragTarget(gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float) {
                queueGameDrag(gesture, x, y, endX, endY, dx, dy, DRAG_ESCAPE or (targetRadius() shl 8))
            }
            override fun inCharacterMode(): Boolean = controlOverlay.inCharacterMode
            override fun canPanDirectly(): Boolean = runtimeSession?.panState() != null
            override fun placementActive(): Boolean =
                controlOverlay.hasPlacementButton() && runtimeSession?.placementState(PLACE_ARMED) != null

            override fun drag(gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float, held: Boolean) {
                val flags = when {
                    !controlOverlay.hasPlacementButton() -> 0
                    held || runtimeSession?.panState()?.selectingArea == true &&
                        runtimeSession?.placementState(PLACE_PREVIEW) == null -> DRAG_BUILD or DRAG_HELD
                    else -> DRAG_BUILD
                }
                queueGameDrag(gesture, x, y, endX, endY, dx, dy, flags)
            }

            override fun pan(dx: Float, dy: Float) = queueGameDrag(0, 0f, 0f, 0f, 0f, dx, dy, DRAG_CAMERA)

            override fun hold(binding: Binding, pressed: Boolean, x: Float, y: Float) =
                holdBinding(binding, pressed, gameX(x), gameY(y))

            override fun tap(binding: Binding, x: Float, y: Float) {
                if (controlOverlay.inEscapeMode) controlOverlay.moveCursorTo(x, y, showCursor = false)
                val tapX = gameX(x)
                val tapY = gameY(y)
                if (strokeButton() != null || !touchAdaptation || binding != Binding.MOUSE_LEFT ||
                    (!controlOverlay.hasPlacementButton() && runtimeSession?.panState()?.movableSelection != true) ||
                    !requestPlacement(PLACE_TAP, PLACE_TOOLBAR, tapX, tapY)
                ) {
                    tapBinding(binding, tapX, tapY)
                }
            }
            override fun move(x: Float, y: Float) = controlOverlay.moveCursorTo(x, y, showCursor = false)
            override fun zoom(scale: Float, x: Float, y: Float): Boolean {
                val state = runtimeSession?.zoomState() ?: return false
                val logScale = (ln(scale) * TOUCH_ZOOM_LOG_UNITS).roundToInt()
                if (logScale != 0) state.queueZoom(logScale, gameX(x), gameY(y))
                return true
            }

            override fun scroll(steps: Int, x: Float, y: Float) = scrollAt(steps, x, y)
            override fun openTouchTools() {
                if (model.state.value.mapAvailable) model.showMenu(DesktopMenu.TouchTools)
            }
            override fun strokeButton(): Binding? = when (model.state.value.mapTool) {
                MapTool.Draw -> Binding.MOUSE_LEFT
                MapTool.Erase -> Binding.MOUSE_RIGHT
                else -> null
            }
            override fun inspecting() = model.state.value.mapTool == MapTool.Inspect
            override fun buildHoldReady() = controlOverlay.maybeHaptic()
            override fun stopScroll() {
                runtimeSession?.panState()?.queueDrag(0, 0, 0, 0, 0, 0, 0, TOUCH_STOP)
            }
            override fun cancelDrag(gesture: Int) {
                runtimeSession?.panState()?.queueDrag(gesture, 0, 0, 0, 0, 0, 0, CANCEL_DRAG)
            }
            override fun flingMenu(gesture: Int, x: Float, y: Float, velocity: Float) =
                queueGameDrag(gesture, x, y, x, y, 0f, velocity, MENU_FLING)
            override fun confirmRightClick() = controlOverlay.maybeHaptic()
        }
        private val touchControls = SteamTouchControls(this, touchActions)
        private val classicTouchControls = ClassicSteamTouchControls(this, touchActions) { settings.state.value.dragPan }

        init {
            isFocusable = true
            isFocusableInTouchMode = true
        }

        fun cancelInput() {
            touchControls.cancel()
            classicTouchControls.cancel()
            for (index in MOUSE_MASKS.indices) {
                if (mouseButtons and MOUSE_MASKS[index] != 0) {
                    holdBinding(MOUSE_BINDINGS[index], false, -1, -1)
                }
            }
            mouseButtons = 0
        }

        fun updateMapped(
            pixels: ByteBuffer, snapshot: ByteBuffer, width: Int, height: Int, game: Boolean, workshop: Boolean,
        ): Boolean {
            val surface = if (workshop) workshopSurface else null
            if (surface != null && surface !== failedWorkshopSurface) {
                val alreadyPresented = surface === presentedWorkshopSurface
                val result = presentMappedX11Frame(surface, pixels, snapshot, width, height, alreadyPresented)
                if (result >= 0) {
                    if (!alreadyPresented) {
                        hasMappedFrame = false
                        presentedWorkshopSurface = surface
                        postInvalidateOnAnimation()
                    }
                    return true
                }
                failedWorkshopSurface = surface
            }
            if (presentedWorkshopSurface != null) {
                presentedWorkshopSurface = null
                postInvalidateOnAnimation()
            }
            val result = synchronized(this) {
                val target = frame ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { frame = it }
                val copied = copyMappedX11Frame(target, pixels, snapshot, hasMappedFrame && frameForGame == game)
                if (copied > 0) {
                    hasMappedFrame = true
                    frameForGame = game
                }
                copied
            }
            if (result > 0) frameUpdated()
            return result >= 0
        }

        fun update(pixels: ByteArray, width: Int, height: Int, game: Boolean) {
            synchronized(this) {
                val target = frame ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { frame = it }
                if (!copyX11Frame(target, pixels)) throw IOException("Could not draw the X11 frame")
                frameForGame = game
            }
            frameUpdated()
        }

        private fun frameUpdated() {
            if (!gpuFrameVisible) recordGameFrame()
            postInvalidate()
        }

        @Synchronized
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (gameVisible && gpuFrameVisible) model.gameShown()
            val current = sourceSize ?: return
            val scale = minOf(width.toFloat() / current.width, height.toFloat() / current.height)
            var frameWidth = current.width * scale
            var frameHeight = current.height * scale
            // The GPU surface fills its viewport even when the cutout setting changes mid-game.
            // Match its bounds for input and placement previews. X11 only needs rounding correction.
            val fillSurface = gameVisible && gpuFrameVisible
            if (fillSurface || width - frameWidth <= 2f) frameWidth = width.toFloat()
            if (fillSurface || height - frameHeight <= 2f) frameHeight = height.toFloat()
            val x = (width - frameWidth) / 2f
            val y = (height - frameHeight) / 2f
            if (bounds.left != x || bounds.top != y || bounds.right != x + frameWidth ||
                bounds.bottom != y + frameHeight
            ) {
                bounds.set(x, y, x + frameWidth, y + frameHeight)
                workshopTransform.setScale(frameWidth / width, frameHeight / height)
                workshopTransform.postTranslate(x, y)
                workshopOutput.setTransform(workshopTransform)
                controlOverlay.setGameRect(
                    Math.round(x), Math.round(y), Math.round(frameWidth), Math.round(frameHeight),
                    current.width, current.height
                )
            }
            val workshopPresented = clientOpen &&
                presentedWorkshopSurface?.let { it === workshopSurface } == true
            if ((!gameVisible || !gpuFrameVisible) && !workshopPresented && frameForGame == gameVisible) {
                frame?.let {
                    canvas.drawBitmap(it, null, bounds, paint)
                    if (gameVisible) model.gameShown()
                }
            }
            val preview = areaBounds
            if (gameVisible && touchAdaptation && preview != 0L) {
                drawBuildArea(canvas, current.width, current.height, preview)
            }
        }

        fun refreshBuildArea() {
            val preview = if (touchAdaptation) runtimeSession?.placementState(PLACE_PREVIEW) else null
            val bounds = preview?.areaBounds ?: 0L
            val confirm = preview?.hasPlacement(PLACE_CAN_CONFIRM) == true
            val rotate = preview?.showsRotationButton() == true
            val flags = (if (confirm) 1 else 0) or (if (rotate) 2 else 0)
            if (lastPreview != bounds || previewFlags != flags) {
                lastPreview = bounds
                previewFlags = flags
                runOnUiThread { controlOverlay.setBuildPreview(bounds, confirm, rotate) }
            }
            val state = preview?.takeIf { it.hasPlacement(PLACE_AREA_PREVIEW) }
            val packed = if (state == null) 0L else bounds
            val size = state?.areaSize ?: 0
            val removal = state?.hasPlacement(PLACE_AREA_REMOVAL) == true
            if (packed == areaBounds && size == areaSize && removal == areaRemoval) return
            areaSize = size
            areaRemoval = removal
            areaBounds = packed
            postInvalidateOnAnimation()
        }

        private fun drawBuildArea(canvas: Canvas, gameWidth: Int, gameHeight: Int, packed: Long) {
            val sx = bounds.width() / gameWidth
            val sy = bounds.height() / gameHeight
            val left = bounds.left + (packed shr 48).toShort() * sx
            val top = bounds.top + (packed shr 32).toShort() * sy
            val right = bounds.left + (packed shr 16).toShort() * sx
            val bottom = bounds.top + packed.toShort() * sy
            if (right <= bounds.left || left >= bounds.right || bottom <= bounds.top || top >= bounds.bottom) return

            val density = resources.displayMetrics.density
            val saved = canvas.save()
            canvas.clipRect(bounds)
            areaPaint.style = Paint.Style.FILL
            areaPaint.color = if (areaRemoval) 0x44ff725d else 0x3357baff
            canvas.drawRect(left, top, right, bottom, areaPaint)
            areaPaint.style = Paint.Style.STROKE
            areaPaint.strokeWidth = 2 * density
            areaPaint.color = if (areaRemoval) 0xffff957c.toInt() else 0xff80ccff.toInt()
            canvas.drawRect(left, top, right, bottom, areaPaint)
            areaPaint.style = Paint.Style.FILL
            val handle = 4 * density
            canvas.drawCircle(left, top, handle, areaPaint)
            canvas.drawCircle(right, top, handle, areaPaint)
            canvas.drawCircle(right, bottom, handle, areaPaint)
            canvas.drawCircle(left, bottom, handle, areaPaint)
            if (right - left > 64 * density && bottom - top > 64 * density) {
                val midX = (left + right) / 2
                val midY = (top + bottom) / 2
                canvas.drawCircle(left, midY, handle, areaPaint)
                canvas.drawCircle(right, midY, handle, areaPaint)
                canvas.drawCircle(midX, top, handle, areaPaint)
                canvas.drawCircle(midX, bottom, handle, areaPaint)
            }

            val size = areaSize
            if (size != 0) {
                val label = "${size ushr 16} × ${size and 0xffff}"
                areaPaint.textSize = 14 * density
                val half = areaPaint.measureText(label) / 2 + 6 * density
                val labelX = ((left + right) / 2).coerceIn(bounds.left + half, maxOf(bounds.left + half, bounds.right - half))
                val labelY = (top - 8 * density).coerceIn(
                    bounds.top + 22 * density, maxOf(bounds.top + 22 * density, bounds.bottom - 4 * density)
                )
                areaPaint.color = 0xe21b222c.toInt()
                canvas.drawRoundRect(
                    labelX - half, labelY - 16 * density, labelX + half, labelY + 4 * density,
                    5 * density, 5 * density, areaPaint,
                )
                areaPaint.color = 0xffffffff.toInt()
                canvas.drawText(label, labelX, labelY, areaPaint)
            }
            canvas.restoreToCount(saved)
        }

        @Synchronized
        private fun gameX(x: Float): Int {
            val current = sourceSize ?: return 0
            if (bounds.isEmpty) return 0
            return ((x - bounds.left) * current.width / bounds.width()).toInt().coerceIn(0, current.width - 1)
        }

        @Synchronized
        private fun gameY(y: Float): Int {
            val current = sourceSize ?: return 0
            if (bounds.isEmpty) return 0
            return ((y - bounds.top) * current.height / bounds.height()).toInt().coerceIn(0, current.height - 1)
        }

        @Synchronized
        private fun queueGameDrag(
            gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float, flags: Int,
        ) {
            val state = runtimeSession?.panState() ?: return
            val current = sourceSize ?: return
            if (bounds.isEmpty) return
            val horizontal = (dx * current.width / bounds.width() * TOUCH_PAN_SUBPIXELS).roundToInt()
            val vertical = (dy * current.height / bounds.height() * TOUCH_PAN_SUBPIXELS).roundToInt()
            if (horizontal != 0 || vertical != 0) {
                state.queueDrag(gesture, gameX(x), gameY(y), gameX(endX), gameY(endY), horizontal, vertical, flags)
            }
        }

        private fun scrollAt(steps: Int, x: Float, y: Float) {
            val gameX = gameX(x)
            val gameY = gameY(y)
            submit { it.scroll(steps, gameX, gameY) }
        }

        private fun updateMouse(event: MotionEvent) {
            runtimeSession?.escapeState()?.clearEscapeTarget()
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_HOVER_EXIT) return
            val cancelled = action == MotionEvent.ACTION_CANCEL
            val x = gameX(event.x)
            val y = gameY(event.y)
            val buttons = if (cancelled) 0 else event.buttonState
            val changed = mouseButtons xor buttons
            if (!cancelled) {
                if (gameVisible) controlOverlay.moveCursorTo(event.x, event.y) else movePointer(x, y)
            }
            for (index in MOUSE_MASKS.indices) {
                val mask = MOUSE_MASKS[index]
                if (changed and mask != 0) holdBinding(MOUSE_BINDINGS[index], buttons and mask != 0, x, y)
            }
            mouseButtons = buttons
        }

        override fun onGenericMotionEvent(event: MotionEvent): Boolean {
            if (!model.isDesktop || !event.isFromSource(InputDevice.SOURCE_MOUSE)) {
                return super.onGenericMotionEvent(event)
            }
            updateMouse(event)
            if (event.actionMasked == MotionEvent.ACTION_SCROLL) {
                val wheel = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
                if (wheel != 0f) {
                    val steps = Math.copySign(maxOf(1, Math.round(abs(wheel))).toFloat(), wheel).toInt()
                    scrollAt(steps, event.x, event.y)
                }
            }
            return true
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!model.isDesktop) return false
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_DOWN) requestFocus()
            if (event.isFromSource(InputDevice.SOURCE_MOUSE)) {
                updateMouse(event)
                return true
            }
            synchronized(this) { if (sourceSize == null || bounds.isEmpty) return false }
            if (gameVisible) {
                val beginsTouch = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN
                val directTouch = event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) ||
                    event.isFromSource(InputDevice.SOURCE_STYLUS)
                if (beginsTouch && directTouch) controlOverlay.hideCursor()
                return if (touchAdaptation) touchControls.onTouch(event) else classicTouchControls.onTouch(event)
            }
            if (clientOpen) return workshopTouch.onTouchEvent(event)
            val x = gameX(event.x)
            val y = gameY(event.y)
            val buttonAction = when (action) {
                MotionEvent.ACTION_DOWN -> 4
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 5
                else -> 0
            }
            if (action == MotionEvent.ACTION_MOVE || buttonAction != 0) {
                submit { it.pointer(buttonAction, 1, x, y) }
            }
            if (action == MotionEvent.ACTION_UP) performClick()
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }

        override fun onCheckIsTextEditor(): Boolean = true

        override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
            outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            outAttrs.imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            return object : BaseInputConnection(this, false) {
                override fun commitText(text: CharSequence, cursor: Int): Boolean {
                    val characters = text.toString().codePoints().toArray()
                    submit { it.type(characters) }
                    return true
                }

                override fun deleteSurroundingText(before: Int, after: Int): Boolean {
                    val keys = IntArray(minOf(255, before)) { 0xff08 }
                    submit { it.type(keys) }
                    return true
                }

                override fun performEditorAction(actionCode: Int): Boolean {
                    submit { it.type(intArrayOf(0xff0d)) }
                    return true
                }
            }
        }

        private fun getKeysym(code: Int, event: KeyEvent, physical: Boolean): Int {
            if (code in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12) return 0xffbe + code - KeyEvent.KEYCODE_F1
            return when (code) {
                KeyEvent.KEYCODE_DEL -> 0xff08
                KeyEvent.KEYCODE_FORWARD_DEL -> 0xffff
                KeyEvent.KEYCODE_ENTER -> 0xff0d
                KeyEvent.KEYCODE_TAB -> 0xff09
                KeyEvent.KEYCODE_ESCAPE -> 0xff1b
                KeyEvent.KEYCODE_DPAD_LEFT -> 0xff51
                KeyEvent.KEYCODE_DPAD_UP -> 0xff52
                KeyEvent.KEYCODE_DPAD_RIGHT -> 0xff53
                KeyEvent.KEYCODE_DPAD_DOWN -> 0xff54
                KeyEvent.KEYCODE_SHIFT_LEFT -> if (physical) 0xffe1 else 0
                KeyEvent.KEYCODE_SHIFT_RIGHT -> if (physical) 0xffe2 else 0
                KeyEvent.KEYCODE_CTRL_LEFT -> if (physical) 0xffe3 else 0
                KeyEvent.KEYCODE_CTRL_RIGHT -> if (physical) 0xffe4 else 0
                KeyEvent.KEYCODE_ALT_LEFT -> if (physical) 0xffe9 else 0
                KeyEvent.KEYCODE_ALT_RIGHT -> if (physical) 0xffea else 0
                else -> if (physical) event.getUnicodeChar(0) else event.unicodeChar
            }
        }

        override fun onKeyDown(code: Int, event: KeyEvent): Boolean {
            if (!model.isDesktop) return super.onKeyDown(code, event)
            val physical = event.flags and KeyEvent.FLAG_SOFT_KEYBOARD == 0 &&
                event.deviceId != KeyCharacterMap.VIRTUAL_KEYBOARD
            val keysym = getKeysym(code, event, physical)
            if (keysym == 0) return super.onKeyDown(code, event)
            if (physical) {
                if (keyboardHolds.indexOfKey(code) < 0) {
                    keyboardHolds.put(code, keysym)
                    submit { it.key(keysym, true) }
                }
            } else {
                submit { it.type(intArrayOf(keysym)) }
            }
            return true
        }

        override fun onKeyUp(code: Int, event: KeyEvent): Boolean {
            if (!model.isDesktop) return super.onKeyUp(code, event)
            val keysym = keyboardHolds[code]
            if (keysym == 0) return super.onKeyUp(code, event)
            keyboardHolds.delete(code)
            submit { it.key(keysym, false) }
            return true
        }
    }

    companion object {
        private const val TAG = "SteamDesktop"
        private const val FPS_SAMPLE_MILLIS = 1000L
        private const val WINDOW_CHECK_MILLIS = 250L
        private val MOUSE_MASKS = intArrayOf(
            MotionEvent.BUTTON_PRIMARY, MotionEvent.BUTTON_TERTIARY, MotionEvent.BUTTON_SECONDARY
        )
        private val MOUSE_BINDINGS = arrayOf(Binding.MOUSE_LEFT, Binding.MOUSE_MIDDLE, Binding.MOUSE_RIGHT)

        init {
            System.loadLibrary("pridroid_steam_frame")
        }

        @JvmStatic
        private external fun copyX11Frame(bitmap: Bitmap, pixels: ByteArray): Boolean

        @JvmStatic
        private external fun presentMappedX11Frame(
            surface: Surface, pixels: ByteBuffer, snapshot: ByteBuffer, width: Int, height: Int, hasPreviousFrame: Boolean,
        ): Int

        @JvmStatic
        private external fun copyMappedX11Frame(
            bitmap: Bitmap, pixels: ByteBuffer, snapshot: ByteBuffer, hasPreviousFrame: Boolean
        ): Int
    }
}
