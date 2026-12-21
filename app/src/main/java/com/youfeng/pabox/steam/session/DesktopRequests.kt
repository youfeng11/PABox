package com.youfeng.pabox.steam.session

import com.youfeng.pabox.domain.launch.CloudState
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.domain.launch.GameLaunchPolicy
import com.youfeng.pabox.domain.launch.SteamAccountState
import com.youfeng.pabox.steam.SteamClientPage

/** Commands are consumed by the session thread once, even if the view is recreated. */
internal sealed interface DesktopCommand {
    data class Launch(val account: SteamAccountState) : DesktopCommand
    data class Open(val destination: SteamClientPage, val workshopUrl: String? = null) : DesktopCommand
    data object ReturnHome : DesktopCommand
    data object RecheckSteam : DesktopCommand
}

internal data class DesktopRoute(
    val client: SteamClientPage? = null,
    val gameRequested: Boolean = false,
    val managingAccount: Boolean = false,
    val returnAfterLogin: Boolean = false,
    val returnToGame: Boolean = false,
    val waiting: String? = null,
) {
    fun admissionPhase(account: SteamAccountState): String? {
        if (client == null) return waiting
        if (managingAccount) return null
        return when (account) {
            SteamAccountState.VERIFYING -> "license-checking"
            SteamAccountState.REJECTED -> "account-rejected"
            SteamAccountState.VERIFY_FAILED -> "license-failed"
            else -> if (client == SteamClientPage.WORKSHOP && !account.canUseWorkshop) "account-required" else null
        }
    }

    fun displayPhase(phase: String, blocked: String?, installing: Boolean, exiting: Boolean): String = when {
        blocked != null -> blocked
        phase == "install" -> if (installing) "install" else "preparing"
        client != null && (phase == "workshop" || phase == "account" || phase == "game") -> client.phase
        exiting -> "game-exiting"
        client == null && gameRequested && (phase == "idle" || phase == "workshop" ||
            phase == "account" || phase == "steam-init-failed" || phase == "game-failed") -> "preparing"
        else -> phase
    }
}

/** Serializes UI requests and runtime observations without holding the lock during disk or X11 work. */
internal class DesktopRequests(private val now: () -> Long = System::nanoTime) {
    @Volatile var route = DesktopRoute()
        private set
    private var pending: DesktopCommand? = null
    private var lastPhase = ""
    private var waitingForAccount = false
    private var acceptOffline = false
    private var connectingSince: Long? = null
    private var retrySteamInit = false
    @Volatile private var playPending = false
    val awaitingLaunch get() = playPending
    @Volatile var installationAllowed = false
        private set

    @Synchronized
    fun start(mode: DesktopMode, account: SteamAccountState = SteamAccountState.STOPPED) {
        route = DesktopRoute()
        lastPhase = ""
        pending = null
        playPending = false
        request(mode, account)
    }

    @Synchronized
    fun request(mode: DesktopMode, account: SteamAccountState = SteamAccountState.STOPPED): DesktopRoute {
        require(mode != DesktopMode.IDLE) { "Prelaunch does not open an interactive page" }
        installationAllowed = mode == DesktopMode.INSTALL
        waitingForAccount = false
        acceptOffline = false
        connectingSince = null
        if (mode.runsGame()) {
            if (!route.gameRequested && lastPhase != "game") {
                playPending = true
                retrySteamInit = true
            }
            pending = null
            route = DesktopRoute(gameRequested = true)
        } else {
            playPending = false
            val page = if (mode == DesktopMode.ACCOUNT) SteamClientPage.ACCOUNT else SteamClientPage.WORKSHOP
            route = DesktopRoute(
                client = page,
                gameRequested = lastPhase == "game",
                managingAccount = page == SteamClientPage.ACCOUNT && account == SteamAccountState.REJECTED,
                returnAfterLogin = page == SteamClientPage.ACCOUNT && !account.hasAcceptedAccount,
            )
            pending = DesktopCommand.Open(page)
        }
        // Use this snapshot for the immediate UI transition. An observation on the
        // worker may close the login page before the main thread draws it.
        return route
    }

