package com.youfeng.pabox.steam.session

import com.youfeng.pabox.data.settings.CpuTopology
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.steam.SteamDesktopSession
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

internal data class CpuPlan(val steam: Long, val game: Long, val main: Long)

internal class CpuPolicy(private val cpu: CpuTopology) {
    private var previous = CpuPlan(0, 0, 0)
    private var wasPlaying = false
    private var wasResumed = false

    // A zero in the change set skips that process. Explicitly restore all
    // cores when leaving a restriction, without widening untouched threads.
    fun update(
        settings: GameSettings, steamReady: Boolean, running: Boolean, playing: Boolean, resumed: Boolean = true,
    ): CpuPlan? {
        // Android may move the task into a restricted cpuset in the background.
        // Reassert manual masks on return even if the preference did not change.
        val restoreGame = playing && !wasPlaying
        val restoreSteam = resumed && !wasResumed
        wasPlaying = playing
        wasResumed = resumed
        val steam = cpu.custom(settings.steamCpus)
        val game = cpu.custom(settings.gameCpus)
        val next = CpuPlan(
            steam = when {
                !steamReady -> 0L
                steam != 0L -> steam
                playing && cpu.steamBackground != cpu.all -> cpu.steamBackground
                else -> 0L
            },
            game = if (running) game else 0L,
            main = if (playing && game == 0L && cpu.gameMain != cpu.all) cpu.gameMain else 0L,
        )
        val old = previous
        if (old == next && !restoreGame && !restoreSteam) return null
        previous = next
        fun change(from: Long, to: Long) = when {
            from == to -> 0L
            to == 0L -> cpu.all
            else -> to
        }
        val delta = CpuPlan(
            when {
                !steamReady -> 0L
                restoreSteam && steam != 0L -> steam
                else -> change(old.steam, next.steam)
            },
            when {
                !running -> 0L
                restoreGame && game != 0L -> game
                else -> change(old.game, next.game)
            },
            if (running && game == 0L) change(old.main, next.main) else 0L,
        )
        return delta.takeUnless { it.steam == 0L && it.game == 0L && it.main == 0L }
    }
}

/** Serialize changes off the X11 capture thread. Never queue work per frame. */
internal class CpuScheduling(
    private val session: SteamDesktopSession,
    io: CoroutineDispatcher,
) : AutoCloseable {
    private val policy = CpuPolicy(CpuTopology.device)
    private val changes = Channel<CpuPlan>(Channel.UNLIMITED)
    private var steamReady = false
    private var gameReady = false
    private val worker = CoroutineScope(io).launch {
        for (plan in changes) {
            try {
                session.applyCpuPlan(plan)
            } catch (_: IOException) {
                session.recordStartup("cpu=unavailable")
            }
        }
    }

    fun update(settings: GameSettings, running: Boolean, playing: Boolean, resumed: Boolean) {
        if (!steamReady && session.usesSteam && (playing || settings.steamCpus != 0L)) {
            steamReady = Files.isRegularFile(session.directory.resolve("steam-main.pid"))
        }
        // The shell publishes the game phase before the worker PID exists.
        gameReady = running && (gameReady || playing)
        policy.update(settings, steamReady, gameReady, playing, resumed)?.let { changes.trySend(it) }
    }

    override fun close() {
        changes.close()
        worker.cancel()
    }
}
