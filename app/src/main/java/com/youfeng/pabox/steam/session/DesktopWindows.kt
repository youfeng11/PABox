package com.youfeng.pabox.steam.session

import com.youfeng.pabox.steam.GameOutput

/** One per desktop session. Only the capture thread reads or updates the focus cache. */
internal class DesktopWindows(
    private val usesSteam: Boolean,
    private val foregroundSteam: (prioritizeDialog: Boolean) -> Boolean,
    private val foregroundGame: (directFrame: Boolean) -> Boolean,
    private val hideSteam: () -> Unit,
    private val hideCursor: (Boolean) -> Unit,
) {
    data class Presentation(val visible: Boolean, val game: Boolean, val phase: String)

    private var steamHidden = false
    private var focusedPage: String? = null
    private var nextFocusCheck = 0L
    private var shownGame = false

    fun present(
        now: Long,
        phase: String,
        route: DesktopRoute,
        admission: String?,
        installing: Boolean,
        resumed: Boolean,
        gpuFrame: Boolean,
    ): Presentation {
        val client = route.client != null
        val game = !client && phase == "game"
        val steam = (client && phase in clientPhases) || (installing && phase == "install-confirm")
        val visible = when {
            !resumed || admission != null -> false
            steam -> {
                if (focusedPage == phase && now < nextFocusCheck) true
                else {
                    nextFocusCheck = now + 1_000L
                    foregroundSteam(phase == "install-confirm")
                }
            }
            // SDL can map the input window before the first GPU buffer arrives.
            game -> GameOutput.ready(foregroundGame(gpuFrame), gpuFrame)
            else -> false
        }
        focusedPage = phase.takeIf { steam && visible }
        val background = when (phase) {
            "game" -> !resumed || (!client && visible)
            "account", "workshop" -> !client || !resumed
            else -> false
        }
        if (usesSteam && background && !steamHidden) hideSteam()
        steamHidden = background
        hideCursor(visible && client && steam && phase != "install-confirm")
        if (phase != "game") shownGame = false
        else if (game && visible) shownGame = true
        val display = route.displayPhase(phase, admission, installing, resumed && game && !visible && shownGame)
        return Presentation(visible, game, if (!usesSteam && display.isEmpty()) "preparing" else display)
    }

    private companion object {
        val clientPhases = setOf("workshop", "account", "game")
    }
}
