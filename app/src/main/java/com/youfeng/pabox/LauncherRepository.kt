package com.youfeng.pabox

import android.content.Context
import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

internal interface LauncherRepository {
    val account: StateFlow<SteamAccountState>
    fun retryLicense()
    suspend fun installed(): Boolean
    suspend fun cover(language: String): Bitmap?
}

internal class AndroidLauncherRepository(private val app: Context) : LauncherRepository {
    private val installation = SteamGameInstallation()
    override val account = SteamAccountSession.state
    override fun retryLicense() = SteamAccountSession.retryLicense()
    override suspend fun installed() = withContext(Dispatchers.IO) { installation.isReady(app) }
    override suspend fun cover(language: String) = SteamCoverArtwork.load(app, language)
}
