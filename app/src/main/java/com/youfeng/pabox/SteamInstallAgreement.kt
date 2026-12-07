package com.youfeng.pabox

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
