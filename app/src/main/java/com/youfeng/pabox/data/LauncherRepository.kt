package com.youfeng.pabox.data

import android.content.Context
import com.youfeng.pabox.di.IoDispatcher
import com.youfeng.pabox.domain.launch.GameAvailability
import com.youfeng.pabox.domain.launch.SteamAccountState
import com.youfeng.pabox.steam.account.SteamAccountSession
import com.youfeng.pabox.steam.install.SteamGameInstallation
import com.youfeng.pabox.steam.runtime.SteamRuntimeProvisioner
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

internal interface LauncherRepository {
    val account: StateFlow<SteamAccountState>
    suspend fun hasSteamClient(): Boolean
    fun retryLicense()
    suspend fun availability(): GameAvailability
}

@Singleton
internal class AndroidLauncherRepository @Inject constructor(
    @param:ApplicationContext private val app: Context,
    @param:IoDispatcher private val io: CoroutineDispatcher,
    private val accounts: SteamAccountSession,
    private val installation: SteamGameInstallation,
) : LauncherRepository {
    override val account = accounts.state
    override suspend fun hasSteamClient() = withContext(io) {
        SteamRuntimeProvisioner.hasClient(SteamRuntimeProvisioner.location(app))
    }
    override fun retryLicense() = accounts.retryLicense()
    override suspend fun availability() = withContext(io) { installation.availability() }
}
