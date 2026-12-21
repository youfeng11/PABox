package com.youfeng.pabox

import android.os.Looper
import androidx.test.platform.app.InstrumentationRegistry
import com.youfeng.pabox.ui.desktop.GameFrameFeedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameFrameFeedbackTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun coalescesQueuedFramesAndDiscardsUpdatesAfterPause() {
        var refreshes = 0
        val samples = mutableListOf<Int?>()
        val feedback = GameFrameFeedback({ samples += it }, { 90 }) {
            assertTrue(Looper.getMainLooper().isCurrentThread)
            refreshes++
        }
        instrumentation.runOnMainSync {
            feedback.update(overlay = true, fps = false)
            repeat(20) { feedback.frameSubmitted() }
        }
        instrumentation.waitForIdleSync()
        assertEquals(1, refreshes)
        assertTrue(samples.isEmpty())
        instrumentation.runOnMainSync {
            feedback.update(overlay = true, fps = true)
            feedback.frameSubmitted()
            feedback.update(overlay = false, fps = false)
        }
        repeat(20) { feedback.frameSubmitted() }
        instrumentation.waitForIdleSync()
        assertEquals(1, refreshes)
        assertEquals(listOf(-1, null), samples)
        instrumentation.runOnMainSync { feedback.update(overlay = true, fps = false) }
        feedback.frameSubmitted()
        instrumentation.waitForIdleSync()
        assertEquals(2, refreshes)
        instrumentation.runOnMainSync { feedback.update(overlay = false, fps = false) }
    }
}
