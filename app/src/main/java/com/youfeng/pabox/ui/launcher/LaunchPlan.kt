package com.youfeng.pabox.ui.launcher

import com.youfeng.pabox.R
import com.youfeng.pabox.steam.account.SteamAccountState
import com.youfeng.pabox.steam.install.GameAvailability

/** One decision drives both the primary button and its destination. */
internal enum class LaunchPlan(val label: Int, val detail: Int, val destination: DesktopDestination?) {
    Unpack(R.string.steam_play, R.string.game_first_launch, DesktopDestination.Play),
    Local(R.string.steam_play, R.string.steam_ready, DesktopDestination.Play),
    Online(R.string.steam_play, R.string.game_online_ready, DesktopDestination.Play),
    Offline(R.string.steam_play, R.string.game_offline_ready, DesktopDestination.Play),
    Connecting(R.string.steam_play, R.string.steam_account_connecting, DesktopDestination.Play),
    SignIn(R.string.game_sign_in, R.string.game_sign_in_required, DesktopDestination.Account),
    Reconnect(R.string.steam_account_open, R.string.game_reconnect, DesktopDestination.Account),
    SwitchAccount(R.string.steam_account_switch, R.string.steam_account_rejected, DesktopDestination.Account),
    Retry(R.string.steam_account_retry, R.string.steam_account_verify_failed, null),
    Install(R.string.steam_install_consent, R.string.steam_first_install_terms, DesktopDestination.Install),
    Register(R.string.game_sync_play, R.string.game_sync_terms, DesktopDestination.Install),
    Resume(R.string.game_resume_install, R.string.game_resume_terms, DesktopDestination.Install);

    companion object {
        fun resolve(files: GameAvailability, account: SteamAccountState): LaunchPlan {
            val localFiles = files == GameAvailability.BUNDLED || files.readyFor(online = false)
            return when (account) {
                SteamAccountState.READY -> when (files) {
                    GameAvailability.REGISTERED -> Online
                    GameAvailability.BUNDLED, GameAvailability.IMPORTED -> Register
                    GameAvailability.INCOMPLETE -> Resume
                    GameAvailability.MISSING -> Install
                }
                SteamAccountState.OFFLINE -> if (localFiles) Offline else Reconnect
                SteamAccountState.REJECTED -> SwitchAccount
                SteamAccountState.VERIFY_FAILED -> Retry
                SteamAccountState.FAILED -> Reconnect
                SteamAccountState.STARTING, SteamAccountState.CONNECTING, SteamAccountState.VERIFYING ->
                    if (localFiles) Connecting else SignIn
                SteamAccountState.SIGNED_OUT, SteamAccountState.STOPPED -> when {
                    files == GameAvailability.BUNDLED -> Unpack
                    localFiles -> Local
                    else -> SignIn
                }
            }
        }
    }
}
