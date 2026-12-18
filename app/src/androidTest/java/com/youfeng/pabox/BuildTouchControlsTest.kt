package com.youfeng.pabox

import android.view.MotionEvent
import android.view.View
import androidx.test.platform.app.InstrumentationRegistry
import com.youfeng.pabox.input.Binding
import com.youfeng.pabox.input.ControlElementDescription
import com.youfeng.pabox.input.InputControlsView
import com.youfeng.pabox.input.SteamTouchControls
import org.junit.Assert.*
import org.junit.Test

class BuildTouchControlsTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test fun editSelectionSupportsAccessibilityClickAndIgnoresDragAndCancel() = instrumentation.runOnMainSync {
        val overlay = InputControlsView(instrumentation.targetContext)
        overlay.layout(0, 0, 800, 600)
        overlay.elements.clear()
        overlay.addElement(ControlElementDescription.mouseStick(0.5f, 0.5f))
        var opens = 0
        overlay.setEditMode(true) { if (it != null) opens++ }
        fun dispatch(action: Int, time: Long, x: Float = 400f) {
            val event = MotionEvent.obtain(0, time, action, x, 300f, 0)
            try {
                assertTrue(overlay.onTouchEvent(event))
            } finally {
                event.recycle()
            }
        }
        dispatch(MotionEvent.ACTION_DOWN, 0)
        dispatch(MotionEvent.ACTION_UP, 50)
        assertEquals(0, opens)
        assertTrue(overlay.isClickable)
        assertTrue(overlay.performClick())
        assertEquals(1, opens)
        dispatch(MotionEvent.ACTION_DOWN, 0)
        dispatch(MotionEvent.ACTION_UP, 400)
        assertEquals(2, opens)
        dispatch(MotionEvent.ACTION_DOWN, 0)
        dispatch(MotionEvent.ACTION_CANCEL, 450)
        dispatch(MotionEvent.ACTION_DOWN, 0)
        dispatch(MotionEvent.ACTION_MOVE, 50, 550f)
        dispatch(MotionEvent.ACTION_UP, 500, 550f)
        assertEquals(2, opens)
        overlay.setEditMode(false, null)
        assertFalse(overlay.isClickable)
    }

    @Test fun floatingActionsFollowPreviewWithAnEmptyLayout() = instrumentation.runOnMainSync {
        val overlay = testControls(instrumentation.targetContext)
        val d = overlay.density()
        val w = (800 * d).toInt()
        val h = (400 * d).toInt()
        overlay.layout(0, 0, w, h)
        overlay.setGameRect(0, 0, w, h, 800, 400)
        overlay.loadDefault()
        assertTrue(overlay.elements.none { it is com.youfeng.pabox.input.ButtonElement })
        overlay.elements.clear()
        val layout = overlay.toJson()
        val calls = mutableListOf<String>()
        overlay.setInputSink(object : InputControlsView.InputSink {
            override fun move(x: Int, y: Int) = Unit
            override fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int) = Unit
            override fun tap(binding: Binding, x: Int, y: Int) { calls += binding.name }
            override fun toggleKeyboard() = Unit
            override fun confirmPlacement() { calls += "confirm" }
            override fun cancelPlacement() { calls += "cancel" }
        })
        fun tap(x: Float, y: Float, end: Float = x) {
            for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val e = MotionEvent.obtain(1000, 1100, action, (if (action == 0) x else end) * d, y * d, 0)
                try { overlay.onTouchEvent(e) } finally { e.recycle() }
            }
        }
        fun preview(x: Long, enabled: Boolean = true) {
            val point = (x shl 16) or 200L
            overlay.setBuildPreview((point shl 32) or point, confirm = enabled, rotate = true)
        }
        preview(400)
        tap(348f, 136f)
        tap(400f, 136f)
        tap(452f, 136f)
        tap(452f, 136f, 670f)
        preview(400, enabled = false)
        tap(452f, 136f)
        tap(348f, 136f)
        preview(600)
        tap(452f, 136f)
        assertEquals(listOf("cancel", "KEY_R", "confirm", "cancel"), calls)
        assertEquals(layout, overlay.toJson())
        overlay.setEditMode(true, null)
        assertFalse(overlay.isControlAt(652f * d, 136f * d))
        overlay.setEditMode(false, null)
        tap(652f, 136f)
        assertEquals("confirm", calls.last())
        val point = (400L shl 16) or 200L
        overlay.setBuildPreview((point shl 32) or point, confirm = true, rotate = false)
        tap(374f, 136f)
        tap(426f, 136f)
        assertEquals(listOf("cancel", "confirm"), calls.takeLast(2))
        overlay.setBuildPreview(0L, false, false)
        tap(426f, 136f)
        assertEquals(7, calls.size)
    }

    @Test fun pinchInterruptsPlacementAndDoesNotSubmitATap() = instrumentation.runOnMainSync {
        val view = View(instrumentation.targetContext)
        val calls = mutableListOf<String>()
        var stroke: Binding? = null
        var inspect = false
        var management = false
        val controls = SteamTouchControls(view, object : SteamTouchControls.Actions {
            override fun strokeButton() = stroke
            override fun inspecting() = inspect
            override fun openTouchTools() { calls += "tools" }
            override fun canPanDirectly() = true
            override fun inCharacterMode() = false
            override fun managingStaff() = management
            override fun placementActive() = !management
            override fun drag(gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float, held: Boolean) { calls += if (held) "held" else "drag" }
            override fun cancelDrag(gesture: Int) { calls += "rollback" }
            override fun pan(dx: Float, dy: Float) { calls += "pan" }
            override fun zoom(scale: Float, x: Float, y: Float): Boolean { calls += "zoom"; return true }
            override fun tap(binding: Binding, x: Float, y: Float) = fail()
            override fun hold(binding: Binding, pressed: Boolean, x: Float, y: Float) {
                assertEquals(stroke, binding)
                calls += if (pressed) "press" else "release"
            }
            override fun move(x: Float, y: Float) { if (inspect) calls += "inspect" }
            override fun scroll(steps: Int, x: Float, y: Float) = fail()
            override fun confirmRightClick() = fail()
        })
        fun touch(time: Long, action: Int, vararg xs: Int) {
            val ids = Array(xs.size) { n -> MotionEvent.PointerProperties().apply { id = n } }
            val points = Array(xs.size) { n -> MotionEvent.PointerCoords().apply { x = xs[n].toFloat(); y = 60f } }
            val e = MotionEvent.obtain(1000, time, action, xs.size, ids, points, 0, 0, 1f, 1f, 0, 0, 0, 0)
            try { controls.onTouch(e) } finally { e.recycle() }
        }
        touch(1000, MotionEvent.ACTION_DOWN, 100)
        touch(1100, MotionEvent.ACTION_MOVE, 300)
        touch(1120, MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), 300, 500)
        touch(1140, MotionEvent.ACTION_MOVE, 260, 620)
        touch(1160, MotionEvent.ACTION_POINTER_UP or (1 shl 8), 260, 620)
        touch(1180, MotionEvent.ACTION_UP, 260)
        assertEquals(listOf("drag", "rollback", "pan", "zoom", "pan"), calls)

        calls.clear()
        touch(1000, MotionEvent.ACTION_DOWN, 100)
        touch(1040, MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), 100, 300)
        touch(1080, MotionEvent.ACTION_POINTER_UP or (1 shl 8), 100, 300)
        touch(1120, MotionEvent.ACTION_UP, 100)
        assertEquals(listOf("tools"), calls)
        calls.clear()
        touch(1000, MotionEvent.ACTION_DOWN, 100)
        touch(1080, MotionEvent.ACTION_MOVE, 300)
        touch(1500, MotionEvent.ACTION_UP, 500)
        assertEquals(listOf("drag", "drag"), calls)
        calls.clear()
        touch(1000, MotionEvent.ACTION_DOWN, 100)
        touch(1250, MotionEvent.ACTION_MOVE, 300)
        touch(1500, MotionEvent.ACTION_UP, 500)
        assertEquals(listOf("held", "held"), calls)
        for (button in listOf(Binding.MOUSE_LEFT, Binding.MOUSE_RIGHT)) {
            stroke = button
            calls.clear()
            touch(1000, MotionEvent.ACTION_DOWN, 100)
            touch(1080, MotionEvent.ACTION_MOVE, 300)
            touch(1150, MotionEvent.ACTION_UP, 500)
            assertEquals(listOf("press", "release"), calls)
        }
        stroke = null
        calls.clear()
        management = true
        touch(1000, MotionEvent.ACTION_DOWN, 100)
        touch(1500, MotionEvent.ACTION_MOVE, 300)
        touch(1570, MotionEvent.ACTION_UP, 500)
        assertEquals(listOf("held", "held"), calls)
        calls.clear()
        inspect = true
        touch(1000, MotionEvent.ACTION_DOWN, 100)
        touch(1080, MotionEvent.ACTION_UP, 100)
        assertEquals(listOf("inspect", "inspect"), calls)
    }
}
