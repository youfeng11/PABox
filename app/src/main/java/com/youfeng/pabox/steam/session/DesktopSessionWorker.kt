package com.youfeng.pabox.steam.session

import android.content.Context
import android.os.SystemClock
import android.system.ErrnoException
import android.util.Log
import com.youfeng.pabox.DownloadKeepAliveService
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.di.IoDispatcher
import com.youfeng.pabox.diagnostics.DiagnosticAlerts
import com.youfeng.pabox.diagnostics.LauncherLog
import com.youfeng.pabox.domain.launch.CloudState
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.domain.launch.SteamAccountState
import com.youfeng.pabox.steam.DesktopFrames
import com.youfeng.pabox.steam.SteamDesktopConfig
import com.youfeng.pabox.steam.SteamDesktopSession
import com.youfeng.pabox.steam.SteamPcmOutput
import com.youfeng.pabox.steam.SteamSessionRepository
import com.youfeng.pabox.steam.SteamX11Display
import com.youfeng.pabox.steam.X11GpuPresenter
import com.youfeng.pabox.steam.account.SteamAccountSession
import com.youfeng.pabox.steam.install.InstallConfirmation
import com.youfeng.pabox.steam.install.InstallFooter
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/** A single blocking X11/EGL connection. Only the output adapter knows the UI. */
internal class DesktopSessionWorker @AssistedInject constructor(
    @param:ApplicationContext private val app: Context,
    @param:IoDispatcher private val io: CoroutineDispatcher,
    private val sessions: SteamSessionRepository,
    private val settings: GameSettingsRepository,
    private val accounts: SteamAccountSession,
    @Assisted private val mode: DesktopMode,
    @Assisted private val output: Output,
) : AutoCloseable {
    @AssistedFactory
    interface Factory {
        fun create(mode: DesktopMode, output: Output): DesktopSessionWorker
    }

    /** The host marshals these notifications to its main thread and drops them after close. */
    interface Output {
        fun onUpdate(update: DesktopUpdate)
        fun startGpu(socket: Path, record: (String) -> Unit)
        fun stopGpu()
    }

    private val initialAccount = accounts.state.value
    private val requests = DesktopRequests().apply { start(mode, initialAccount) }
    val route get() = requests.route
    val preparingClient get() = mode == DesktopMode.ACCOUNT && session == null
    val gameRunning get() = observedPhase == "game"
    val clientOpen get() = route.client != null

    @Volatile private var closed = false
    @Volatile private var stopped = false
    @Volatile private var session: SteamDesktopSession? = null
    @Volatile private var observedPhase = ""
    @Volatile private var resumed = false
    @Volatile private var manualInstall = false
    @Volatile private var downloadServiceSession = 0L
    private val refresh = AtomicBoolean(false)

    @Volatile var clientTarget: X11GpuPresenter.Target? = null
    @Volatile var gpuFrameVisible = false
    private val touchAdaptation get() = settings.state.value.touchAdaptation

    private val inputEvents = Executors.newSingleThreadExecutor()
    @Volatile private var input: SteamX11Display? = null

    init {
        if (mode == DesktopMode.INSTALL) startDownloadService()
    }

    fun accepts(destination: DesktopMode) =
        !closed && session?.let { destination.acceptsSession(it.usesSteam, accounts.state.value) } == true

    fun open(destination: DesktopMode): DesktopRoute {
        val startInstall = destination == DesktopMode.INSTALL && !route.gameRequested
        if (!destination.runsGame() && (requests.awaitingLaunch || observedPhase == "account-required")) {
            stopDownloadService()
        }
        val requested = requests.request(destination, accounts.state.value)
        if (startInstall) startDownloadService()
        refresh.set(true)
        return requested
    }

    fun setStopped(value: Boolean) {
        stopped = value
        if (value) session?.prepareForShutdown() else session?.releasePreparedShutdown()
    }

    fun setResumed(value: Boolean) {
        resumed = value
        if (value) refresh.set(true)
    }

    fun closeClient(): Boolean = requests.closeClient().also { refresh.set(true) }
    fun openWorkshop(url: String) = requests.workshopFromGame(url)
    fun switchAccount() {
        if (requests.awaitingLaunch) stopDownloadService()
        requests.switchAccount()
        refresh.set(true)
    }
    fun playOffline() = requests.playOffline()
    fun retryConnection() = requests.retryConnection()
    fun keepWaiting() { session?.cloud?.keepWaiting() }
    fun useLocalSaves() { session?.cloud?.continueWithLocalSaves() }
    fun cancelPending() {
        if (requests.awaitingLaunch || observedPhase == "account-required") stopDownloadService()
        requests.cancelPending()
    }

    fun manualInput() {
        if (observedPhase == "install-confirm") manualInstall = true
    }

    private fun startDownloadService() { downloadServiceSession = DownloadKeepAliveService.start(app) }
    private fun stopDownloadService() = DownloadKeepAliveService.stop(app, downloadServiceSession)

    fun panState() = session?.panState()
    fun zoomState() = session?.zoomState()
    fun escapeState() = session?.escapeState()
    fun placementState(flag: Int) = session?.placementState(flag)

    // Input callbacks run on the main thread. All X11 writes use the same FIFO.
    fun submit(event: (SteamX11Display) -> Unit) {
        val connection = input ?: return
        if (closed) return
        inputEvents.execute {
            if (connection !== input) return@execute
            try {
                event(connection)
            } catch (_: IOException) {
                Log.d(TAG, "Input connection closed")
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        requests.cancelPending()
        stopDownloadService()
        input = null
        session?.let(sessions::shutdown)
        inputEvents.shutdownNow()
    }

    // Never suspend between acquiring the container lock and releasing the EGL context.
    suspend fun run(config: SteamDesktopConfig) = withContext(io) {
        var audio: SteamPcmOutput? = null
        try {
            sessions.runSession(
                mode, config, initialAccount, cancelled = { closed },
                progress = { output.onUpdate(DesktopUpdate.RuntimeProgress(it)) },
                staging = { output.onUpdate(DesktopUpdate.Staging) },
                starting = {
                    output.onUpdate(if (session?.usesSteam == true) DesktopUpdate.StartingSteam else DesktopUpdate.Staging)
                },
                attach = {
                    session = it
                    audio = prepareAudio(it)
                    startGpuOutput(it)
                },
                connected = { active, process -> captureDesktop(active, process, config) },
            )
            output.onUpdate(DesktopUpdate.Stopped)
        } catch (failure: Exception) {
            if (failure !is IOException && failure !is InterruptedException) throw failure
            if (!closed) {
                val origin = failure.stackTrace.firstOrNull { it.className.startsWith("com.youfeng.pabox.") }
                val cause = generateSequence<Throwable>(failure) { it.cause }.take(8).last()
                val errno = (cause as? ErrnoException)?.errno
                LauncherLog.line("startup failed type=${failure.javaClass.simpleName} " +
                    "cause=${cause.javaClass.simpleName} errno=$errno at=${origin?.fileName}:${origin?.lineNumber}")
                Log.w(TAG, "Desktop session failed", failure)
                output.onUpdate(DesktopUpdate.Failed(
                    clientDownload = failure is SteamRuntimeProvisioner.ClientDownloadFailure,
                    serious = DiagnosticAlerts.seriousFailure(failure),
                ))
            }
        } finally {
            stopDownloadService()
            audio?.close()
            output.stopGpu()
            input = null
            session = null
        }
    }

    private fun startGpuOutput(session: SteamDesktopSession): String {
        return try {
            val direct = sessions.graphics()
            if (direct.isEmpty()) {
                session.recordStartup("failure=graphics-runtime-unavailable")
                return ""
            }
            output.startGpu(session.directory.resolve("gpu.sock"), session::recordStartup)
            session.recordStartup("stage=gpu-listening")
            direct
        } catch (failure: IOException) {
            session.recordStartup("failure=gpu-listen type=${failure.javaClass.simpleName}")
            Log.w(TAG, "Could not prepare GPU frame output", failure)
            ""
        }
    }

    private fun prepareAudio(session: SteamDesktopSession): SteamPcmOutput? = try {
        SteamPcmOutput.prepare(app, session.directory)
    } catch (failure: Exception) {
        if (failure !is IOException && failure !is ErrnoException && failure !is RuntimeException) throw failure
        Log.w(TAG, "Could not prepare Android game audio", failure)
        null
    }

    private fun captureDesktop(session: SteamDesktopSession, process: Process, config: SteamDesktopConfig) {
        if (stopped) session.prepareForShutdown()
        session.recordStartup("stage=x11-connecting")
        DesktopFrames.run(
            session,
            active = { !closed && process.isAlive },
            target = { clientTarget.takeIf { resumed && !closed } },
        ) { frames ->
            session.recordStartup("stage=x11-connected")
            input = frames.controls
            try {
                CpuScheduling(session, io).use { scheduling ->
                    runCaptureLoop(session, process, frames, config, scheduling)
                }
            } finally {
                input = null
            }
        }
    }

    private fun runCaptureLoop(
        session: SteamDesktopSession, process: Process, frames: DesktopFrames, config: SteamDesktopConfig,
        scheduling: CpuScheduling,
    ) {
        val (screenWidth, screenHeight) = config
        val display = frames.display
        output.onUpdate(DesktopUpdate.Connected(display.width, display.height))
        var confirmation: InstallConfirmation? = null
        val windows = DesktopWindows(
            session.usesSteam,
            foregroundSteam = { display.foregroundSteam(it, if (it) session.installDialogTitles else emptySet()) },
            foregroundGame = display::foregroundGame,
            hideSteam = display::hideSteamDesktop,
            hideCursor = display::setCursorHidden,
        )
        val install = DesktopInstallation(mode.runsGame() && !session.launchFilesReady)
        var previous: DesktopWindows.Presentation? = null
        var lastPhase = ""
        var lastCharacterMode = 0
        var nextWindowCheck = 0L

        while (!closed && process.isAlive) {
            val now = SystemClock.uptimeMillis()
            var footer: InstallFooter? = null
            if (now >= nextWindowCheck) {
                val phase = session.phase()
                observedPhase = phase
                val account = if (session.usesSteam) accounts.state.value else SteamAccountState.SIGNED_OUT
                val checkInstall = install.poll(phase, now, session::isGameInstalled)
                val finishingInstall = install.syncing(phase)
                val checkCloud = (requests.awaitingLaunch && phase != "game" && account == SteamAccountState.READY) ||
                    finishingInstall
                val cloud = session.cloud?.takeIf { checkCloud }?.status() ?: CloudState.IDLE
                when (val command = requests.observe(phase, account, cloud)) {
                    DesktopCommand.RecheckSteam -> accounts.retryLicense()
                    DesktopCommand.ReturnHome -> output.onUpdate(DesktopUpdate.ReturnHome)
                    is DesktopCommand.Launch -> {
                        val offline = command.account == SteamAccountState.OFFLINE
                        val gameSettings = settings.state.value
                        val installed = session.prepareGameRequest(
                            screenWidth, screenHeight, command.account, gameSettings,
                        )
                        // Login can finish after Play was tapped. Never infer consent from that earlier tap.
                        if (!installed && (offline || !requests.installationAllowed)) {
                            requests.installationRequired(offline)
                            stopDownloadService()
                            continue
                        }
                        if (installed) {
                            prepareGame(session)
                            stopDownloadService()
                        }
                        install.begin(installed)
                        manualInstall = false
                        confirmation = if (!installed && requests.installationAllowed) InstallConfirmation(session::recordStartup) else null
                        if (!closed && route.gameRequested && !clientOpen) session.openGame()
                    }
                    is DesktopCommand.Open -> session.openClient(command.destination, command.workshopUrl)
                    null -> Unit
                }
                if (session.usesSteam && phase == "game") {
                    session.consumeWorkshopRequest()?.let { url -> output.onUpdate(DesktopUpdate.Workshop(url)) }
                }
                val route = requests.route
                val workshop = route.client != null
                val admissionPhase = if (finishingInstall && cloud == CloudState.STALLED)
                    "cloud-stalled" else route.admissionPhase(account)

                val game = !workshop && phase == "game"
                val adaptedGame = game && touchAdaptation
                val inCharacterMode = if (adaptedGame) session.avatarMode() else 0
                if (inCharacterMode != lastCharacterMode) {
                    lastCharacterMode = inCharacterMode
                    output.onUpdate(DesktopUpdate.Avatar(inCharacterMode))
                }
                val presentation = windows.present(
                    now, phase, route, admissionPhase, install.waiting, resumed, gpuFrameVisible,
                )
                scheduling.update(settings.state.value, phase == "game", presentation.visible && presentation.game, resumed)
                val assistant = confirmation
                if (assistant != null && phase == "install-confirm") {
                    when {
                        manualInstall -> assistant.stop("manual-input")
                        !requests.installationAllowed -> assistant.stop("no-consent")
                        !presentation.visible || workshop || !resumed -> assistant.missed("not-visible")
                        assistant.due(now) -> {
                            val dialog = display.foregroundInstallDialog(session.installDialogTitles)
                            when {
                                dialog == null -> assistant.missed("no-foreground-dialog")
                                dialog.title == session.installDialogTitle() ->
                                    footer = InstallFooter(dialog, session.activeSteamScale, agreement = false)
                                dialog.title == session.pendingAgreementTitle() ->
                                    footer = InstallFooter(dialog, session.activeSteamScale, agreement = true)
                                else -> assistant.missed("unverified-agreement")
                            }
                        }
                    }
                } else if (lastPhase == "install-confirm") {
                    assistant?.stop(if (phase == "install") "manifest-created" else "dialog-ended")
                    confirmation = null
                }
                if (phase != lastPhase || presentation != previous) {
                    session.recordStartup("phase=$phase visible=${presentation.visible} game=${presentation.game} gpu=$gpuFrameVisible")
                }
                if (DiagnosticAlerts.terminalGameFailure(phase, lastPhase, requests.awaitingLaunch)) {
                    output.onUpdate(DesktopUpdate.GameFailed)
                }
                if (phase != lastPhase && (phase == "account-required" || phase == "game-failed" ||
                    phase == "steam-init-failed")) {
                    stopDownloadService()
                }
                if (refresh.getAndSet(false) || presentation != previous || phase != lastPhase) {
                    frames.invalidate()
                    previous = presentation
                    lastPhase = phase
                    output.onUpdate(DesktopUpdate.Screen(route, presentation))
                }

                if (checkInstall) {
                    when (val update = install.update(now, cloud, resumed, session::installationStatus)) {
                        DesktopInstallation.Update.Prepare -> {
                            output.onUpdate(DesktopUpdate.Screen(route, DesktopWindows.Presentation(false, false, "preparing")))
                            prepareGame(session)
                            stopDownloadService()
                            nextWindowCheck = 0
                            continue
                        }
                        is DesktopInstallation.Update.Progress -> output.onUpdate(DesktopUpdate.InstallProgress(update.status))
                        null -> Unit
                    }
                }
                nextWindowCheck = now + WINDOW_CHECK_MILLIS
            }

            val clientVisible = resumed && previous?.let { it.visible && !it.game } == true
            val sampledTarget = clientTarget
            frames.render(clientVisible, nextWindowCheck, footer)
            if (footer != null) {
                confirmation?.confirm(now, footer) { point ->
                    display.clickInstallButton(footer.dialog, point) {
                        !closed && resumed && !manualInstall && requests.installationAllowed && !clientOpen &&
                            sampledTarget === clientTarget && session.phase() == "install-confirm" &&
                            (!footer.agreement || session.pendingAgreementTitle() == footer.dialog.title)
                    }
                }
            }
        }
    }

    private fun prepareGame(session: SteamDesktopSession) {
        session.prepareGame(touchAdaptation) { archive -> output.onUpdate(DesktopUpdate.Archive(archive)) }
    }

    private companion object {
        const val TAG = "SteamDesktop"
        const val WINDOW_CHECK_MILLIS = 250L
    }
}
