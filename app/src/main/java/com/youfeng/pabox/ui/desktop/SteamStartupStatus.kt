package com.youfeng.pabox.ui.desktop

import com.youfeng.pabox.R
import com.youfeng.pabox.data.StartupHistory
import com.youfeng.pabox.data.StartupText
import com.youfeng.pabox.steam.install.SteamProgressEstimate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Updates the startup estimate only while the waiting screen is visible. */
internal class SteamStartupStatus(
    private val text: StartupText,
    private val history: StartupHistory,
    private val scope: CoroutineScope,
    private val display: (SteamStatusCard?) -> Unit,
    launchingGame: Boolean
) {
    enum class Stage {
        RUNTIME, ARCHIVE, STEAM, UPDATE, EXTRACT, DOWNLOAD_GAME, DOWNLOAD_RUNTIME, VERIFY_INSTALL,
        STAGE_INSTALL, FINISH_INSTALL, SYNC_SAVES, PREPARE_GAME, GAME;

        fun hasHistory(): Boolean = this == STEAM || this == GAME
    }

    private val progress = SteamProgressEstimate()
    private var ticker: Job? = null
    private var stage: Stage? = null
    private var message = ""
    private var displayedProgress: Float? = null
    private var startedAt = 0L
    private var typicalDuration = 0L
    private var recorded = false
    private var showFirstLaunchHint = launchingGame && history.firstLaunch()

    fun gameShown() {
        if (!showFirstLaunchHint) return
        showFirstLaunchHint = false
        history.markShown()
    }

    fun show(next: Stage, title: String, percent: Int, estimate: Boolean = true) {
        val now = history.now()
        if (stage != next) {
            stage = next
            startedAt = now
            progress.reset()
            recorded = false
            typicalDuration = if (next.hasHistory()) history.typicalDuration(next.name) else 0L
        }
        message = title
        displayedProgress = percent.takeIf { it >= 0 }?.coerceAtMost(100)?.div(100f)
        if (estimate && percent >= 0) progress.update(percent, now)
        render()
        if (ticker?.isActive != true) ticker = scope.launch {
            while (stage != null) {
                delay(1000)
                render()
            }
        }
    }

    fun complete(completed: Stage) {
        if (stage != completed || !completed.hasHistory() || recorded) return
        recorded = true
        history.record(completed.name, history.now() - startedAt)
    }

    fun show(next: Stage, title: Int) = show(next, text.getString(title), -1)

    fun hide() {
        stage = null
        ticker?.cancel()
        ticker = null
        display(null)
    }

    fun showMessage(message: Int, waiting: Boolean = true) {
        hide()
        display(SteamStatusCard(text.getString(message), waiting = waiting))
    }

    private fun render() {
        val current = stage ?: return
        val now = history.now()
        val remainingMillis = if (current.hasHistory()) {
            typicalDuration - (now - startedAt)
        } else {
            progress.remainingMillis(now)
        }
        val details = if (remainingMillis > 0) {
            val seconds = TimeUnit.MILLISECONDS.toSeconds(remainingMillis + 999)
            if (seconds >= 60) {
                val minutes = ((seconds + 59) / 60).toInt()
                text.quantity(R.plurals.steam_startup_minutes, minutes)
            } else {
                val approximate = ((seconds + 4) / 5).toInt() * 5
                text.quantity(R.plurals.steam_startup_seconds, approximate)
            }
        } else {
            val seconds = TimeUnit.MILLISECONDS.toSeconds(now - startedAt)
            text.getString(R.string.steam_startup_elapsed, text.elapsed(seconds))
        }
        display(SteamStatusCard(
            title = message,
            detail = "$details\n${text.getString(R.string.steam_wait)}",
            hint = if (showFirstLaunchHint) text.getString(R.string.steam_first_game_start_hint) else null,
            progress = displayedProgress,
            progressStage = current,
        ))
    }
}