    @Synchronized
    fun workshopFromGame(url: String) {
        route = DesktopRoute(SteamClientPage.WORKSHOP, gameRequested = true, returnToGame = true)
        pending = DesktopCommand.Open(SteamClientPage.WORKSHOP, url)
    }

    @Synchronized
    fun switchAccount() {
        installationAllowed = false
        playPending = false
        waitingForAccount = false
        route = DesktopRoute(
            client = SteamClientPage.ACCOUNT, managingAccount = true, returnAfterLogin = true,
            gameRequested = lastPhase == "game", returnToGame = route.returnToGame,
        )
        pending = DesktopCommand.Open(SteamClientPage.ACCOUNT)
    }

    @Synchronized
    fun closeClient(): Boolean {
        val resumeGame = route.returnToGame && route.gameRequested
        route = DesktopRoute(gameRequested = route.gameRequested)
        pending = null
        waitingForAccount = false
        return resumeGame
    }

    @Synchronized
    fun playOffline() {
        if (playPending && route.waiting == "offline-choice") acceptOffline = true
    }

    @Synchronized
    fun retryConnection() {
        connectingSince = null
    }

    @Synchronized
    fun installationRequired(offline: Boolean) {
        if (route.gameRequested && route.client == null) {
            playPending = true
            route = route.copy(waiting = if (offline) "offline-install" else "install-required")
        }
    }

    @Synchronized
    fun cancelPending() {
        installationAllowed = false
        retrySteamInit = false
        if (playPending) route = DesktopRoute()
        playPending = false
        pending = null
    }

    @Synchronized
    fun observe(
        phase: String, account: SteamAccountState, cloud: CloudState = CloudState.IDLE,
    ): DesktopCommand? {
        val changed = lastPhase != phase
        lastPhase = phase
        if (phase == "game") installationAllowed = false
        val idle = phase == "idle" || phase == "game-failed" || phase == "steam-init-failed"
        // Retry a transient SDK startup failure once, in the same signed-in session.
        if (changed && phase == "steam-init-failed" && retrySteamInit && route.gameRequested &&
            !playPending && route.client == null && account == SteamAccountState.READY
        ) {
            retrySteamInit = false
            playPending = true
            route = route.copy(waiting = "license-checking")
            return DesktopCommand.RecheckSteam
        }
        if (changed && !playPending && (idle || phase == "account-required")) {
            val wasPlaying = route.gameRequested
            route = route.copy(gameRequested = false, returnToGame = false)
            if (wasPlaying && phase == "idle" && route.client == null) return DesktopCommand.ReturnHome
        }
        // Close a sign-in request once admission succeeds. An account page opened
        // while signed in stays available for management until the user signs out.
        if (route.client == SteamClientPage.ACCOUNT) {
            if (account == SteamAccountState.SIGNED_OUT && !route.returnAfterLogin) {
                route = route.copy(returnAfterLogin = true)
            } else if (route.returnAfterLogin && account.hasAcceptedAccount) {
                closeClient()
                return if (route.gameRequested) null else DesktopCommand.ReturnHome
            }
        }
        val available = idle || phase == "account" || phase == "workshop" || phase == "account-required"
        if (playPending && available) {
            if (route.waiting == "install-required" || route.waiting == "offline-install") return null
            var wait = GameLaunchPolicy.waitingFor(account, cloud, acceptOffline, requireSteam = !retrySteamInit)
            if (wait == "connecting") {
                val time = now()
                val start = connectingSince ?: time.also { connectingSince = it }
                if (time - start >= 30_000_000_000L) wait = "connection-timeout"
            } else connectingSince = null
            if (route.waiting != wait) route = route.copy(waiting = wait)
            if (wait != null) return null
            playPending = false
            return DesktopCommand.Launch(account)
        }
        if (route.client == SteamClientPage.WORKSHOP) {
            if (!account.canUseWorkshop) {
                waitingForAccount = true
                return null
            }
            if (waitingForAccount && pending == null) pending = DesktopCommand.Open(SteamClientPage.WORKSHOP)
            waitingForAccount = false
        }
        if (!available && !(phase == "game" && pending is DesktopCommand.Open)) return null
        return pending.also { pending = null }
    }
}
