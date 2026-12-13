package com.youfeng.pabox.steam.account

internal enum class SteamLicenseResult { OWNED, OWNED_OFFLINE, NOT_OWNED, UNAVAILABLE }

/** Authentication is not admission: a matching license verdict is required for each login epoch. */
internal class SteamAccountAdmission {
    private var verifiedVersion = -1L
    private var verdict = SteamLicenseResult.UNAVAILABLE

    fun state(auth: SteamAccountState, version: Long): SteamAccountState {
        if (auth != SteamAccountState.READY && auth != SteamAccountState.OFFLINE) return auth
        if (version != verifiedVersion) return SteamAccountState.VERIFYING
        return when (verdict) {
            SteamLicenseResult.OWNED -> auth
            SteamLicenseResult.OWNED_OFFLINE -> SteamAccountState.OFFLINE
            SteamLicenseResult.NOT_OWNED -> SteamAccountState.REJECTED
            SteamLicenseResult.UNAVAILABLE -> SteamAccountState.VERIFY_FAILED
        }
    }
    fun complete(version: Long, result: SteamLicenseResult) { verifiedVersion = version; verdict = result }
    fun retry() { verifiedVersion = -1L }

    companion object {
        fun parseReply(text: String, request: String): SteamLicenseResult? {
            val fields = text.trim().split(' ')
            if (fields.size != 2 || fields[0] != request) return null
            return when (fields[1]) {
                "owned" -> SteamLicenseResult.OWNED
                "owned-offline" -> SteamLicenseResult.OWNED_OFFLINE
                "not-owned" -> SteamLicenseResult.NOT_OWNED
                "unavailable" -> SteamLicenseResult.UNAVAILABLE
                else -> null
            }
        }
    }
}

/** Workshop needs an online account with verified ownership. */
internal val SteamAccountState.canUseWorkshop: Boolean get() = this == SteamAccountState.READY

internal val SteamAccountState.hasAcceptedAccount: Boolean
    get() = this == SteamAccountState.READY || this == SteamAccountState.OFFLINE
