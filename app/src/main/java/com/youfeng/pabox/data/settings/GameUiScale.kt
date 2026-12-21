package com.youfeng.pabox.data.settings

import kotlin.math.roundToInt

internal object GameUiScale {
    const val MIN = 50
    const val MAX = 150
    const val STEP = 5
    const val DEFAULT = 100

    fun normalize(percent: Int): Int = (percent.coerceIn(MIN, MAX).toFloat() / STEP).roundToInt() * STEP
}
