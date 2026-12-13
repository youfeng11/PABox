package com.youfeng.pabox.steam

/** Explicit client destinations sharing the same container and credentials. */
internal enum class SteamClientPage(val request: String, val phase: String) {
    ACCOUNT("open-account", "account"), WORKSHOP("open-workshop", "workshop")
}
