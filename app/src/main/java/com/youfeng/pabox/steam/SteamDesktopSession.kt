package com.youfeng.pabox.steam

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.AtomicFile
import android.util.Log
import com.youfeng.pabox.R
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.diagnostics.LauncherLog
import com.youfeng.pabox.diagnostics.ReportInfo
import com.youfeng.pabox.diagnostics.SessionLogs
import com.youfeng.pabox.game.GameLanguage
import com.youfeng.pabox.gamepatch.GamePatches
import com.youfeng.pabox.gamepatch.GameTouchState
import com.youfeng.pabox.steam.account.SteamAccountSession
import com.youfeng.pabox.steam.account.SteamAccountState
import com.youfeng.pabox.steam.account.hasAcceptedAccount
import com.youfeng.pabox.steam.install.SteamCloudSync
import com.youfeng.pabox.steam.install.SteamGameInstallation
import com.youfeng.pabox.steam.install.SteamInstallProgress
import com.youfeng.pabox.steam.install.pendingPrisonArchitectAgreement
import com.youfeng.pabox.steam.runtime.DatRepacker
import com.youfeng.pabox.steam.runtime.HuskRuntime
import com.youfeng.pabox.steam.runtime.RuntimeLibraries
import com.youfeng.pabox.steam.runtime.SteamClientInstall
import com.youfeng.pabox.steam.runtime.SteamContainerLocale
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import com.youfeng.pabox.workshop.SteamNetworkProxy
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.FileDescriptor
import java.io.FileNotFoundException
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.util.function.BooleanSupplier
import java.util.function.Consumer
import javax.inject.Inject
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** One Steam container and the files it shares with the Android frontend. */
class SteamDesktopSession private constructor(
    private val context: Context,
    private val mode: Mode,
    private val cancelled: BooleanSupplier,
    private val appData: Path,
    private val runtimeDirectory: Path,
    @JvmField val directory: Path,
    private val gameDirectory: Path,
    internal val usesSteam: Boolean,
    @JvmField val launchFilesReady: Boolean,
    private val installation: SteamGameInstallation,
    private val libraries: RuntimeLibraries,
    private val accounts: SteamAccountSession,
) : AutoCloseable {
    enum class Mode {
        GAME, INSTALL, ACCOUNT, WORKSHOP, IDLE;

        fun runsGame(): Boolean = this == GAME || this == INSTALL

        internal fun selectClient(
            initial: SteamAccountState, current: SteamAccountState, remembered: () -> Boolean,
        ): Boolean {
            if (this != GAME) return true
            // The old desktop may transition from SIGNED_OUT to STOPPED while we wait for its lock.
            if (initial == SteamAccountState.SIGNED_OUT || current == SteamAccountState.SIGNED_OUT) return false
            return current != SteamAccountState.STOPPED || remembered()
        }

        internal fun acceptsSession(usesSteam: Boolean, account: SteamAccountState): Boolean = when {
            this != GAME -> usesSteam
            account == SteamAccountState.SIGNED_OUT || account == SteamAccountState.STOPPED -> !usesSteam
            else -> usesSteam
        }
    }

    private var process: Process? = null
    internal val webFrames = WebFrames()
    private var steamNetworkProxy: SteamNetworkProxy? = null
    @Volatile private var stopped = false
    private var shutdownPipe: FileDescriptor? = null
    private lateinit var installProgress: SteamInstallProgress
    internal val cloud = if (usesSteam) SteamCloudSync(SteamGameInstallation.cloudLog(runtimeDirectory)) else null
    private var steamLaunch = false
    private var launchGrant = ""
    private var steamLanguage = "english"
    internal var activeSteamScale = 1f
        private set
    private val steamAgreementTitle by lazy { readSteamDialogTitle("EulaDialog_Header") }
    private val steamInstallTitle by lazy { readSteamDialogTitle("Installer_Install") }
    internal fun installDialogTitle(): String? = steamInstallTitle
    internal val installDialogTitles by lazy { setOfNotNull(steamAgreementTitle, steamInstallTitle) }
    @Volatile private var touchState: GameTouchState? = null

    private fun isCancelled() = stopped || cancelled.asBoolean

    @Throws(IOException::class, InterruptedException::class)
    fun prepareGame(touchAdaptation: Boolean, archiveProgress: Consumer<String>) {
        if (Files.isRegularFile(directory.resolve("game-ready"))) return
        recordStartup("stage=compat-libraries")
        libraries.prepare(context)
        recordStartup("stage=game-archives")
        val archives = DatRepacker.prepare(context, gameDirectory, BooleanSupplier(::isCancelled), archiveProgress)
        if (isCancelled()) return
        recordStartup("stage=patches archives=${archives.size}")
        val patches = try {
            GamePatches.prepare(
                context.assets, gameDirectory, context.cacheDir.toPath().resolve("game-patches"), directory, steamLaunch
            )
        } catch (failure: IOException) {
            recordStartup("warning=patches-unavailable")
            Log.w(TAG, "Game patches unavailable; using the Steam executable", failure)
            null
        }
        if (isCancelled()) return
        val overlays = archives + patches?.overlays.orEmpty()
        recordRuntime("touchPatch=${patches?.touchState != null} overlays=${overlays.size}")
        // Steam and local games both run directly, with the same session-owned overlays.
        LocalGameView.prepare(directory, gameDirectory, overlays)
        touchState = patches?.touchState?.apply {
            configureRoomTool(context.getString(R.string.map_clear_rooms), touchAdaptation)
        }
        try {
            GameLanguage.initialize(runtimeDirectory.resolve("profile/.Prison Architect"), steamLanguage)
        } catch (failure: IOException) {
            Log.w(TAG, "Could not initialize the game language", failure)
        }
        if (steamLaunch) {
            val sdk = SteamClientInstall.prepareGameSdk(runtimeDirectory)
            recordStartup("stage=steam-sdk64 directory=$sdk")
        }
        Files.createFile(directory.resolve("game-ready"))
        recordStartup("stage=game-ready overlays=${overlays.size}")
    }

    fun avatarMode(): Int = touchState?.avatarMode ?: 0

    internal fun escapeState(): GameTouchState? = touchState?.takeIf { it.supportsEscapeTarget }

    internal fun zoomState(): GameTouchState? = touchState?.takeIf { it.supportsZoom }

    internal fun panState(): GameTouchState? = touchState?.takeIf { it.supportsPan }

    internal fun placementState(flag: Int): GameTouchState? = touchState?.takeIf { it.hasPlacement(flag) }

    @Throws(IOException::class, InterruptedException::class)
    internal fun start(
        config: SteamDesktopConfig, worker: String, starting: Runnable,
        onUnexpectedExit: () -> Unit = {},
    ): Process {
        val (width, height, gameUiScale, _, deviceLocale) = config
        // Prelaunch and interactive login can hand the same running process to the installer.
        val steamUiScale = if (usesSteam && !isGameInstalled()) config.installationScale() else config.steamUiScale
        activeSteamScale = steamUiScale.toFloatOrNull() ?: 1f
        recordRuntime("desktop=${width}x$height scale=$steamUiScale mode=$mode steam=$usesSteam")
        val script = directory.resolve("start.sh")
        context.assets.open("steam-desktop.sh").use { Files.copy(it, script, REPLACE_EXISTING) }
        if (usesSteam) {
            val link = directory.resolve("steam-workshop-link.so")
            context.assets.open("steam-workshop-link-x86_64.so").use { input ->
                Files.newOutputStream(link, CREATE_NEW, WRITE).use { output ->
                    if (!link.toFile().setReadOnly()) throw IOException("Cannot protect the Workshop link library")
                    input.copyTo(output)
                }
            }

            context.assets.open("steam-license-probe-arm64.so").use {
                Files.copy(it, directory.resolve("steam-license-probe"), REPLACE_EXISTING)
            }
            if (!directory.resolve("steam-license-probe").toFile().setExecutable(true, true)) {
                throw IOException("Cannot prepare Steam license verification")
            }
        }

        recordStartup("stage=locale")
        val locale = SteamContainerLocale.prepare(context, runtimeDirectory, deviceLocale)
        steamLanguage = locale.steamLanguage
        if (mode.runsGame()) syncLauncherResolution(runtimeDirectory, width, height)

        val builder = ProcessBuilder(
            "/system/bin/sh", script.toString(), runtimeDirectory.toString(), context.applicationInfo.nativeLibraryDir,
            appData.toString(), directory.toString(), gameDirectory.toString(), HuskRuntime.BUNDLE,
            width.toString(), height.toString(), gameUiScale, worker,
            if (usesSteam) "steam" else "local",
        )
        val environment = builder.environment()
        environment["LANG"] = locale.lang
        environment["LANGUAGE"] = locale.messages
        environment["PRIDROID_STEAM_LANGUAGE"] = locale.steamLanguage
        environment["PRIDROID_STEAM_UI_SCALE"] = steamUiScale
        if (usesSteam) {
            environment["PABOX_CLIENT_GPU_LIBRARY"] = SteamRuntimeProvisioner.prepareClientGraphics(context)
            configureSteamNetwork(environment)
            installProgress = SteamInstallProgress(runtimeDirectory)
        }
        if (isCancelled()) throw InterruptedException("Steam launch was cancelled")

        if (usesSteam) {
            val path = directory.resolve("web.sock")
            if (webFrames.start(path)) environment["PABOX_WEB_SOCKET"] = path.toString()
        }
        starting.run()
        val account = if (usesSteam) accounts.begin(runtimeDirectory, directory, closing = { stopped }) else null
        recordStartup("stage=container-start")
        val launched = try {
            builder.redirectErrorStream(true)
                .redirectOutput(directory.resolve("launch.log").toFile()).start()
        } catch (failure: IOException) {
            account?.failed()
            close()
            throw failure
        }
        recordStartup("stage=container-running")
        account?.observe(launched, onUnexpectedExit)
        synchronized(this) {
            process = launched
            if (stopped || cancelled.asBoolean) {
                if (stopped) launched.destroy() else close()
                throw InterruptedException("Steam launch was cancelled")
            }
        }
        return launched
    }

    private fun configureSteamNetwork(environment: MutableMap<String, String>) {
        try {
            val proxy = SteamNetworkProxy.start(context, directory)
            synchronized(this) {
                if (isCancelled()) {
                    proxy.close()
                    throw InterruptedException("Steam launch was cancelled")
                }
                steamNetworkProxy = proxy
            }
            environment["PRIDROID_WORKSHOP_PROXY_PAC"] = proxy.pacUrl
            environment["PRIDROID_STEAM_UPDATE_URL"] = proxy.updateUrl
        } catch (failure: IOException) {
            Log.w(TAG, "Steam acceleration unavailable; Steam will connect directly", failure)
        }
    }

    @Throws(IOException::class)
    fun phase(): String {
        val state = directory.resolve("state")
        return if (Files.exists(state)) Files.readAllBytes(state).toString(Charsets.US_ASCII).trim()
        else ""
    }

    @Throws(IOException::class)
    internal fun consumeWorkshopRequest(): String? {
        val request = directory.resolve("workshop-from-game")
        if (!Files.exists(request)) return null
        val claimed = directory.resolve("workshop-received")
        Files.move(request, claimed, REPLACE_EXISTING)
        return try {
            if (Files.size(claimed) > 2048) null else WorkshopLink.normalize(claimed.toFile().readText())
        } finally {
            Files.deleteIfExists(claimed)
        }
    }

    @Throws(IOException::class)
    internal fun openClient(page: SteamClientPage, workshopUrl: String? = null) {
        for (other in SteamClientPage.entries) {
            if (other != page) Files.deleteIfExists(directory.resolve(other.request))
        }
        val pending = directory.resolve(page.request + ".new")
        val url = if (page == SteamClientPage.WORKSHOP) workshopUrl.orEmpty() else ""
        Files.write(pending, url.toByteArray(Charsets.US_ASCII))
        Files.move(pending, directory.resolve(page.request), REPLACE_EXISTING)
    }

    /** Prepare the existing session for a Play request from the launcher. */
    internal fun prepareGameRequest(
        width: Int, height: Int, account: SteamAccountState, settings: GameSettings,
    ): Boolean {
        require(account.hasAcceptedAccount || account == SteamAccountState.SIGNED_OUT)
        // A reused session may have prepared a different account or a local game earlier.
        steamLaunch = usesSteam && account.hasAcceptedAccount
        launchGrant = if (steamLaunch) directory.resolve("license-check-granted").toFile()
            .takeIf { it.isFile }?.readText()?.trim().orEmpty() else ""
        // A prelaunched Steam session must pick up the current selection on every play request.
        if (Files.isRegularFile(directory.resolve("game.log"))) {
            SessionLogs.preserve(directory.toFile(), context.noBackupFilesDir.resolve("reports"))
        }
        val engine = GameOutput.engine(settings.preferMobileGL, settings.mobileGLBackend)
        recordStartup("stage=request steam=$steamLaunch engine=$engine resolution=${width}x$height")
        recordRuntime("game=${width}x$height engine=$engine fpsLimit=${settings.frameRate.fps} " +
            "resolutionPercent=${settings.resolutionPercent} touch=${settings.touchAdaptation} fullscreen=${settings.fullscreen} " +
            "steam=$steamLaunch debugMode=${settings.debugMode}")
        val debugMarker = directory.resolve("debug-mode")
        if (settings.debugMode) Files.write(debugMarker, byteArrayOf()) else Files.deleteIfExists(debugMarker)
        Files.write(directory.resolve("engine"), engine.toByteArray(Charsets.US_ASCII))
        Files.deleteIfExists(directory.resolve("game-ready"))
        Files.deleteIfExists(directory.resolve("local-game-path"))
        Files.deleteIfExists(directory.resolve("game-touch-state"))
        touchState = null
        syncLauncherResolution(runtimeDirectory, width, height)
        if (!SteamGameInstallation.isReadyToLaunch(runtimeDirectory)) {
            recordStartup("stage=game-import")
            installation.stageForSteam(runtimeDirectory, BooleanSupplier(::isCancelled))
        }
        return SteamGameInstallation.availabilityAt(runtimeDirectory).readyFor(online = account == SteamAccountState.READY)
    }

    fun openGame() {
        recordStartup("stage=dispatch")
        val request = if (steamLaunch) "steam $launchGrant" else "local"
        val temporary = directory.resolve("open-game.new")
        Files.write(temporary, request.toByteArray(Charsets.US_ASCII))
        Files.move(temporary, directory.resolve("open-game"), java.nio.file.StandardCopyOption.ATOMIC_MOVE, REPLACE_EXISTING)
    }

    fun isGameInstalled(): Boolean = SteamGameInstallation.isInstalledInSteam(runtimeDirectory)

    fun installationStatus(): SteamInstallProgress.Status = installProgress.read()

    internal fun pendingAgreementTitle(): String? {
        return try {
            val offset = directory.resolve("install-eula-offset").toFile().readText().trim().toLongOrNull() ?: return null
            val log = runtimeDirectory.resolve("profile/Steam/logs/webhelper_js.txt")
            RandomAccessFile(log.toFile(), "r").use { reader ->
                // Only prompts emitted since this install request qualify.
                if (offset < 0L || offset > reader.length()) return null
                reader.seek(offset)
                if (pendingPrisonArchitectAgreement(generateSequence { reader.readLine() })) steamAgreementTitle else null
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun readSteamDialogTitle(token: String): String? {
        return try {
            val path = runtimeDirectory.resolve("profile/Steam/steamui/localization/steamui_$steamLanguage-json.js")
            val title = Regex("\"${Regex.escape(token)}\"\\s*:\\s*(\"(?:\\\\.|[^\"\\\\])*\")")
            val quoted = title.find(path.toFile().readText())?.groupValues?.get(1) ?: return null
            JSONArray("[$quoted]").getString(0)
        } catch (_: IOException) {
            null
        } catch (_: JSONException) {
            null
        }
    }

    /** Open the command pipe without signalling Steam when the desktop leaves the screen. */
    @Synchronized
    fun prepareForShutdown() {
        if (usesSteam && !stopped && shutdownPipe == null && process?.isAlive == true) {
            shutdownPipe = openSteamCommandPipe()
        }
    }

    @Synchronized
    fun releasePreparedShutdown() {
        shutdownPipe?.let(::closeCommandPipe)
        shutdownPipe = null
    }

    @Synchronized
    override fun close() {
        if (stopped) return
        stopped = true
        webFrames.close()
        steamNetworkProxy?.close()
        steamNetworkProxy = null
        val launched = process
        if (!usesSteam) {
            launched?.destroy()
            return
        }
        if (launched?.isAlive == true) {
            val prepared = shutdownPipe
            shutdownPipe = null
            val notified = (prepared != null && sendShutdown(prepared)) ||
                openSteamCommandPipe()?.let(::sendShutdown) == true
            if (notified) {
                try {
                    Files.createFile(directory.resolve("steam-shutdown-sent"))
                } catch (_: IOException) {
                    // The runtime can send the command itself if the acknowledgement cannot be written.
                }
                Log.d(TAG, "Sent Steam shutdown command through its command pipe")
            }
            launched.destroy()
        } else {
            releasePreparedShutdown()
        }
    }

    private fun openSteamCommandPipe(): FileDescriptor? {
        val pipe = runtimeDirectory.resolve("profile/.steam/steam.pipe")
        return try {
            val descriptor = Os.open(
                pipe.toString(),
                OsConstants.O_WRONLY or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC or OsConstants.O_NOFOLLOW,
                0,
            )
            try {
                if (OsConstants.S_ISFIFO(Os.fstat(descriptor).st_mode)) return descriptor
            } catch (_: ErrnoException) {
            }
            closeCommandPipe(descriptor)
            null
        } catch (_: ErrnoException) {
            null
        }
    }

    private fun sendShutdown(descriptor: FileDescriptor): Boolean = try {
        Os.write(descriptor, STEAM_SHUTDOWN, 0, STEAM_SHUTDOWN.size) == STEAM_SHUTDOWN.size
    } catch (_: ErrnoException) {
        false
    } catch (_: java.io.InterruptedIOException) {
        false
    } finally {
        closeCommandPipe(descriptor)
    }

    private fun closeCommandPipe(descriptor: FileDescriptor) {
        try {
            Os.close(descriptor)
        } catch (_: ErrnoException) {
        }
    }

    // Match /proc/uptime in the launcher script, including time spent asleep.
    internal fun recordStartup(event: String) {
        try {
            val now = SystemClock.elapsedRealtime()
            val seconds = "${now / 1000}.${(now % 1000).toString().padStart(3, '0')}"
            directory.resolve("startup.log").toFile().appendText("boot_s=$seconds android $event\n")
        } catch (failure: IOException) {
            Log.w(TAG, "Cannot record startup event", failure)
        }
    }

    private fun recordRuntime(message: String) {
        try {
            directory.resolve("runtime.log").toFile().appendText("$message\n")
        } catch (failure: IOException) {
            Log.w(TAG, "Cannot record runtime configuration", failure)
        }
    }

    fun awaitShutdown() {
        val launched = synchronized(this) { process }
        launched?.waitFor()?.let {
            recordStartup("containerExit=$it")
            recordRuntime("exitCode=$it")
        }
        SessionCache.release(directory, context.noBackupFilesDir.resolve("reports"))
    }

    @Throws(IOException::class)
    fun configureDesktop() {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        val dns = manager?.activeNetwork?.let { manager.getLinkProperties(it)?.dnsServers }.orEmpty()
        val resolverConfig = buildString {
            for (address in dns) appendLine("nameserver ${address.hostAddress}")
        }
        Files.write(directory.resolve("resolv.conf"), resolverConfig.toByteArray(Charsets.US_ASCII))

        val path = runtimeDirectory.resolve("software-gl/usr/share/fonts/truetype")
        val cache = runtimeDirectory.resolve("profile/fc-cache")
        val fonts = """
            <?xml version="1.0"?>
            <!DOCTYPE fontconfig SYSTEM "urn:fontconfig:fonts.dtd">
            <fontconfig>
              <dir>$path</dir>
              <dir>/system/fonts</dir>
              <cachedir>$cache</cachedir>
            </fontconfig>
        """.trimIndent() + "\n"
        Files.write(directory.resolve("fonts.conf"), fonts.toByteArray(Charsets.UTF_8))
    }

    // Process-wide collaborators are injected, but a live session always has its own lifetime.
    internal class Factory @Inject constructor(
        @param:ApplicationContext private val app: Context,
        private val installation: SteamGameInstallation,
        private val libraries: RuntimeLibraries,
        private val accounts: SteamAccountSession,
    ) {
        @Throws(IOException::class, InterruptedException::class)
        fun prepare(
            mode: Mode, usesSteam: Boolean, cancelled: BooleanSupplier,
            runtimeProgress: SteamRuntimeProvisioner.Progress, staging: Runnable
        ): SteamDesktopSession {
            val appData = app.dataDir.canonicalFile.toPath()
            val cache = app.cacheDir.canonicalFile.toPath()
            SessionCache.reap(cache, app.noBackupFilesDir.resolve("reports"))
            LauncherLog.line("startup stage=runtime steam=$usesSteam game=${mode.runsGame()} " +
                "storage=${ReportInfo.freeSpace(app.filesDir)}")
            val root = SteamRuntimeProvisioner.prepare(app, cancelled, runtimeProgress, usesSteam)
                .toFile().canonicalFile.toPath()
            if (cancelled.asBoolean) throw InterruptedException("Steam preparation was cancelled")
            if (!root.startsWith(appData)) throw IOException("Steam runtime is outside app storage")

            var launchFilesReady = SteamGameInstallation.isReadyToLaunch(root)
            if (!launchFilesReady && mode.runsGame()) {
                LauncherLog.line("startup stage=game-import")
                staging.run()
                installation.stageForSteam(root, cancelled)
                launchFilesReady = SteamGameInstallation.isReadyToLaunch(root)
            }
            val game = SteamGameInstallation.steamGameDirectory(root).toFile().canonicalFile.toPath()
            LauncherLog.line("startup stage=files-ready complete=$launchFilesReady")
            if (!usesSteam && !launchFilesReady) throw IOException("Local game files are incomplete")
            if (cancelled.asBoolean) throw InterruptedException("Session preparation was cancelled")
            SessionCache.reap(root, app.noBackupFilesDir.resolve("reports"), legacy = false)
            val session = SessionCache.create(root)
            try {
                HuskRuntime.bindSession(root, session)
                return SteamDesktopSession(app, mode, cancelled, appData, root, session,
                    game, usesSteam, launchFilesReady, installation, libraries, accounts)
            } catch (failure: Exception) {
                SessionCache.release(session)
                throw failure
            }
        }
    }

    companion object {
        private const val TAG = "SteamDesktop"
        private val STEAM_SHUTDOWN = "steam -shutdown\n".toByteArray(Charsets.US_ASCII)

        internal fun prepareDirectGraphics(context: Context): String {
            if (!java.io.File(context.applicationInfo.nativeLibraryDir, "libpridroid_worker_egl_host.so").canExecute()) {
                return ""
            }
            return try {
                SteamRuntimeProvisioner.prepareDirectGraphics(context).toFile().canonicalPath
            } catch (failure: IOException) {
                Log.w(TAG, "Could not prepare direct graphics", failure)
                ""
            }
        }

        private fun syncLauncherResolution(runtime: Path, width: Int, height: Int) {
            // The game applies the Paradox launcher file after preferences.txt.
            val file = AtomicFile(runtime.resolve("profile/.Prison Architect/settings.txt").toFile())
            val settings = try {
                JSONObject(file.readFully().toString(Charsets.UTF_8)).also { settings ->
                    val graphics = settings.optJSONObject("Graphics") ?: JSONObject().also {
                        settings.put("Graphics", it)
                    }
                    val resolution = "${width}x$height"
                    if (graphics.optString("display_index") == "0" &&
                        graphics.optString("display_mode") == "windowed" &&
                        graphics.optString("windowed_resolution") == resolution
                    ) return
                    graphics.put("display_index", "0")
                    graphics.put("display_mode", "windowed")
                    graphics.put("windowed_resolution", resolution)
                }
            } catch (missing: FileNotFoundException) {
                if (file.baseFile.exists()) throw missing
                return
            } catch (invalid: JSONException) {
                Log.w(TAG, "Could not read Paradox launcher settings", invalid)
                return
            }

            val output = file.startWrite()
            try {
                output.write("$settings\n".toByteArray(Charsets.UTF_8))
                file.finishWrite(output)
            } catch (failure: IOException) {
                file.failWrite(output)
                throw failure
            }
        }
    }
}
