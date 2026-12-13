package com.youfeng.pabox.ui.desktop

import com.youfeng.pabox.steam.account.SteamAccountState

/** Only a confirmed sign-out starts a local game. A pending login must not lose Steam features. */
internal object GameLaunchPolicy {
    fun waitingFor(account: SteamAccountState, cloudBusy: Boolean, allowOffline: Boolean): String? = when (account) {
        SteamAccountState.SIGNED_OUT -> null
        SteamAccountState.OFFLINE -> if (allowOffline) null else "offline-choice"
        SteamAccountState.READY -> if (cloudBusy) "syncing-saves" else null
        SteamAccountState.VERIFYING -> "license-checking"
        SteamAccountState.REJECTED -> "account-rejected"
        SteamAccountState.VERIFY_FAILED -> "license-failed"
        SteamAccountState.FAILED -> "account-required"
        SteamAccountState.STARTING, SteamAccountState.STOPPED, SteamAccountState.CONNECTING -> "connecting"
    }
}
