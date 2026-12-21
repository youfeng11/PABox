package com.youfeng.pabox

import android.content.Context
import com.youfeng.pabox.data.settings.PreferenceFiles
import kotlinx.coroutines.runBlocking
import com.youfeng.pabox.data.settings.InstanceSettings
import com.youfeng.pabox.data.settings.LauncherPreferences
import com.youfeng.pabox.input.ControlLayoutRepository
import com.youfeng.pabox.input.InputControlsView

internal fun testPreferences(context: Context): PreferenceFiles =
    (context.applicationContext as PABoxApplication).preferences

internal fun testControls(context: Context): InputControlsView {
    val app = context.applicationContext
    runBlocking { testPreferences(app).awaitReady() }
    val settings = InstanceSettings("input-test", LauncherPreferences(testPreferences(app).launcher))
    return InputControlsView(context, 1f, ControlLayoutRepository(app, settings))
}
