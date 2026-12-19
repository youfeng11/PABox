package com.youfeng.pabox.data.settings

internal object ResolutionScale {
    const val MIN = 25
    const val MAX = 100
    const val DEFAULT = 100

    fun clamp(percent: Int): Int = percent.coerceIn(MIN, MAX)
}
