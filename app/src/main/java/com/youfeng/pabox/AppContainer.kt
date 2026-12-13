package com.youfeng.pabox

import android.app.Application
import com.youfeng.pabox.data.AndroidLauncherRepository
import com.youfeng.pabox.data.AndroidStartupText
import com.youfeng.pabox.data.InputToolsRepository
import com.youfeng.pabox.data.StartupRepository
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.data.settings.InstanceSettings
import com.youfeng.pabox.steam.SteamSessionRepository
import com.youfeng.pabox.steam.install.SteamGameInstallation

/** Process-scoped dependencies shared by the launcher, the desktop and input tools. */
internal class AppContainer(app: Application) {
    private val instance = InstanceSettings(SteamGameInstallation.DIRECTORY)
    val settings = GameSettingsRepository.from(instance)
    val inputTools = InputToolsRepository(app)
    val launcher = AndroidLauncherRepository(app)
    val startup = StartupRepository(app)
    val strings = AndroidStartupText(app)
    val sessions = SteamSessionRepository(app, instance)
}
