package com.youfeng.pabox.data

import android.content.Context
import android.os.SystemClock
import android.text.format.DateUtils
import androidx.core.content.edit
import com.youfeng.pabox.steam.install.SteamProgressEstimate
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** History of completed launch stages. No partial attempts are persisted. */
internal interface StartupHistory {
    fun now(): Long
    fun firstLaunch(): Boolean
    fun markShown()
    fun typicalDuration(key: String): Long
    fun record(key: String, millis: Long)
}

@Singleton
internal class StartupRepository @Inject constructor(@ApplicationContext context: Context) : StartupHistory {
    private val times = context.getSharedPreferences("steam_startup_times", Context.MODE_PRIVATE)
    override fun now() = SystemClock.elapsedRealtime()
    override fun firstLaunch() = !times.getBoolean("game_shown", times.getLong("GAME_latest", 0) > 0)
    override fun markShown() {
        times.edit { putBoolean("game_shown", true) }
    }
    override fun typicalDuration(key: String) = SteamProgressEstimate.typicalDuration(
        times.getLong("${key}_latest", 0), times.getLong("${key}_previous", 0), times.getLong("${key}_earlier", 0)
    )
    override fun record(key: String, millis: Long) {
        times.edit {
            putLong("${key}_earlier", times.getLong("${key}_previous", 0))
            putLong("${key}_previous", times.getLong("${key}_latest", 0))
            putLong("${key}_latest", millis)
        }
    }
}

internal interface StartupText {
    fun getString(id: Int, vararg args: Any): String
    fun quantity(id: Int, count: Int): String
    fun elapsed(seconds: Long): String
}

@Singleton
internal class AndroidStartupText @Inject constructor(@param:ApplicationContext private val app: Context) : StartupText {
    override fun getString(id: Int, vararg args: Any) =
        if (args.isEmpty()) app.getString(id) else app.getString(id, *args)
    override fun quantity(id: Int, count: Int) = app.resources.getQuantityString(id, count, count)
    override fun elapsed(seconds: Long) = DateUtils.formatElapsedTime(seconds)
}
