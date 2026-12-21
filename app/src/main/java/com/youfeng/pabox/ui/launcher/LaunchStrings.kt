package com.youfeng.pabox.ui.launcher

import androidx.annotation.StringRes
import com.youfeng.pabox.R
import com.youfeng.pabox.domain.launch.LaunchPlan

@get:StringRes
internal val LaunchPlan.label: Int
    get() = when (this) {
        LaunchPlan.Unpack, LaunchPlan.Local, LaunchPlan.Online, LaunchPlan.Offline, LaunchPlan.Connecting -> R.string.steam_play
        LaunchPlan.SignIn -> R.string.game_sign_in
        LaunchPlan.Reconnect -> R.string.steam_account_open
        LaunchPlan.SwitchAccount -> R.string.steam_account_switch
        LaunchPlan.Retry -> R.string.steam_account_retry
        LaunchPlan.Install -> R.string.steam_install_consent
        LaunchPlan.Register -> R.string.game_sync_play
        LaunchPlan.Resume -> R.string.game_resume_install
    }

@get:StringRes
internal val LaunchPlan.detail: Int
    get() = when (this) {
        LaunchPlan.Unpack -> R.string.game_first_launch
        LaunchPlan.Local -> R.string.steam_ready
        LaunchPlan.Online -> R.string.game_online_ready
        LaunchPlan.Offline -> R.string.game_offline_ready
        LaunchPlan.Connecting -> R.string.steam_account_connecting
        LaunchPlan.SignIn -> R.string.game_sign_in_required
        LaunchPlan.Reconnect -> R.string.game_reconnect
        LaunchPlan.SwitchAccount -> R.string.steam_account_rejected
        LaunchPlan.Retry -> R.string.steam_account_verify_failed
        LaunchPlan.Install -> R.string.steam_first_install_terms
        LaunchPlan.Register -> R.string.game_sync_terms
        LaunchPlan.Resume -> R.string.game_resume_terms
    }
