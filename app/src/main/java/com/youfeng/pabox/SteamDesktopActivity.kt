package com.youfeng.pabox

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.system.ErrnoException
import android.text.InputType
import android.util.Log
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
import android.view.WindowManager
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.youfeng.pabox.gamepatch.GameTouchProtocol.DRAG_BUILD
import com.youfeng.pabox.gamepatch.GameTouchProtocol.DRAG_CAMERA
import com.youfeng.pabox.gamepatch.GameTouchProtocol.DRAG_ESCAPE
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_AREA_PREVIEW
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_AREA_REMOVAL
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_ARMED
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_CAN_CONFIRM
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_CANCEL
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_CONFIRM
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_PREVIEW
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_TAP
import com.youfeng.pabox.gamepatch.GameTouchProtocol.PLACE_TOOLBAR
import com.youfeng.pabox.gamepatch.GameTouchProtocol.TOUCH_PAN_SUBPIXELS
import com.youfeng.pabox.gamepatch.GameTouchProtocol.TOUCH_ZOOM_LOG_UNITS
import com.youfeng.pabox.input.GameTouchLayout
import com.youfeng.pabox.input.Binding
import com.youfeng.pabox.input.GamepadHandler
import com.youfeng.pabox.input.GamepadMapping
import com.youfeng.pabox.input.InputControlsView
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.Path
import java.util.EnumMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.withLock
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

