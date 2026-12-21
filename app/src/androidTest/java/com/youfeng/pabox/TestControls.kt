package com.youfeng.pabox

import android.content.Context
import com.youfeng.pabox.data.settings.PreferenceFiles
import kotlinx.coroutines.runBlocking
import com.youfeng.pabox.data.settings.InstanceSettings
import com.youfeng.pabox.data.settings.LauncherPreferences
import com.youfeng.pabox.input.ControlLayoutRepository
import com.youfeng.pabox.input.InputControlsView

internal fun testControls(context: Context): InputControlsView {
    val app = context.applicationContext
    runBlocking { PreferenceFiles.get(app).awaitReady() }
    val settings = InstanceSettings("input-test", LauncherPreferences(app))
    return InputControlsView(context, 1f, ControlLayoutRepository(app, settings))
}
