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
    width: Int, height: Int, scale: Float, pixel: (x: Int, y: Int) -> Int
): SteamAgreementButton? {
    if (scale !in 0.75f..4f || width < 400 * scale || height < 290 * scale) return null

    // Steam's desktop EULA footer has a blue primary button left of the gray Cancel button.
    val acceptX = width - (218 * scale).roundToInt()
    val cancelX = width - (83 * scale).roundToInt()
    val y = height - (41 * scale).roundToInt()
    val insetX = (28 * scale).roundToInt()
    val insetY = (8 * scale).roundToInt()

    fun isBlue(rgb: Int): Boolean {
        val blue = rgb and 255
        val green = (rgb ushr 8) and 255
        val red = (rgb ushr 16) and 255
        return blue >= 140 && blue - green >= 35 && green - red >= 30
    }

    val samples = listOf(acceptX - insetX, acceptX + insetX)
    if (samples.any { !isBlue(pixel(it, y - insetY)) || !isBlue(pixel(it, y + insetY)) }) return null
    fun isGrayButton(rgb: Int): Boolean {
        val blue = rgb and 255
        val green = (rgb ushr 8) and 255
        val red = (rgb ushr 16) and 255
        val lightest = maxOf(blue, green, red)
        return lightest in 60..155 && lightest - minOf(blue, green, red) <= 45
    }

    val cancelSamples = listOf(cancelX - insetX, cancelX + insetX)
    if (cancelSamples.any { !isGrayButton(pixel(it, y - insetY)) || !isGrayButton(pixel(it, y + insetY)) }) return null
    return SteamAgreementButton(acceptX, y)
}

/** Finds the install/cancel footer without depending on the dialog's clipped desktop height. */
internal fun steamInstallButton(
    width: Int, height: Int, scale: Float, pixel: (x: Int, y: Int) -> Int
): SteamAgreementButton? {
    if (scale !in 0.75f..4f || width < 400 * scale || height < 290 * scale) return null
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
    val minimum = (80 * scale).roundToInt()
    val inset = (4 * scale).roundToInt().coerceAtLeast(2)
    val top = (height - 120 * scale).roundToInt().coerceAtLeast(height / 2)
    for (y in height - 1 downTo top step inset) {
        var x = 0
        while (x < width * 3 / 4) {
            if (!blue(pixel(x, y))) { x++; continue }
            val left = x
            while (x < width && blue(pixel(x, y))) x++
            val right = x
            if (right - left < minimum || right >= width * 3 / 4) continue
            // The gray Cancel button must sit beside this primary button in the same footer.
            var cancel = right
            while (cancel < width && cancel - right < 60 * scale && !gray(pixel(cancel, y))) cancel++
            val cancelLeft = cancel
            while (cancel < width && gray(pixel(cancel, y))) cancel++
            if (cancel - cancelLeft < minimum) continue
            val probe = left + (right - left) / 4
            if (y < inset || !blue(pixel(probe, y - inset))) continue
            var upper = y
            var lower = y
            while (upper > top && blue(pixel(probe, upper - 1))) upper--
            while (lower + 1 < height && blue(pixel(probe, lower + 1))) lower++
            if (lower - upper < 20 * scale) continue
            return SteamAgreementButton((left + right) / 2, (upper + lower) / 2)
        }
    }
    return null
}