class SteamDesktopActivity : AppCompatActivity() {
    private val inputEvents = Executors.newSingleThreadExecutor()
    @Volatile private var input: SteamX11Display? = null
    @Volatile private var runtimeSession: SteamDesktopSession? = null
    @Volatile private var closed = false
    @Volatile private var activityStopped = false
    private val runtimePercent = AtomicInteger(-1)
    private lateinit var desktop: DesktopView
    private lateinit var workshopOutput: TextureView
    @Volatile private var workshopSurface: Surface? = null
    private var gpuOutput: SteamGpuOutput? = null
    @Volatile private var gpuFrameVisible = false
    private lateinit var startup: SteamStartupStatus
    private val desktopUi = SteamDesktopUi()
    private lateinit var controlOverlay: InputControlsView
    private lateinit var mode: SteamDesktopSession.Mode
    private var downloadServiceSession = 0L
    @Volatile private var clientOpen = false
    @Volatile private var clientPage = SteamClientPage.WORKSHOP
    @Volatile private var accountManagement = false
    @Volatile private var gameRequested = false
    @Volatile private var pendingGameRequest = false
    @Volatile private var pendingClientRequest = false
    @Volatile private var observedPhase = ""
    private val refreshDesktopControls = AtomicBoolean(false)
    private val installConsent = AtomicBoolean(false)
    private var clientReturnsToGame = false
    private var returningToLauncher = false
    private var returnWhenResumed = false
    private var runtimeFailed = false
    private lateinit var gamepad: GamepadHandler
    private val settings = InstanceSettings(SteamGameInstallation.DIRECTORY)
    @Volatile private var touchAdaptation = settings.usesTouchAdaptation()
    @Volatile private var frameRateLimit = FrameRateLimit.DEFAULT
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
            if (closed || !resumed || !gameVisible || clientOpen || !desktopUi.isDesktop ||
                !touchAdaptation || !controlOverlay.inEscapeMode) return
            controlOverlay.setEscapeFeedback(runtimeSession?.escapeState()?.escapeFeedback ?: 0L)
            controlOverlay.postOnAnimation(this)
        }
    }
    private val launcherBack = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = returnToLauncher()
    }
    private val gameBack = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            if (!touchAdaptation || !requestPlacement(PLACE_CANCEL, PLACE_PREVIEW)) {
                tapBinding(Binding.KEY_ESCAPE, -1, -1)
            }
        }
    }
    private val clientBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = closeClientPage()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        activeDesktop = WeakReference(this)
        frameRateLimit = settings.getFrameRateLimit()
        mode = modeFrom(intent)
        gameRequested = mode.runsGame()
        readInstallConsent(intent)
        if (mode.runsGame() &&
            !SteamGameInstallation.isReadyToLaunch(SteamRuntimeProvisioner.location(this))
        ) {
            downloadServiceSession = DownloadKeepAliveService.start(this)
        }
        clientOpen = !mode.runsGame()
        clientPage = if (mode == SteamDesktopSession.Mode.ACCOUNT) SteamClientPage.ACCOUNT else SteamClientPage.WORKSHOP
        SteamPage.entries.firstOrNull { it.name == state?.getString(SAVED_TOOL_PAGE) }?.let(desktopUi::showPage)
        onBackPressedDispatcher.addCallback(this, launcherBack)
        onBackPressedDispatcher.addCallback(this, gameBack)
        onBackPressedDispatcher.addCallback(this, clientBackCallback)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { preferredRefreshRate = FrameRateLimit.DEFAULT.fps.toFloat() }

        val contents = GameTouchLayout(this).apply {
            setBackgroundColor(getColor(R.color.pabox_desktop_background))
            isMotionEventSplittingEnabled = true
        }
        desktop = DesktopView(this)
        if (File(applicationInfo.nativeLibraryDir, "libpridroid_worker_egl_host.so").canExecute()) {
            gpuOutput = SteamGpuOutput(this, { ready ->
                gpuFrameVisible = ready
                desktop.invalidate()
            }, ::recordGameFrame, { frameRateLimit }).also { contents.addView(it, fillParent()) }
        }
        workshopOutput = TextureView(this).apply {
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
        controlOverlay = InputControlsView(this, 1f, SteamGameInstallation.DIRECTORY).apply {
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
        gamepad = GamepadHandler(this, controlOverlay)
        startup = SteamStartupStatus(this, desktopUi::setStatus, mode.runsGame())
        startup.show(SteamStartupStatus.Stage.RUNTIME, R.string.steam_desktop_starting)
        desktopUi.setControls(false, false, clientOpen)
        val screen = desktopUi.create(
            this, contents, ::toggleGameKeyboard, ::showControlSettings, ::closeClientPage, settings,
            onToolBack = ::closeToolPage, onControlsSaved = ::reloadControlLayout,
        )
        SteamWindowInsets.prepareFullscreen(window, screen)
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
        setContentView(screen)
        refreshGameInput()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(SAVED_TOOL_PAGE, desktopUi.page.name)
        super.onSaveInstanceState(outState)
    }

    private fun modeFrom(intent: Intent): SteamDesktopSession.Mode = when {
        intent.getBooleanExtra(EXTRA_ACCOUNT, false) -> SteamDesktopSession.Mode.ACCOUNT
        intent.getBooleanExtra(EXTRA_WORKSHOP, false) -> SteamDesktopSession.Mode.WORKSHOP
        else -> SteamDesktopSession.Mode.GAME
    }

    private fun readInstallConsent(intent: Intent) {
        installConsent.set(modeFrom(intent).runsGame() && intent.getBooleanExtra(EXTRA_INSTALL_CONSENT, false))
        intent.removeExtra(EXTRA_INSTALL_CONSENT)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (runtimeFailed) {
            finish()
            startActivity(Intent(intent).setFlags(0))
            return
        }
        readInstallConsent(intent)
        returningToLauncher = false
        returnWhenResumed = false
        desktopUi.showPage(SteamPage.Desktop)
        clientReturnsToGame = false
        val requestedMode = modeFrom(intent)
        val play = requestedMode.runsGame()
        if (observedPhase != "game") {
            startup.hide()
            startup = SteamStartupStatus(this, desktopUi::setStatus, play)
        }
        clientOpen = !play
        accountManagement = false
        clientPage = if (requestedMode == SteamDesktopSession.Mode.ACCOUNT) SteamClientPage.ACCOUNT else SteamClientPage.WORKSHOP
        if (play) {
            pendingClientRequest = false
            if (!gameRequested) {
                if (!SteamGameInstallation.isReadyToLaunch(SteamRuntimeProvisioner.location(this))) {
                    downloadServiceSession = DownloadKeepAliveService.start(this)
                }
                gameRequested = true
                pendingGameRequest = true
            }
            if (observedPhase == "game") {
                showDesktop(true, true, "game")
            } else {
                showDesktop(false, false, "preparing")
            }
        } else {
            if (observedPhase == "account-required") DownloadKeepAliveService.stop(this, downloadServiceSession)
            pendingGameRequest = false
            if (observedPhase != "game") gameRequested = false
            pendingClientRequest = true
            showDesktop(false, false, clientPage.phase)
        }
        refreshDesktopControls.set(true)
    }

    private fun fillParent() = FrameLayout.LayoutParams(
        FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
    )

    private fun launchDesktop(width: Int, height: Int) {
        val config = SteamDesktopConfig.forViewport(width, height, settings)
        Thread({ runDesktop(config) }, "steam-desktop").start()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) SteamWindowInsets.hideSystemBars(window)
        refreshGameInput()
    }

    override fun onStart() {
        super.onStart()
        activityStopped = false
        runtimeSession?.releasePreparedShutdown()
    }

    override fun onStop() {
        activityStopped = true
        runtimeSession?.prepareForShutdown()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        if (returnWhenResumed && desktopUi.isDesktop) {
            returnWhenResumed = false
            returnToLauncher()
            return
        }
        refreshDesktopControls.set(true)
        touchAdaptation = settings.usesTouchAdaptation()
        frameRateLimit = settings.getFrameRateLimit()
        GamepadMapping.load(this)
        reloadControlLayout()
        refreshGameInput()
        refreshFpsDisplay()
    }

    override fun onPause() {
        resumed = false
        refreshGameInput()
        refreshFpsDisplay()
        super.onPause()
    }

    private fun reloadControlLayout() {
        if (closed || isDestroyed) return
        controlOverlay.loadFromPrefsOrDefault()
        if (!controlOverlay.hasPlacementButton()) requestPlacement(PLACE_CANCEL, PLACE_PREVIEW)
    }

    private fun openToolPage(page: SteamPage) {
        WindowCompat.getInsetsController(window, desktop).hide(WindowInsetsCompat.Type.ime())
        desktopUi.showPage(page)
        refreshGameInput()
        refreshFpsDisplay()
    }

    private fun closeToolPage() {
        if (desktopUi.isDesktop) return
        desktopUi.showPage(SteamPage.Desktop)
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
        val nativePage = desktopUi.isDesktop
        if (!touchAdaptation || !gameVisible || clientOpen) runtimeSession?.escapeState()?.clearEscapeTarget()
        launcherBack.isEnabled = nativePage
        gameBack.isEnabled = nativePage && gameVisible
        clientBackCallback.isEnabled = nativePage && clientOpen
        controlOverlay.visibility = if (nativePage && gameVisible) View.VISIBLE else View.GONE
        desktop.isFocusableInTouchMode = nativePage
        desktop.isFocusable = nativePage
        if (nativePage && resumed && gameVisible && hasWindowFocus()) {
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

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        desktopUi.handleToolKey(event) ||
            (desktopUi.isDesktop && gameVisible && hasWindowFocus() && gamepad.onKey(event)) ||
            super.dispatchKeyEvent(event)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        (desktopUi.isDesktop && gameVisible && hasWindowFocus() && gamepad.onMotion(event)) ||
            super.dispatchGenericMotionEvent(event)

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

    private fun showControlSettings() {
        val inputOptions = buildList<Pair<String, () -> Unit>> {
            add(getString(R.string.steam_toggle_controls) to controlOverlay::toggleControlsHidden)
            add(getString(R.string.steam_edit_controls) to { openToolPage(SteamPage.Controls) })
            add(getString(R.string.gamepad_mapper_title) to { openToolPage(SteamPage.Gamepad) })
            add(getString(R.string.steam_desktop_keyboard) to { desktop.post(::toggleGameKeyboard) })
            if (!touchAdaptation) {
                val dragPan = settings.isDragPan()
                val label = getString(if (dragPan) R.string.steam_drag_to_build else R.string.steam_drag_to_pan)
                add(label to { settings.setDragPan(!dragPan) })
            }
        }
        val displayOptions = listOf<Pair<String, () -> Unit>>(
            getString(R.string.steam_render_quality) to ::showRenderQuality,
            getString(if (settings.isFpsVisible()) R.string.steam_hide_fps else R.string.steam_show_fps) to {
                settings.setFpsVisible(!settings.isFpsVisible())
                refreshFpsDisplay()
            },
            getString(R.string.steam_max_fps_value, frameRateLimit.fps) to ::showFrameRateLimit,
        )
        val options = inputOptions + displayOptions
        val sections = mapOf(
            0 to getString(R.string.steam_settings_input),
            inputOptions.size to getString(R.string.steam_settings_display),
        )
        desktopUi.showOptions(
            getString(R.string.steam_game_controls), options.map { it.first }.toTypedArray(), -1, sections
        ) { choice ->
            options.getOrNull(choice)?.second?.invoke()
        }
    }

    private fun refreshFpsDisplay() {
        val showFps = gameVisible && settings.isFpsVisible()
        if (!showFps) desktopUi.setFps(null)
        val sample = showFps && resumed && desktopUi.isDesktop
        if (samplingFps == sample) return
        if (sample) {
            gameFrames.set(0)
            lastFpsSample = SystemClock.uptimeMillis()
            desktopUi.setFps(-1)
            samplingFps = true
            controlOverlay.postDelayed(refreshFps, FPS_SAMPLE_MILLIS)
        } else {
            samplingFps = false
            controlOverlay.removeCallbacks(refreshFps)
        }
    }

    private fun recordGameFrame() {
        if (samplingFps) gameFrames.incrementAndGet()
        if (::desktop.isInitialized) desktop.refreshBuildArea()
    }

    private fun sampleFps() {
        val now = SystemClock.uptimeMillis()
        val fps = Math.round(gameFrames.getAndSet(0) * 1000f / (now - lastFpsSample))
        lastFpsSample = now
        desktopUi.setFps(fps)
        controlOverlay.postDelayed(refreshFps, FPS_SAMPLE_MILLIS)
    }

    private fun showFrameRateLimit() {
        val limits = FrameRateLimit.entries
        val labels = Array(limits.size) { getString(R.string.steam_fps_value, limits[it].fps) }
        desktopUi.showOptions(getString(R.string.steam_max_fps), labels, frameRateLimit.ordinal) { choice ->
            frameRateLimit = limits[choice]
            settings.setFrameRateLimit(frameRateLimit)
        }
    }

    private fun showRenderQuality() {
        val options = RenderQuality.entries
        val labels = Array(options.size) { getString(options[it].label) }
        val current = RenderQuality.from(settings)
        desktopUi.showOptions(getString(R.string.steam_render_quality), labels, current.ordinal) { choice ->
            val selected = options[choice]
            if (selected != current) {
                settings.setRenderScalePercent(selected.preferenceValue)
                Toast.makeText(this, R.string.steam_render_restart, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openWorkshop() {
        if (closed || clientOpen || !gameVisible || returningToLauncher) return
        clientReturnsToGame = true
        clientPage = SteamClientPage.WORKSHOP
        clientOpen = true
        pendingClientRequest = true
        showDesktop(false, false, "workshop")
    }

    private fun closeClientPage() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(desktop.windowToken, 0)
        clientOpen = false
        refreshGameInput()
        if (clientReturnsToGame && gameRequested) {
            clientReturnsToGame = false
            desktopUi.setControls(false, false, false)
            refreshDesktopControls.set(true)
        } else {
            returnToLauncher()
        }
    }

    private fun returnToLauncher() {
        if (closed || returningToLauncher) return
        returningToLauncher = true
        installConsent.set(false)
        if (runtimeFailed) {
            finish()
            return
        }
        startActivity(Intent(this, LauncherActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    private fun openFrameMonitor(socket: Path): SteamX11Display? = try {
        SteamX11Display.watchFrames(socket.toString())
    } catch (unavailable: IOException) {
        Log.w(TAG, "X11 Damage unavailable", unavailable)
        null
    }

    private fun runDesktop(config: SteamDesktopConfig) {
        val lock = SteamPrelaunch.containerLock
        lock.withLock {
            if (!closed) runDesktopSession(config)
        }
    }

    private fun runDesktopSession(config: SteamDesktopConfig) {
        runOnUiThread {
            if (!closed) startup.show(SteamStartupStatus.Stage.RUNTIME, R.string.steam_desktop_starting)
        }
        var audio: SteamPcmOutput? = null
        try {
            val prelaunched = SteamPrelaunch.claim(config)
            val session = prelaunched?.session ?: SteamDesktopSession.prepare(this, mode, { closed }, { complete, total ->
                val percent = minOf(100L, complete * 100 / total).toInt()
                if (percent != runtimePercent.getAndSet(percent)) {
                    runOnUiThread {
                        if (!closed) startup.show(
                            SteamStartupStatus.Stage.RUNTIME,
                            getString(R.string.steam_desktop_preparing, percent), percent
                        )
                    }
                }
            }, {
                runOnUiThread { if (!closed) startup.showMessage(R.string.steam_existing_files_preparing) }
            })
            runtimeSession = session
            if (closed) return
            if (closed) return

            if (prelaunched == null) session.configureDesktop()
            val worker = startGpuOutput(session)
            try {
                audio = SteamPcmOutput.prepare(session.directory)
            } catch (failure: Exception) {
                if (failure !is IOException && failure !is ErrnoException &&
                    failure !is RuntimeException
                ) throw failure
                Log.w(TAG, "Could not prepare Android game audio", failure)
            }
            val process = prelaunched?.process ?: session.start(config, worker) {
                runOnUiThread {
                    if (!closed) startup.show(SteamStartupStatus.Stage.STEAM, R.string.steam_desktop_starting)
                }
            }
            if (clientOpen) pendingClientRequest = true
            else if (gameRequested) pendingGameRequest = true
            if (activityStopped) session.prepareForShutdown()
            val socket = session.directory.resolve(".X11-unix/X73")
            while (!closed && process.isAlive && !Files.exists(socket)) Thread.sleep(100)
            if (!closed && process.isAlive) {
                SteamX11Display(socket.toString()).use { capture ->
                    SteamX11Display(socket.toString()).use { controls ->
                        openFrameMonitor(socket).use { updates ->
                            controls.enableInput()
                            input = controls
                            runCaptureLoop(session, process, capture, updates, config)
                        }
                    }
                }
            }
            if (!closed) {
                val code = process.waitFor()
                val phase = session.phase()
                if (code == 0 && (phase == "idle" || phase == "shutdown" || (phase == "workshop" || phase == "account"))) {
                    runOnUiThread(::finish)
                } else {
                    throw IOException("Steam runtime exited with status $code")
                }
            }
        } catch (failure: Exception) {
            if (failure !is IOException && failure !is InterruptedException) throw failure
            if (!closed) {
                Log.w(TAG, "Unable to start Steam", failure)
                runOnUiThread {
                    runtimeFailed = true
                    showDesktop(false, false, "")
                    startup.showMessage(R.string.steam_desktop_start_failed, waiting = false)
                }
            }
        } finally {
            DownloadKeepAliveService.stop(this, downloadServiceSession)
            audio?.close()
            gpuOutput?.close()
            input = null
            runtimeSession?.let { session ->
                session.close()
                try {
                    session.awaitShutdown()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            }
        }
    }

    private fun startGpuOutput(session: SteamDesktopSession): String {
        val output = gpuOutput ?: return ""
        return try {
            val directGraphics = SteamDesktopSession.prepareDirectGraphics(this)
            if (directGraphics.isEmpty()) return ""
            output.start(session.directory.resolve("gpu.sock"))
            directGraphics
        } catch (failure: IOException) {
            Log.w(TAG, "Could not prepare GPU frame output", failure)
            ""
        }
    }

    private class MappedFrame(val pixels: ByteBuffer, val snapshot: ByteBuffer)

    private fun runCaptureLoop(
        session: SteamDesktopSession, process: Process, capture: SteamX11Display, updates: SteamX11Display?,
        config: SteamDesktopConfig,
    ) {
        val (screenWidth, screenHeight) = config
        val steamUiScale = config.steamUiScale.toFloatOrNull() ?: 1f
        var framebuffer = try {
            val pixels = capture.mapFramebuffer(session.directory.resolve("framebuffer/Xvfb_screen0"))
            MappedFrame(pixels, ByteBuffer.allocateDirect(pixels.capacity()))
        } catch (unavailable: IOException) {
            Log.w(TAG, "Using X11 image requests", unavailable)
            null
        }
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
        var lastInstallStatus: SteamInstallProgress.Status? = null
        var nextInstallProgressCheck = 0L
        var nextAgreementCheck = 0L
        var nextWindowCheck = 0L
        var nextSteamWindowCheck = 0L
        var lastCapture = 0L
        var canWaitForDamage = updates != null && framebuffer != null
        if (updates != null && !canWaitForDamage) updates.close()
        var refresh = false

        while (!closed && process.isAlive) {
            val now = SystemClock.uptimeMillis()
            if (now >= nextWindowCheck) {
                val phase = session.phase()
                observedPhase = phase
                val canOpenFromLauncher = phase == "workshop" || phase == "account" || phase == "idle" || phase == "game-failed" || phase == "account-required"

                if (phase != lastPhase && !pendingGameRequest && (phase == "idle" || phase == "game-failed")) {
                    gameRequested = false
                    if (phase == "idle" && !clientOpen) {
                        runOnUiThread {
                            if (!closed && !pendingGameRequest && !gameRequested && !clientOpen && !returningToLauncher) {
                                if (resumed && desktopUi.isDesktop) returnToLauncher() else returnWhenResumed = true
                            }
                        }
                    }
                }
                if (pendingGameRequest && canOpenFromLauncher) {
                    pendingGameRequest = false
                    gameRequested = true
                    val installed = session.prepareGameRequest(screenWidth, screenHeight)
                    if (installed) {
                        prepareGame(session)
                        DownloadKeepAliveService.stop(this, downloadServiceSession)
                    }
                    waitingForInstall = !installed
                    lastInstallStatus = null
                    nextInstallProgressCheck = 0
                    if (!closed && gameRequested && !clientOpen) session.openGame()
                }
                if (pendingClientRequest && (canOpenFromLauncher || phase == "game")) {
                    pendingClientRequest = false
                    if (clientOpen) session.openClient(clientPage)
                }
                val installing = waitingForInstall && phase == "install"
                if (phase == "game" && session.consumeWorkshopRequest()) runOnUiThread(::openWorkshop)
                val workshop = clientOpen
                val accountState = SteamAccountSession.state.value
                val admissionPhase = when (accountState) {
                    SteamAccountState.VERIFYING -> "license-checking"
                    SteamAccountState.REJECTED -> "account-rejected"
                    SteamAccountState.VERIFY_FAILED -> "license-failed"
                    else -> if (workshop && clientPage == SteamClientPage.WORKSHOP && !accountState.canUseWorkshop) "account-required" else null
                }
                val blockedAccount = workshop && !accountManagement && admissionPhase != null
                if (workshop && clientPage == SteamClientPage.WORKSHOP && accountState.canUseWorkshop &&
                    lastAdmissionPhase != null && phase == "account-required") pendingClientRequest = true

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
                    steamWindow || phase == "sign-in" -> {
                        if (visible && lastPhase == phase && lastClient == workshop && now < nextSteamWindowCheck) true
                        else {
                            nextSteamWindowCheck = now + 1000L
                            capture.foregroundSteam(
                                prioritizeDialog = phase == "install-confirm", dialogTitles = session.installDialogTitles
                            )
                        }
                    }
                    game -> capture.foregroundGame()
                    else -> false
                }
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
                if (phase != "game") hasShownGameWindow = false
                else if (game && ready) hasShownGameWindow = true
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
                    val displayPhase = when {
                        blockedAccount -> admissionPhase!!
                        phase == "install" -> if (waitingForInstall) "install" else "preparing"
                        steamWindow && phase != "install-confirm" -> clientPage.phase
                        isResumed && game && !ready && hasShownGameWindow -> "game-exiting"
                        !workshop && gameRequested && (phase == "idle" || (phase == "workshop" || phase == "account")) -> "preparing"
                        else -> phase
                    }
                    runOnUiThread {
                        if (resumed && !returningToLauncher && workshop == clientOpen) {
                            showDesktop(ready, game, displayPhase)
                        }
                    }
                }

                if (installing && now >= nextInstallProgressCheck) {
                    nextInstallProgressCheck = now + 1000
                    val installStatus = when {
                        !session.isGameInstalled() -> session.installationStatus()
                        session.isSyncingCloudSaves() -> SteamInstallProgress.Status(
                            SteamInstallProgress.Phase.SYNCING_SAVES, -1
                        )
                        resumed -> {
                            runOnUiThread { showDesktop(false, false, "preparing") }
                            prepareGame(session)
                            waitingForInstall = false
                            DownloadKeepAliveService.stop(this, downloadServiceSession)
                            nextWindowCheck = 0
                            continue
                        }
                        else -> SteamInstallProgress.Status(SteamInstallProgress.Phase.FINISHING, -1)
                    }
                    if (installStatus != lastInstallStatus) {
                        lastInstallStatus = installStatus
                        runOnUiThread { showInstallStatus(installStatus) }
                    }
                }
                nextWindowCheck = now + WINDOW_CHECK_MILLIS
                refresh = true
            }

            if (!visible || !resumed) {
                Thread.sleep(WINDOW_CHECK_MILLIS)
                lastCapture = 0
                continue
            }
            if (startingGame && gpuFrameVisible && !refresh) {
                Thread.sleep(WINDOW_CHECK_MILLIS)
                continue
            }
            val mapped = framebuffer
            if (canWaitForDamage && mapped != null && updates != null) {
                try {
                    val wait = if (refresh) 0 else maxOf(0L, nextWindowCheck - now).toInt()
                    if (!updates.awaitDamage(wait) && !refresh) continue
                } catch (unavailable: IOException) {
                    canWaitForDamage = false
                    try {
                        updates.close()
                    } catch (closeFailure: IOException) {
                        unavailable.addSuppressed(closeFailure)
                    }
                    Log.w(TAG, "Using periodic framebuffer capture", unavailable)
                }
            }
            refresh = false
            val captureLimit = if (startingGame) frameRateLimit else FrameRateLimit.DEFAULT
            lastCapture = captureLimit.awaitNextFrame(lastCapture)
            val workshopFrame = lastClient && (lastPhase == "workshop" || lastPhase == "account" || lastPhase == "game")
            if (mapped == null || !desktop.updateMapped(
                    mapped.pixels, mapped.snapshot, capture.width, capture.height, startingGame, workshopFrame,
                )
            ) {
                framebuffer = null
                if (canWaitForDamage) {
                    canWaitForDamage = false
                    updates?.close()
                }
                capture.captureFrame()?.let { desktop.update(it, capture.width, capture.height, startingGame) }
            }
        }
    }

    private fun prepareGame(session: SteamDesktopSession) {
        session.prepareGame { archive ->
            runOnUiThread {
                if (!closed && gameRequested && !clientOpen) startup.show(
                    SteamStartupStatus.Stage.ARCHIVE,
                    getString(R.string.steam_preprocessing_archive, archive), -1
                )
            }
        }
    }

    private fun showInstallStatus(status: SteamInstallProgress.Status) {
        if (closed) return
        when (status.phase) {
            SteamInstallProgress.Phase.VERIFYING ->
                startup.show(SteamStartupStatus.Stage.VERIFY_INSTALL, R.string.steam_install_verifying)
            SteamInstallProgress.Phase.DOWNLOADING -> {
                if (status.percent >= 0) {
                    startup.show(SteamStartupStatus.Stage.DOWNLOAD_GAME,
                        getString(R.string.steam_downloading, status.percent), status.percent)
                } else {
                    startup.show(SteamStartupStatus.Stage.DOWNLOAD_GAME, R.string.steam_desktop_download_game)
                }
            }
            SteamInstallProgress.Phase.STAGING -> {
                val title = if (status.percent >= 0) getString(R.string.steam_install_writing_percent, status.percent)
                else getString(R.string.steam_install_writing)
                startup.show(SteamStartupStatus.Stage.STAGE_INSTALL, title, status.percent, estimate = false)
            }
            SteamInstallProgress.Phase.FINISHING ->
                startup.show(SteamStartupStatus.Stage.FINISH_INSTALL, R.string.steam_install_finishing)
            SteamInstallProgress.Phase.SYNCING_SAVES ->
                startup.show(SteamStartupStatus.Stage.SYNC_SAVES, R.string.steam_install_syncing_saves)
            SteamInstallProgress.Phase.PREPARING ->
                startup.show(SteamStartupStatus.Stage.STAGE_INSTALL, R.string.steam_install_preparing)
        }
    }

    private fun showDesktop(visible: Boolean, startingGame: Boolean, phase: String) {
        if (closed) return
        if (startingGame || phase == "workshop" || phase == "account" || phase == "install" || phase == "install-confirm") {
            startup.complete(SteamStartupStatus.Stage.STEAM)
        }
        if (visible && startingGame) startup.complete(SteamStartupStatus.Stage.GAME)
        workshopOutput.visibility = if (visible && (phase == "workshop" || phase == "account")) View.VISIBLE else View.INVISIBLE
        desktop.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        desktop.invalidate()
        gameVisible = visible && startingGame
        desktop.pointerIcon = if (gameVisible || (visible && (phase == "workshop" || phase == "account"))) {
            PointerIcon.getSystemIcon(this, PointerIcon.TYPE_NULL)
        } else {
            null
        }
        desktopUi.setControls(gameVisible, visible, clientOpen)
        refreshGameInput()
        refreshFpsDisplay()
        when {
            visible || phase == "idle" -> startup.hide()
            phase == "game-exiting" -> startup.showMessage(R.string.steam_desktop_game_exiting)
            phase == "account" -> startup.showMessage(R.string.steam_account_opening)
            phase == "workshop" -> startup.showMessage(R.string.steam_workshop_opening)
            phase == "shutdown" -> startup.showMessage(R.string.steam_desktop_shutting_down)
            phase == "retrying" -> startup.showMessage(R.string.steam_desktop_retrying)
            phase == "license-checking" -> startup.showMessage(R.string.steam_account_verifying)
            phase == "account-rejected" || phase == "license-failed" -> {
                startup.hide()
                val rejected = phase == "account-rejected"
                desktopUi.setStatus(SteamStatusCard(
                    getString(if (rejected) R.string.steam_account_rejected else R.string.steam_account_verify_failed),
                    detail = getString(if (rejected) R.string.steam_account_rejected_detail else R.string.steam_account_verify_failed_detail),
                    waiting = false,
                    actionLabel = getString(if (rejected) R.string.steam_account_switch else R.string.steam_account_retry),
                    onAction = {
                        if (rejected) {
                            accountManagement = true
                            clientPage = SteamClientPage.ACCOUNT
                            pendingClientRequest = true
                            refreshDesktopControls.set(true)
                        } else SteamAccountSession.retryLicense()
                    },
                    secondaryActionLabel = if (rejected) getString(R.string.steam_account_retry) else null,
                    onSecondaryAction = if (rejected) ({ SteamAccountSession.retryLicense() }) else null,
                ))
            }
            phase == "account-required" -> {
                startup.hide()
                desktopUi.setStatus(SteamStatusCard(
                    getString(R.string.steam_account_required),
                    detail = getString(if (clientOpen && clientPage == SteamClientPage.WORKSHOP)
                        R.string.steam_account_workshop_required else R.string.steam_account_install_required), waiting = false,
                    actionLabel = getString(R.string.steam_account_open), onAction = {
                        startActivity(Intent(this, SteamDesktopActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT).putExtra(EXTRA_ACCOUNT, true))
                    },
                ))
            }
            phase == "game-failed" -> startup.showMessage(R.string.steam_desktop_game_failed, waiting = false)
            startingGame -> startup.show(SteamStartupStatus.Stage.GAME, R.string.steam_desktop_game_starting)
            phase == "install" || phase == "install-confirm" ->
                startup.show(SteamStartupStatus.Stage.STAGE_INSTALL, R.string.steam_install_preparing)
            phase == "preparing" -> startup.show(SteamStartupStatus.Stage.PREPARE_GAME, R.string.steam_preparing_game)
            phase == "extracting" -> startup.show(SteamStartupStatus.Stage.EXTRACT, R.string.steam_desktop_extracting)
            phase.startsWith("update:") -> {
                val percent = phase.removePrefix("update:")
                startup.show(SteamStartupStatus.Stage.UPDATE,
                    getString(R.string.steam_desktop_updating, percent), percent.toInt())
            }
            else -> startup.show(SteamStartupStatus.Stage.STEAM, R.string.steam_desktop_starting)
        }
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

    override fun onDestroy() {
        if (activeDesktop?.get() === this) activeDesktop = null
        closed = true
        controlOverlay.removeCallbacks(refreshEscapeFeedback)
        DownloadKeepAliveService.stop(this, downloadServiceSession)
        if (::startup.isInitialized) startup.hide()
        input = null
        runtimeSession?.close()
        inputEvents.shutdownNow()
        super.onDestroy()
    }

    private inner class DesktopView(context: Context) : View(context) {
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val bounds = RectF()
        private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        @Volatile private var areaBounds = 0L
        @Volatile private var areaSize = 0
        @Volatile private var areaRemoval = false
        private val workshopTransform = Matrix()
        @Volatile private var presentedWorkshopSurface: Surface? = null
        private var failedWorkshopSurface: Surface? = null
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

            override fun drag(gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float) {
                val flags = if (controlOverlay.hasPlacementButton()) DRAG_BUILD else 0
                queueGameDrag(gesture, x, y, endX, endY, dx, dy, flags)
            }

            override fun pan(dx: Float, dy: Float) = queueGameDrag(0, 0f, 0f, 0f, 0f, dx, dy, DRAG_CAMERA)

            override fun hold(binding: Binding, pressed: Boolean, x: Float, y: Float) =
                holdBinding(binding, pressed, gameX(x), gameY(y))

            override fun tap(binding: Binding, x: Float, y: Float) {
                if (controlOverlay.inEscapeMode) controlOverlay.moveCursorTo(x, y, showCursor = false)
                val tapX = gameX(x)
                val tapY = gameY(y)
                if (!touchAdaptation || binding != Binding.MOUSE_LEFT || !controlOverlay.hasPlacementButton() ||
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
            override fun confirmRightClick() = controlOverlay.maybeHaptic()
        }
        private val touchControls = SteamTouchControls(this, touchActions)
        private val classicTouchControls = ClassicSteamTouchControls(this, touchActions, settings::isDragPan)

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
                        synchronized(this) {
                            if (frame == null) frame = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                            hasMappedFrame = false
                        }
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
                val copied = copyMappedX11Frame(target, pixels, snapshot, hasMappedFrame)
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
            if (gameVisible && gpuFrameVisible) startup.gameShown()
            val current = frame ?: return
            val scale = minOf(width.toFloat() / current.width, height.toFloat() / current.height)
            var frameWidth = current.width * scale
            var frameHeight = current.height * scale
            // Snap away thin edges introduced by rounding the X11 dimensions.
            if (width - frameWidth <= 2f) frameWidth = width.toFloat()
            if (height - frameHeight <= 2f) frameHeight = height.toFloat()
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
            if ((!gameVisible || !gpuFrameVisible) && !workshopPresented) {
                canvas.drawBitmap(current, null, bounds, paint)
                if (gameVisible && frameForGame) startup.gameShown()
            }
            val preview = areaBounds
            if (gameVisible && touchAdaptation && preview != 0L) {
                drawBuildArea(canvas, current.width, current.height, preview)
            }
        }

        fun refreshBuildArea() {
            val state = if (touchAdaptation) runtimeSession?.placementState(PLACE_AREA_PREVIEW) else null
            val packed = state?.areaBounds ?: 0L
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
            val current = frame ?: return 0
            if (bounds.isEmpty) return 0
            return ((x - bounds.left) * current.width / bounds.width()).toInt().coerceIn(0, current.width - 1)
        }

        @Synchronized
        private fun gameY(y: Float): Int {
            val current = frame ?: return 0
            if (bounds.isEmpty) return 0
            return ((y - bounds.top) * current.height / bounds.height()).toInt().coerceIn(0, current.height - 1)
        }

        @Synchronized
        private fun queueGameDrag(
            gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float, flags: Int,
        ) {
            val state = runtimeSession?.panState() ?: return
            val current = frame ?: return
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
            if (!desktopUi.isDesktop || !event.isFromSource(InputDevice.SOURCE_MOUSE)) {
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
            if (!desktopUi.isDesktop) return false
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_DOWN) requestFocus()
            if (event.isFromSource(InputDevice.SOURCE_MOUSE)) {
                updateMouse(event)
                return true
            }
            synchronized(this) { if (frame == null || bounds.isEmpty) return false }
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
            if (!desktopUi.isDesktop) return super.onKeyDown(code, event)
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
            if (!desktopUi.isDesktop) return super.onKeyUp(code, event)
            val keysym = keyboardHolds[code]
            if (keysym == 0) return super.onKeyUp(code, event)
            keyboardHolds.delete(code)
            submit { it.key(keysym, false) }
            return true
        }
    }

    companion object {
        const val EXTRA_ACCOUNT = "com.youfeng.pabox.extra.ACCOUNT"
        const val EXTRA_WORKSHOP = "com.youfeng.pabox.extra.WORKSHOP"
        internal const val EXTRA_INSTALL_CONSENT = "com.youfeng.pabox.extra.INSTALL_CONSENT"

        private const val TAG = "SteamDesktop"
        private var activeDesktop: WeakReference<SteamDesktopActivity>? = null

        internal fun closeActiveSession(onClosed: () -> Unit) {
            val activity = activeDesktop?.get()
            activity?.let {
                it.closed = true
                it.runtimeSession?.close()
            }
            val prelaunchCancelled = SteamPrelaunch.cancel()
            val lock = SteamPrelaunch.containerLock
            if (!prelaunchCancelled && !lock.isLocked) {
                onClosed()
                return
            }
            Thread({
                // The session worker owns the lock until the container finishes cleanup.
                lock.withLock { SteamPrelaunch.drainCancelled() }
                Handler(Looper.getMainLooper()).post { onClosed() }
            }, "steam-app-exit").start()
        }
        private const val FPS_SAMPLE_MILLIS = 1000L
        private const val WINDOW_CHECK_MILLIS = 250L
        private const val SAVED_TOOL_PAGE = "steam_tool_page"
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
