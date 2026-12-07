package com.youfeng.pabox

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.format.DateUtils
import java.util.concurrent.TimeUnit
import java.util.function.Consumer

/** Updates the startup estimate only while the waiting screen is visible. */
class SteamStartupStatus(
    private val context: Context,
    private val display: Consumer<SteamStatusCard?>,
    launchingGame: Boolean
) {
    enum class Stage {
        RUNTIME, ARCHIVE, STEAM, UPDATE, EXTRACT, DOWNLOAD_GAME, VERIFY_INSTALL,
        STAGE_INSTALL, FINISH_INSTALL, SYNC_SAVES, PREPARE_GAME, GAME;

        fun hasHistory(): Boolean = this == STEAM || this == GAME
    }

    private val handler = Handler(Looper.getMainLooper())
    private val phaseTimes = context.getSharedPreferences("steam_startup_times", Context.MODE_PRIVATE)
    private val progress = SteamProgressEstimate()
    private val update = Runnable(::render)
    private var stage: Stage? = null
    private var message = ""
    private var displayedProgress: Float? = null
    private var startedAt = 0L
    private var typicalDuration = 0L
    private var recorded = false
    private var showFirstLaunchHint: Boolean

    init {
        if (launchingGame && !phaseTimes.contains(GAME_SHOWN)) {
            val previouslyStarted = phaseTimes.getLong("GAME_latest", 0) > 0
            phaseTimes.edit().putBoolean(GAME_SHOWN, previouslyStarted).apply()
        }
        showFirstLaunchHint = launchingGame && !phaseTimes.getBoolean(GAME_SHOWN, false)
    }

    fun gameShown() {
        if (!showFirstLaunchHint) return
        showFirstLaunchHint = false
        phaseTimes.edit().putBoolean(GAME_SHOWN, true).apply()
    }

    fun show(next: Stage, title: String, percent: Int, estimate: Boolean = true) {
        val now = SystemClock.elapsedRealtime()
        if (stage != next) {
            stage = next
            startedAt = now
            progress.reset()
            recorded = false
            typicalDuration = if (next.hasHistory()) {
                SteamProgressEstimate.typicalDuration(
                    phaseTimes.getLong("${next.name}_latest", 0),
                    phaseTimes.getLong("${next.name}_previous", 0),
                    phaseTimes.getLong("${next.name}_earlier", 0)
                )
            } else {
                0L
            }
        }
        message = title
        displayedProgress = percent.takeIf { it >= 0 }?.coerceAtMost(100)?.div(100f)
        if (estimate && percent >= 0) progress.update(percent, now)
        render()
    }

    fun complete(completed: Stage) {
        if (stage != completed || !completed.hasHistory() || recorded) return
        recorded = true
        val key = completed.name
        phaseTimes.edit()
            .putLong("${key}_earlier", phaseTimes.getLong("${key}_previous", 0))
            .putLong("${key}_previous", phaseTimes.getLong("${key}_latest", 0))
            .putLong("${key}_latest", SystemClock.elapsedRealtime() - startedAt)
            .apply()
    }

    fun show(next: Stage, title: Int) = show(next, context.getString(title), -1)

    fun hide() {
        stage = null
        handler.removeCallbacks(update)
        display.accept(null)
    }

    fun showMessage(message: Int, waiting: Boolean = true) {
        hide()
        display.accept(SteamStatusCard(context.getString(message), waiting = waiting))
    }

    private fun render() {
        handler.removeCallbacks(update)
        val current = stage ?: return
        val now = SystemClock.elapsedRealtime()
        val remainingMillis = if (current.hasHistory()) {
            typicalDuration - (now - startedAt)
        } else {
            progress.remainingMillis(now)
        }
        val details = if (remainingMillis > 0) {
            val seconds = TimeUnit.MILLISECONDS.toSeconds(remainingMillis + 999)
            if (seconds >= 60) {
                val minutes = ((seconds + 59) / 60).toInt()
                context.resources.getQuantityString(R.plurals.steam_startup_minutes, minutes, minutes)
            } else {
                val approximate = ((seconds + 4) / 5).toInt() * 5
                context.resources.getQuantityString(R.plurals.steam_startup_seconds, approximate, approximate)
            }
        } else {
            val seconds = TimeUnit.MILLISECONDS.toSeconds(now - startedAt)
            context.getString(R.string.steam_startup_elapsed, DateUtils.formatElapsedTime(seconds))
        }
        display.accept(SteamStatusCard(
            title = message,
            detail = "$details\n${context.getString(R.string.steam_wait)}",
            hint = if (showFirstLaunchHint) context.getString(R.string.steam_first_game_start_hint) else null,
            progress = displayedProgress,
        ))
        handler.postDelayed(update, 1000)
    }

    companion object {
        private const val GAME_SHOWN = "game_shown"
    }
}
