package com.youfeng.pabox.domain.launch

/** Only READY represents a verified, online account. */
internal enum class SteamAccountState {
    STOPPED, STARTING, SIGNED_OUT, CONNECTING, READY, OFFLINE, FAILED, VERIFYING, REJECTED, VERIFY_FAILED;

    val canUseWorkshop get() = this == READY
    val hasAcceptedAccount get() = this == READY || this == OFFLINE
}

internal enum class GameAvailability {
    MISSING, BUNDLED, LOCAL, INCOMPLETE, REGISTERED;

    fun readyFor(online: Boolean): Boolean = this == REGISTERED || (!online && this == LOCAL)
}

internal enum class CloudState { IDLE, DOWNLOADING, STALLED }

/** Shared by the launcher and the session worker. IDLE is reserved for prelaunch. */
internal enum class DesktopMode {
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
