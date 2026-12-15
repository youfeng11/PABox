package com.youfeng.pabox.ui.desktop

import com.youfeng.pabox.steam.install.SteamCloudSync
import com.youfeng.pabox.steam.install.SteamInstallProgress

/** Session-thread state for installation, including a pending Steam cloud sync. */
internal class DesktopInstallation(waiting: Boolean) {
    var waiting = waiting
        private set
    private var registered = false
    private var nextCheck = 0L
    private var previous: SteamInstallProgress.Status? = null

    fun begin(installed: Boolean) {
        waiting = !installed
        registered = false
        previous = null
        nextCheck = 0L
    }

    fun poll(phase: String, now: Long, isRegistered: () -> Boolean): Boolean {
        if (!waiting || phase != "install" || now < nextCheck) return false
        registered = isRegistered()
        return true
    }

    fun syncing(phase: String) = waiting && phase == "install" && registered

    sealed interface Update {
        data object Prepare : Update
        data class Progress(val status: SteamInstallProgress.Status) : Update
    }

    fun update(
        now: Long, cloud: SteamCloudSync.Status, resumed: Boolean, progress: () -> SteamInstallProgress.Status,
    ): Update? {
        if (!waiting || cloud == SteamCloudSync.Status.STALLED) return null
        nextCheck = now + 1000L
        val status = when {
            !registered -> progress()
            cloud == SteamCloudSync.Status.DOWNLOADING ->
                SteamInstallProgress.Status(SteamInstallProgress.Phase.SYNCING_SAVES, -1)
            resumed -> {
                waiting = false
                return Update.Prepare
            }
            else -> SteamInstallProgress.Status(SteamInstallProgress.Phase.FINISHING, -1)
        }
        if (previous == status) return null
        previous = status
        return Update.Progress(status)
    }
}
