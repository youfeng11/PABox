package com.youfeng.pabox.di

import com.youfeng.pabox.data.AndroidLauncherRepository
import com.youfeng.pabox.data.AndroidReportRepository
import com.youfeng.pabox.data.AndroidStartupText
import com.youfeng.pabox.data.GamepadRepository
import com.youfeng.pabox.data.InputToolsRepository
import com.youfeng.pabox.data.LauncherRepository
import com.youfeng.pabox.data.ReportRepository
import com.youfeng.pabox.data.StartupHistory
import com.youfeng.pabox.data.StartupRepository
import com.youfeng.pabox.data.StartupText
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.data.settings.InstanceSettings
import com.youfeng.pabox.data.settings.LauncherPreferences
import com.youfeng.pabox.steam.install.SteamGameInstallation
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
internal annotation class ApplicationScope

@Module
@InstallIn(SingletonComponent::class)
internal interface RepositoryModule {
    @Binds fun launcher(repository: AndroidLauncherRepository): LauncherRepository
    @Binds fun reports(repository: AndroidReportRepository): ReportRepository
    @Binds fun gamepads(repository: InputToolsRepository): GamepadRepository
    @Binds fun startup(repository: StartupRepository): StartupHistory
    @Binds fun strings(text: AndroidStartupText): StartupText
}

@Module
@InstallIn(SingletonComponent::class)
internal object ApplicationModule {
    @Provides
    @Singleton
    @ApplicationScope
    fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Provides
    @Singleton
    fun instanceSettings(preferences: LauncherPreferences): InstanceSettings =
        InstanceSettings(SteamGameInstallation.SETTINGS_ID, preferences)

    @Provides
    @Singleton
    fun settings(instance: InstanceSettings): GameSettingsRepository = GameSettingsRepository.from(instance)
}
