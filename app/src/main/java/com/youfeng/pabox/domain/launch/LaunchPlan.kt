package com.youfeng.pabox.domain.launch

/** Resolve the primary action once for both the rendered button and its click. */
internal enum class LaunchPlan(val destination: DesktopMode?) {
    Unpack(DesktopMode.GAME),
    Local(DesktopMode.GAME),
    Online(DesktopMode.GAME),
    Offline(DesktopMode.GAME),
    Connecting(DesktopMode.GAME),
    SignIn(DesktopMode.ACCOUNT),
    Reconnect(DesktopMode.ACCOUNT),
    SwitchAccount(DesktopMode.ACCOUNT),
    Retry(null),
    Install(DesktopMode.INSTALL),
    Register(DesktopMode.INSTALL),
    Resume(DesktopMode.INSTALL);

    companion object {
        fun resolve(files: GameAvailability, account: SteamAccountState): LaunchPlan {
            val localFiles = files == GameAvailability.BUNDLED || files.readyFor(online = false)
            return when (account) {
                SteamAccountState.READY -> when (files) {
                    GameAvailability.REGISTERED -> Online
                    GameAvailability.BUNDLED, GameAvailability.LOCAL -> Register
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
