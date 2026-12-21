package com.youfeng.pabox.steam.session

import com.youfeng.pabox.steam.install.SteamInstallProgress

/** Low-frequency observations from one worker. The UI owns navigation and user-visible state. */
internal sealed interface DesktopUpdate {
    data class RuntimeProgress(val percent: Int) : DesktopUpdate
    data object Staging : DesktopUpdate
    data object StartingSteam : DesktopUpdate
    data class Connected(val width: Int, val height: Int) : DesktopUpdate
    data class Screen(val route: DesktopRoute, val presentation: DesktopWindows.Presentation) : DesktopUpdate
    data class Avatar(val mode: Int) : DesktopUpdate
    data class Workshop(val url: String) : DesktopUpdate
    data class Archive(val name: String) : DesktopUpdate
    data class InstallProgress(val status: SteamInstallProgress.Status) : DesktopUpdate
    data object GameFailed : DesktopUpdate
    data object ReturnHome : DesktopUpdate
    data object Stopped : DesktopUpdate
    data class Failed(val clientDownload: Boolean, val serious: Boolean) : DesktopUpdate
}
