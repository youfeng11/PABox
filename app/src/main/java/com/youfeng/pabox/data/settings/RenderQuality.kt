package com.youfeng.pabox.data.settings

import com.youfeng.pabox.R

internal enum class RenderQuality(val preferenceValue: Int, val label: Int) {
    SMOOTH(75, R.string.steam_render_smooth),
    BALANCED(85, R.string.steam_render_balanced),
    SHARP(100, R.string.steam_render_sharp);

    companion object {
        fun from(settings: InstanceSettings): RenderQuality {
            val saved = settings.getRenderScalePercent(BALANCED.preferenceValue)
            return entries.firstOrNull { it.preferenceValue == saved } ?: BALANCED
        }
    }
}
