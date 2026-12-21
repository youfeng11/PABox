package com.youfeng.pabox.di

import com.youfeng.pabox.data.AndroidLauncherRepository
import com.youfeng.pabox.data.AndroidReportRepository
import com.youfeng.pabox.data.AndroidStartupText
import com.youfeng.pabox.data.DataStoreGamepadRepository
import com.youfeng.pabox.data.GamepadRepository
import com.youfeng.pabox.data.LauncherRepository
import com.youfeng.pabox.data.ReportRepository
import com.youfeng.pabox.data.StartupHistory
import com.youfeng.pabox.data.StartupRepository
import com.youfeng.pabox.data.StartupText
import com.youfeng.pabox.data.settings.GameSettingsRepository
import com.youfeng.pabox.data.settings.InstanceSettings
import com.youfeng.pabox.data.settings.LauncherPreferences
import com.youfeng.pabox.data.settings.PreferenceFiles
import com.youfeng.pabox.data.settings.SettingsLoader
import com.youfeng.pabox.steam.install.SteamGameInstallation
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Qualifier
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

@Qualifier
@Retention(AnnotationRetention.BINARY)
internal annotation class ApplicationScope

@Qualifier
@Retention(AnnotationRetention.BINARY)
internal annotation class IoDispatcher

@Qualifier
@Retention(AnnotationRetention.BINARY)
internal annotation class ComputationDispatcher

@Module
@InstallIn(SingletonComponent::class)
internal interface RepositoryModule {
    @Binds fun launcher(repository: AndroidLauncherRepository): LauncherRepository
    @Binds fun reports(repository: AndroidReportRepository): ReportRepository
    @Binds fun settingsLoader(files: PreferenceFiles): SettingsLoader
    @Binds fun gamepads(repository: DataStoreGamepadRepository): GamepadRepository
    @Binds fun startup(repository: StartupRepository): StartupHistory
    @Binds fun strings(text: AndroidStartupText): StartupText
}

@Module
@InstallIn(SingletonComponent::class)
internal object ApplicationModule {
    @Provides @IoDispatcher fun ioDispatcher(): CoroutineDispatcher = Dispatchers.IO
    @Provides @ComputationDispatcher fun computationDispatcher(): CoroutineDispatcher = Dispatchers.Default

    @Provides
    @Singleton
    @ApplicationScope
    fun applicationScope(@IoDispatcher io: CoroutineDispatcher): CoroutineScope = CoroutineScope(SupervisorJob() + io)

    @Provides
    @Singleton
    fun launcherPreferences(files: PreferenceFiles): LauncherPreferences = LauncherPreferences(files.launcher)

    @Provides
    @Singleton
    fun instanceSettings(preferences: LauncherPreferences): InstanceSettings =
        InstanceSettings(SteamGameInstallation.SETTINGS_ID, preferences)

    @Provides
    @Singleton
    fun settings(instance: InstanceSettings): GameSettingsRepository = GameSettingsRepository.from(instance)
}
