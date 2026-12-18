package com.youfeng.pabox.steam.install

import kotlin.math.roundToInt

internal fun pendingPrisonArchitectAgreement(lines: Sequence<String>): Boolean {
    var pending = false
    for (line in lines) {
        when {
            "SteamUI: INFO: prompt for eula " in line ->
                pending = line.substringAfter("SteamUI: INFO: prompt for eula ").trim() == "233450_eula_0"
            "SteamUI: INFO: accepted eula " in line || "SteamUI: INFO: eulas complete " in line ->
                pending = false
        }
    }
    return pending
}

internal data class SteamAgreementButton(val x: Int, val y: Int)

internal fun steamAgreementButton(
    width: Int, height: Int, scale: Float, pixel: (Int, Int) -> Int,
) = footerButton(width, height, scale, agreement = true, pixel)

internal fun steamInstallButton(
    width: Int, height: Int, scale: Float, pixel: (Int, Int) -> Int,
) = footerButton(width, height, scale, agreement = false, pixel)

internal fun footerHeight(height: Int, scale: Float) = minOf(height / 2, (120 * scale).roundToInt())

/** Both dialogs have a blue primary button followed by a gray Cancel button.
 * Locate the solid strips above/below the labels, never click a lone blue row. */
private fun footerButton(
    width: Int, height: Int, scale: Float, agreement: Boolean, pixel: (Int, Int) -> Int,
): SteamAgreementButton? {
    if (scale !in 0.6f..4f || width < 400 * scale || height < 290 * scale) return null
    fun blue(rgb: Int): Boolean {
        val b = rgb and 255
        val g = (rgb ushr 8) and 255
        val r = (rgb ushr 16) and 255
        return b >= 140 && b - g >= 35 && g - r >= 30
    }
    fun gray(rgb: Int): Boolean {
        val b = rgb and 255
        val g = (rgb ushr 8) and 255
        val r = (rgb ushr 16) and 255
        val lightest = maxOf(r, g, b)
        return lightest in 60..155 && lightest - minOf(r, g, b) <= 45
    }
    val minWidth = (76 * scale).roundToInt()
    val maxWidth = ((if (agreement) 210 else 325) * scale).roundToInt()
    val top = height - footerHeight(height, scale)
    val step = (2 * scale).roundToInt().coerceAtLeast(1)
    var match: SteamAgreementButton? = null
    for (y in height - 1 downTo top step step) {
        var x = 0
        while (x < width - 2 * minWidth) {
            if (!blue(pixel(x, y))) { x++; continue }
            val left = x
            while (x < width && blue(pixel(x, y))) x++
            val right = x
            if (right - left !in minWidth..maxWidth) continue
            if (agreement && left < width / 4) continue
            var cancel = right
            while (cancel < width && cancel - right <= 48 * scale && !gray(pixel(cancel, y))) cancel++
            val start = cancel
            while (cancel < width && gray(pixel(cancel, y))) cancel++
            if (cancel - start !in minWidth..maxWidth || width - cancel > 72 * scale ||
                kotlin.math.abs((cancel - start) - (right - left)) > 48 * scale) continue

            // Check both ends of both buttons, away from the text and rounded corners.
            val pad = (10 * scale).roundToInt()
            fun pair(row: Int) = blue(pixel(left + pad, row)) && blue(pixel(right - pad, row)) &&
                gray(pixel(start + pad, row)) && gray(pixel(cancel - pad, row))
            var upper = y
            var lower = y
            while (upper > top && pair(upper - 1)) upper--
            while (lower + 1 < height && pair(lower + 1)) lower++
            if (upper == top || lower == height - 1 || lower - upper !in (18 * scale).roundToInt()..(64 * scale).roundToInt()) continue
            val point = SteamAgreementButton((left + right) / 2, (upper + lower + 1) / 2)
            if (match != null && (kotlin.math.abs(point.x - match.x) > pad || kotlin.math.abs(point.y - match.y) > pad)) return null
            match = point
        }
    }
    return match
}
