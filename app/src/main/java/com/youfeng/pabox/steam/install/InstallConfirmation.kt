package com.youfeng.pabox.steam.install

import java.nio.ByteBuffer
import kotlin.math.roundToInt

internal data class InstallDialog(
    val id: Int, val title: String, val x: Int, val y: Int, val width: Int, val height: Int,
)

/** Read only the footer of the composited desktop. Coordinates in/out are X11 pixels. */
internal class InstallFooter(val dialog: InstallDialog, val scale: Float, val agreement: Boolean) {
    var button: SteamAgreementButton? = null
        private set
    var sampled = false
        private set

    fun sample(
        desktopWidth: Int, desktopHeight: Int, targetWidth: Int, targetHeight: Int,
        read: (x: Int, y: Int, w: Int, h: Int) -> ByteBuffer?,
    ) {
        val rows = footerHeight(dialog.height, scale)
        val top = dialog.height - rows
        fun x(px: Int) = ((dialog.x + px) * targetWidth.toFloat() / desktopWidth).roundToInt()
        fun y(py: Int) = ((desktopHeight - dialog.y - py) * targetHeight.toFloat() / desktopHeight).roundToInt()
        val w = x(dialog.width) - x(0)
        val h = y(top) - y(dialog.height)
        if (w < 1 || h < 1 || w.toLong() * h > 4_194_304) return
        val pixels = read(x(0), y(dialog.height), w, h) ?: return
        fun rgb(px: Int, py: Int): Int {
            val column = px * w / dialog.width
            val row = h - 1 - (py - top) * h / rows
            val offset = (row * w + column) * 4
            return ((pixels.get(offset).toInt() and 255) shl 16) or
                ((pixels.get(offset + 1).toInt() and 255) shl 8) or (pixels.get(offset + 2).toInt() and 255)
        }
        sampled = true
        button = if (agreement) steamAgreementButton(dialog.width, dialog.height, scale, ::rgb)
            else steamInstallButton(dialog.width, dialog.height, scale, ::rgb)
    }
}

/** One instance per explicit install request. A click is not proof of acceptance. */
internal class InstallConfirmation(private val record: (String) -> Unit) {
    private var lastResult = ""
    private var deadline = 0L
    private var nextSample = 0L
    private var candidate: Pair<InstallDialog, SteamAgreementButton>? = null
    private val attempts = mutableMapOf<Boolean, Int>()
    private var finished = false

    private fun report(reason: String) {
        if (reason != lastResult) record("stage=install-dialog result=$reason")
        lastResult = reason
    }

    fun due(now: Long): Boolean {
        if (finished || now < nextSample) return false
        if (deadline == 0L) deadline = now + 45_000
        if (now >= deadline) {
            stop("manual-timeout")
            return false
        }
        nextSample = now + 750
        return true
    }

    fun missed(reason: String) {
        if (finished) return
        candidate = null
        report(reason)
    }

    fun stop(reason: String) {
        if (finished) return
        missed(reason)
        finished = true
    }

    fun confirm(now: Long, footer: InstallFooter, click: (SteamAgreementButton) -> Boolean) {
        if (finished) return
        val dialog = footer.dialog
        val kind = if (footer.agreement) "agreement" else "installer"
        val info = "kind=$kind size=${dialog.width}x${dialog.height} scale=${footer.scale}"
        val point = footer.button
        if (!footer.sampled) return missed("no-frame $info")
        if (point == null) return missed("footer-not-found $info")
        val pair = dialog to point
        val previous = candidate
        if (previous == null || previous.first != dialog ||
            kotlin.math.abs(previous.second.x - point.x) > 2 || kotlin.math.abs(previous.second.y - point.y) > 2
        ) {
            candidate = pair
            report("verifying $info")
            return
        }
        candidate = null
        val attempt = attempts.getOrDefault(footer.agreement, 0) + 1
        if (attempt > 2) return stop("manual-retry-limit $info")
        if (!click(point)) return missed("changed $info")
        attempts[footer.agreement] = attempt
        report("click-sent attempt=$attempt $info")
        nextSample = now + 3_000
    }
}
