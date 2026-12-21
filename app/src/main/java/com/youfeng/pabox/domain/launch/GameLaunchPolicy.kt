package com.youfeng.pabox.domain.launch

/** Only a confirmed sign-out starts a local game. A pending login must not lose Steam features. */
internal object GameLaunchPolicy {
    fun waitingFor(
        account: SteamAccountState, cloud: CloudState, allowOffline: Boolean, requireSteam: Boolean,
    ): String? = when (account) {
        SteamAccountState.SIGNED_OUT -> if (requireSteam) "account-required" else null
        SteamAccountState.OFFLINE -> if (allowOffline) null else "offline-choice"
        SteamAccountState.READY -> when (cloud) {
            CloudState.IDLE -> null
            CloudState.DOWNLOADING -> "syncing-saves"
            CloudState.STALLED -> "cloud-stalled"
        }
        SteamAccountState.VERIFYING -> "license-checking"
        SteamAccountState.REJECTED -> "account-rejected"
        SteamAccountState.VERIFY_FAILED -> "license-failed"
        SteamAccountState.FAILED -> "account-required"
        SteamAccountState.STARTING, SteamAccountState.STOPPED, SteamAccountState.CONNECTING -> "connecting"
    }
}
