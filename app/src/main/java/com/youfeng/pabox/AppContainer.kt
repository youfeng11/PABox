package com.youfeng.pabox

import android.app.Application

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
