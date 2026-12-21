package com.youfeng.pabox.ui.common

import com.youfeng.pabox.R
import com.youfeng.pabox.domain.launch.SteamAccountState

/** Presentation strings shared by the sign-in entry and account management in Settings. */
internal val SteamAccountState.summaryResource: Int
    get() = when (this) {
        SteamAccountState.STOPPED -> R.string.steam_account_stopped
        SteamAccountState.STARTING -> R.string.steam_account_starting
        SteamAccountState.SIGNED_OUT -> R.string.steam_account_signed_out
        SteamAccountState.CONNECTING -> R.string.steam_account_connecting
        SteamAccountState.READY -> R.string.steam_account_ready
        SteamAccountState.OFFLINE -> R.string.steam_account_offline
        SteamAccountState.FAILED -> R.string.steam_account_failed
        SteamAccountState.VERIFYING -> R.string.steam_account_verifying
        SteamAccountState.REJECTED -> R.string.steam_account_rejected
        SteamAccountState.VERIFY_FAILED -> R.string.steam_account_verify_failed
    }
