package com.youfeng.pabox

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.youfeng.pabox.gamepatch.GameTouchProtocol.AVATAR_ESCAPE
import com.youfeng.pabox.gamepatch.GameTouchProtocol.AVATAR_WARDEN
import com.youfeng.pabox.input.Binding
import com.youfeng.pabox.input.ButtonElement
import com.youfeng.pabox.input.GameTouchLayout
import com.youfeng.pabox.input.InputControlsView
import com.youfeng.pabox.input.SteamTouchControls
import com.youfeng.pabox.input.WasdStickElement
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class EscapeTouchControlsTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    @Test
    fun escapeLayoutIsIndependentAndWardenKeepsTheNormalLayout() = instrumentation.runOnMainSync {
        val overlay = InputControlsView(instrumentation.targetContext, 1f)
        val original = overlay.toJson()
        overlay.setAvatarMode(AVATAR_ESCAPE)
        assertTrue(overlay.inEscapeMode)
        assertTrue(overlay.elements.filterIsInstance<ButtonElement>().any { it.binding == Binding.MOUSE_LEFT })
        assertTrue(overlay.elements.filterIsInstance<WasdStickElement>().single().describe().floating)
        overlay.setAvatarMode(AVATAR_WARDEN)
        assertTrue(overlay.inCharacterMode)
        assertFalse(overlay.inEscapeMode)
        assertEquals(original, overlay.toJson())
        overlay.setAvatarMode(0)
        assertFalse(overlay.inCharacterMode)
    }

    @Test
    fun movingAttackingAndTouchingTheGameKeepIndependentPointers() {
        instrumentation.uiAutomation.executeShellCommand(
            "am start -W -n ${instrumentation.targetContext.packageName}/androidx.activity.ComponentActivity"
        ).use { descriptor -> ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() } }
        instrumentation.waitForIdleSync()
        var activity: Activity? = null
        instrumentation.runOnMainSync {
            activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()
        }
        assertNotNull("Test activity must be in the foreground", activity)
        lateinit var overlay: InputControlsView
        lateinit var frame: GameTouchLayout
        val held = mutableSetOf<Binding>()
        var taps = 0
        var mapTouches = 0
        var width = 0
        var height = 0
        var stickX = 0f
        var stickY = 0f
        var attackX = 0f
        var attackY = 0f
        val began = SystemClock.uptimeMillis()
        fun event(action: Int, points: List<Triple<Int, Float, Float>>) {
            val properties = points.map { (id, _, _) -> MotionEvent.PointerProperties().apply {
                this.id = id; toolType = MotionEvent.TOOL_TYPE_FINGER
            } }.toTypedArray()
            val coords = points.map { (_, x, y) -> MotionEvent.PointerCoords().apply {
                this.x = x; this.y = y; pressure = 1f; size = 1f
            } }.toTypedArray()
            val e = MotionEvent.obtain(began, SystemClock.uptimeMillis(), action, points.size, properties,
                coords, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { assertTrue(frame.dispatchTouchEvent(e)) } finally { e.recycle() }
        }
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            frame = GameTouchLayout(context).apply { isMotionEventSplittingEnabled = true }
            frame.addView(object : View(context) {
                override fun onTouchEvent(e: MotionEvent): Boolean {
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) mapTouches++
                    return true
                }
            }, FrameLayout.LayoutParams(-1, -1))
            overlay = InputControlsView(context, 1f).apply {
                setAvatarMode(AVATAR_ESCAPE)
                setInputSink(object : InputControlsView.InputSink {
                    override fun move(x: Int, y: Int) = Unit
                    override fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int) {
                        if (pressed) held.add(binding) else held.remove(binding)
                    }
                    override fun tap(binding: Binding, x: Int, y: Int) { if (binding == Binding.MOUSE_LEFT) taps++ }
                    override fun toggleKeyboard() = Unit
                    override fun confirmPlacement() = Unit
                })
            }
            frame.addView(overlay, FrameLayout.LayoutParams(-1, -1))
            frame.routeControls(overlay, frame.getChildAt(0)) { true }
            activity!!.setContentView(frame)
        }
        instrumentation.waitForIdleSync()
        instrumentation.runOnMainSync {
            val context = instrumentation.targetContext
            width = overlay.width
            height = overlay.height
            val stick = overlay.elements.filterIsInstance<WasdStickElement>().single()
            val attack = overlay.elements.filterIsInstance<ButtonElement>().single { it.binding == Binding.MOUSE_LEFT }
            stickX = stick.centerX(); stickY = stick.centerY()
            attackX = attack.centerX(); attackY = attack.centerY()
            event(MotionEvent.ACTION_DOWN, listOf(Triple(0, stickX, stickY)))
            event(MotionEvent.ACTION_MOVE, listOf(Triple(0, stickX + 100, stickY)))
            assertTrue(Binding.KEY_D in held)
            event(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8),
                listOf(Triple(0, stickX + 100, stickY), Triple(1, attackX, attackY)))
            assertEquals(1, taps)
            assertTrue(Binding.KEY_D in held)
            event(MotionEvent.ACTION_POINTER_DOWN or (2 shl 8),
                listOf(Triple(0, stickX + 100, stickY), Triple(1, attackX, attackY), Triple(2, width / 2f, height / 4f)))
            assertEquals(1, mapTouches)
            assertTrue(Binding.KEY_D in held)
            val image = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image); canvas.drawColor(Color.rgb(30, 36, 42)); overlay.draw(canvas)
            File(context.cacheDir, "escape-controls-preview.png").outputStream().use {
                image.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            image.recycle()
        }
        SystemClock.sleep(220)
        var afterExhaustion = 0
        instrumentation.runOnMainSync {
            assertTrue("Holding attack should repeat", taps >= 2)
            assertTrue("Attack must not release movement", Binding.KEY_D in held)
            overlay.setEscapeFeedback(129L shl 40)
            afterExhaustion = taps
        }
        SystemClock.sleep(220)
        instrumentation.runOnMainSync {
            assertEquals("No replacement target must stop the repeated attack", afterExhaustion, taps)
            assertTrue("Losing a target must not release movement", Binding.KEY_D in held)
            event(MotionEvent.ACTION_POINTER_UP,
                listOf(Triple(0, stickX + 100, stickY), Triple(1, attackX, attackY), Triple(2, width / 2f, height / 4f)))
            assertFalse(Binding.KEY_D in held)
            event(MotionEvent.ACTION_CANCEL,
                listOf(Triple(1, attackX, attackY), Triple(2, width / 2f, height / 4f)))
            overlay.resetAll()
        }
        var afterRelease = 0
        instrumentation.runOnMainSync { afterRelease = taps }
        SystemClock.sleep(220)
        instrumentation.runOnMainSync {
            assertEquals("Cancelled attack must not keep firing", afterRelease, taps)
            assertTrue(held.isEmpty())
        }
    }
    @Test
    fun selectsTargetsButUsesNormalClicksDuringTheAdmissionIntro() = instrumentation.runOnMainSync {
        var targetAvailable = true
        var selections = 0
        var contextSelections = 0
        var drags = 0
        var mousePresses = 0
        val view = View(instrumentation.targetContext)
        val actions = object : SteamTouchControls.Actions {
            override fun canSelectTargets() = targetAvailable
            override fun selectTarget(x: Float, y: Float, context: Boolean): Boolean {
                if (!targetAvailable) return false
                selections++
                if (context) contextSelections++
                return true
            }
            override fun dragTarget(gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float) { drags++ }
            override fun inCharacterMode() = true
            override fun canPanDirectly() = true
            override fun placementActive() = false
            override fun drag(gesture: Int, x: Float, y: Float, endX: Float, endY: Float, dx: Float, dy: Float, held: Boolean) = Unit
            override fun pan(dx: Float, dy: Float) = Unit
            override fun hold(binding: Binding, pressed: Boolean, x: Float, y: Float) { if (pressed) mousePresses++ }
            override fun tap(binding: Binding, x: Float, y: Float) { mousePresses++ }
            override fun move(x: Float, y: Float) = Unit
            override fun zoom(scale: Float, x: Float, y: Float) = true
            override fun scroll(steps: Int, x: Float, y: Float) = Unit
            override fun confirmRightClick() = Unit
        }
        val controls = SteamTouchControls(view, actions)
        fun event(action: Int, x: Float, time: Long) {
            val event = MotionEvent.obtain(1000, time, action, x, 300f, 0)
            try { controls.onTouch(event) } finally { event.recycle() }
        }
        event(MotionEvent.ACTION_DOWN, 300f, 1000)
        event(MotionEvent.ACTION_UP, 300f, 1100)
        assertEquals(1, selections)
        event(MotionEvent.ACTION_DOWN, 300f, 1000)
        event(MotionEvent.ACTION_MOVE, 700f, 1100)
        event(MotionEvent.ACTION_UP, 800f, 1200)
        assertTrue(drags > 0)
        assertEquals(0, mousePresses)
        event(MotionEvent.ACTION_DOWN, 500f, 1000)
        event(MotionEvent.ACTION_UP, 500f, 1600)
        assertEquals(2, selections)
        assertEquals(1, contextSelections)
        assertEquals(0, mousePresses)
        // IsIntro disables the guest's escape_ready flag, leaving Skip as an ordinary click.
        targetAvailable = false
        event(MotionEvent.ACTION_DOWN, 900f, 1000)
        event(MotionEvent.ACTION_UP, 900f, 1100)
        assertEquals(1, mousePresses)
        assertEquals(2, selections)
    }

    @Test
    fun cooldownPausesTheHeldAttackWithoutHidingOrReleasingIt() {
        lateinit var overlay: InputControlsView
        lateinit var attack: ButtonElement
        var taps = 0
        instrumentation.runOnMainSync {
            overlay = InputControlsView(instrumentation.targetContext, 1f).apply {
                layout(0, 0, 2400, 1080)
                setAvatarMode(AVATAR_ESCAPE)
                setInputSink(object : InputControlsView.InputSink {
                    override fun move(x: Int, y: Int) = Unit
                    override fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int) = Unit
                    override fun tap(binding: Binding, x: Int, y: Int) { taps++ }
                    override fun toggleKeyboard() = Unit
                    override fun confirmPlacement() = Unit
                })
                setEscapeFeedback(15L shl 40)
            }
            attack = overlay.elements.filterIsInstance<ButtonElement>().single { it.binding == Binding.MOUSE_LEFT }
            val down = MotionEvent.obtain(10, 10, MotionEvent.ACTION_DOWN, attack.centerX(), attack.centerY(), 0)
            try { assertTrue(overlay.onTouchEvent(down)) } finally { down.recycle() }
            assertEquals(1, taps)
            overlay.setEscapeFeedback(7L shl 40)
            assertTrue(overlay.isControlAt(attack.centerX(), attack.centerY()))
        }
        SystemClock.sleep(250)
        instrumentation.runOnMainSync {
            assertEquals(1, taps)
            overlay.setEscapeFeedback(15L shl 40)
        }
        SystemClock.sleep(200)
        instrumentation.runOnMainSync {
            overlay.resetAll()
            assertTrue("Attack resumes while finger stays down", taps > 1)
        }
    }

    @Test
    fun interactionLabelAndVisibilityFollowTheGuestAction() = instrumentation.runOnMainSync {
        val overlay = InputControlsView(instrumentation.targetContext, 1f).apply {
            layout(0, 0, 2772, 1280)
            setAvatarMode(AVATAR_ESCAPE)
        }
        val interact = overlay.elements.filterIsInstance<ButtonElement>().single { it.binding == Binding.MOUSE_RIGHT }
        overlay.setEscapeFeedback((13L shl 40) or (3L shl 32) or (1300L shl 16) or 600)
        assertEquals(instrumentation.targetContext.getString(R.string.escape_recruit), interact.text)
        assertTrue(overlay.isControlAt(interact.centerX(), interact.centerY()))
        val floor = overlay.elements.filterIsInstance<ButtonElement>().single { it.binding == Binding.PICK_UP_FLOOR_ITEM }
        overlay.setEscapeFeedback((265L shl 40) or (11L shl 32))
        assertEquals(instrumentation.targetContext.getString(R.string.escape_stash), interact.text)
        assertTrue(overlay.isControlAt(floor.centerX(), floor.centerY()))
        var pickups = 0
        overlay.setInputSink(object : InputControlsView.InputSink {
            override fun move(x: Int, y: Int) = Unit
            override fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int) = fail("Unexpected pointer event")
            override fun tap(binding: Binding, x: Int, y: Int) = fail("Unexpected attack")
            override fun toggleKeyboard() = Unit
            override fun confirmPlacement() = Unit
            override fun pickUpFloorItem() { pickups++ }
        })
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val e = MotionEvent.obtain(10, 10, action, floor.centerX(), floor.centerY(), 0)
            try { overlay.onTouchEvent(e) } finally { e.recycle() }
        }
        assertEquals(1, pickups)
        overlay.setEscapeFeedback(9L shl 40)
        assertFalse(overlay.isControlAt(floor.centerX(), floor.centerY()))
        assertFalse(overlay.isControlAt(interact.centerX(), interact.centerY()))
        overlay.setEscapeFeedback(0L)
        assertTrue(overlay.isControlAt(interact.centerX(), interact.centerY()))
    }

    @Test
    fun nextTargetAppearsOnlyForMultipleCandidatesAndDoesNotAttack() = instrumentation.runOnMainSync {
        var cycles = 0
        var attacks = 0
        val overlay = InputControlsView(instrumentation.targetContext, 1f).apply {
            layout(0, 0, 2772, 1280)
            setAvatarMode(AVATAR_ESCAPE)
            setInputSink(object : InputControlsView.InputSink {
                override fun move(x: Int, y: Int) = Unit
                override fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int) { attacks++ }
                override fun tap(binding: Binding, x: Int, y: Int) { attacks++ }
                override fun toggleKeyboard() = Unit
                override fun confirmPlacement() = Unit
                override fun cycleEscapeTarget() { cycles++ }
            })
        }
        val next = overlay.elements.filterIsInstance<ButtonElement>().single {
            it.binding == Binding.CYCLE_ESCAPE_TARGET
        }
        assertFalse(overlay.isControlAt(next.centerX(), next.centerY()))
        overlay.setEscapeFeedback((31L shl 40) or (3L shl 32) or (1300L shl 16) or 600)
        assertTrue(overlay.isControlAt(next.centerX(), next.centerY()))
        val down = MotionEvent.obtain(1000, 1000, MotionEvent.ACTION_DOWN, next.centerX(), next.centerY(), 0)
        val up = MotionEvent.obtain(1000, 1050, MotionEvent.ACTION_UP, next.centerX(), next.centerY(), 0)
        try { assertTrue(overlay.onTouchEvent(down)); assertTrue(overlay.onTouchEvent(up)) }
        finally { down.recycle(); up.recycle() }
        assertEquals(1, cycles)
        assertEquals(0, attacks)
        overlay.setEscapeFeedback(15L shl 40)
        assertFalse(overlay.isControlAt(next.centerX(), next.centerY()))
        overlay.setAvatarMode(AVATAR_WARDEN)
        assertFalse(overlay.elements.filterIsInstance<ButtonElement>().any {
            it.binding == Binding.CYCLE_ESCAPE_TARGET
        })
    }

    @Test
    fun outerStickSprintsAndRetractionOrCancelReleasesShift() = instrumentation.runOnMainSync {
        val held = mutableSetOf<Binding>()
        val overlay = InputControlsView(instrumentation.targetContext, 1f).apply {
            layout(0, 0, 2772, 1280)
            setAvatarMode(AVATAR_ESCAPE)
            setInputSink(object : InputControlsView.InputSink {
                override fun move(x: Int, y: Int) = Unit
                override fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int) {
                    if (pressed) held.add(binding) else held.remove(binding)
                }
                override fun tap(binding: Binding, x: Int, y: Int) = Unit
                override fun toggleKeyboard() = Unit
                override fun confirmPlacement() = Unit
            })
        }
        val stick = overlay.elements.filterIsInstance<WasdStickElement>().single()
        assertTrue(stick.describe().sprint)
        val x = stick.centerX(); val y = stick.centerY(); val density = overlay.density()
        fun touch(action: Int, dx: Float, time: Long) {
            val e = MotionEvent.obtain(1000, time, action, x + dx * density, y, 0)
            try { assertTrue(overlay.onTouchEvent(e)) } finally { e.recycle() }
        }
        touch(MotionEvent.ACTION_DOWN, 0f, 1000)
        touch(MotionEvent.ACTION_MOVE, 70f, 1100)
        assertTrue(Binding.KEY_D in held)
        assertFalse("A brief outer-ring flick must not sprint", Binding.KEY_LSHIFT in held)
        touch(MotionEvent.ACTION_MOVE, 30f, 1150)
        assertFalse(Binding.KEY_LSHIFT in held)
        touch(MotionEvent.ACTION_MOVE, 70f, 1200)
        touch(MotionEvent.ACTION_MOVE, 70f, 1380)
        assertTrue(Binding.KEY_LSHIFT in held)
        touch(MotionEvent.ACTION_MOVE, 45f, 1400)
        assertTrue("Sprint should tolerate small finger jitter", Binding.KEY_LSHIFT in held)
        touch(MotionEvent.ACTION_MOVE, 30f, 1450)
        assertTrue(Binding.KEY_D in held)
        assertFalse(Binding.KEY_LSHIFT in held)
        touch(MotionEvent.ACTION_MOVE, 70f, 1500)
        touch(MotionEvent.ACTION_MOVE, 70f, 1680)
        assertTrue(Binding.KEY_LSHIFT in held)
        val cancel = MotionEvent.obtain(1000, 1100, MotionEvent.ACTION_CANCEL, x, y, 0)
        try { overlay.onTouchEvent(cancel) } finally { cancel.recycle() }
        assertTrue(held.isEmpty())
    }

    @Test
    fun surrenderUsesNativeAvailabilityAndReleasesMovementSprintAndAttack() = instrumentation.runOnMainSync {
        val held = mutableSetOf<Binding>()
        var surrendered = 0
        var attacks = 0
        val overlay = InputControlsView(instrumentation.targetContext, 1f).apply {
            layout(0, 0, 2772, 1280)
            setAvatarMode(AVATAR_ESCAPE)
            setInputSink(object : InputControlsView.InputSink {
                override fun move(x: Int, y: Int) = Unit
                override fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int) {
                    if (pressed) held.add(binding) else held.remove(binding)
                }
                override fun tap(binding: Binding, x: Int, y: Int) { attacks++ }
                override fun toggleKeyboard() = Unit
                override fun confirmPlacement() = Unit
                override fun endEscapeFight() { assertTrue(held.isEmpty()); surrendered++ }
            })
        }
        val stop = overlay.elements.filterIsInstance<ButtonElement>().single { it.binding == Binding.END_ESCAPE_FIGHT }
        assertFalse(overlay.isControlAt(stop.centerX(), stop.centerY()))
        overlay.setEscapeFeedback(105L shl 40)
        assertEquals(instrumentation.targetContext.getString(R.string.escape_hold_action,
            instrumentation.targetContext.getString(R.string.escape_surrender)), stop.text)
        assertTrue(overlay.isControlAt(stop.centerX(), stop.centerY()))
        val stick = overlay.elements.filterIsInstance<WasdStickElement>().single()
        val attack = overlay.elements.filterIsInstance<ButtonElement>().single { it.binding == Binding.MOUSE_LEFT }
        var eventTime = 1000L
        fun touch(action: Int, points: List<Triple<Int, Float, Float>>) {
            eventTime += 180
            val ids = points.map { (id, _, _) -> MotionEvent.PointerProperties().apply { this.id = id } }.toTypedArray()
            val xy = points.map { (_, x, y) -> MotionEvent.PointerCoords().apply {
                this.x = x; this.y = y; pressure = 1f; size = 1f
            } }.toTypedArray()
            val e = MotionEvent.obtain(1000, eventTime, action, points.size, ids, xy, 0, 0, 1f, 1f,
                0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            try { assertTrue(overlay.onTouchEvent(e)) } finally { e.recycle() }
        }
        val start = Triple(0, stick.centerX(), stick.centerY())
        val move = Triple(0, stick.centerX() + 70 * overlay.density(), stick.centerY())
        val fire = Triple(1, attack.centerX(), attack.centerY())
        touch(MotionEvent.ACTION_DOWN, listOf(start))
        touch(MotionEvent.ACTION_MOVE, listOf(move))
        touch(MotionEvent.ACTION_MOVE, listOf(move))
        touch(MotionEvent.ACTION_POINTER_DOWN or (1 shl 8), listOf(move, fire))
        assertTrue(Binding.KEY_LSHIFT in held)
        assertTrue(Binding.KEY_D in held)
        assertEquals(1, attacks)
        touch(MotionEvent.ACTION_POINTER_DOWN or (2 shl 8), listOf(move, fire,
            Triple(2, stop.centerX(), stop.centerY())))
        assertEquals(0, surrendered)
        eventTime += 600
        touch(MotionEvent.ACTION_POINTER_UP or (2 shl 8), listOf(move, fire,
            Triple(2, stop.centerX(), stop.centerY())))
        assertEquals(1, surrendered)
        assertTrue(held.isEmpty())
        overlay.setEscapeFeedback(41L shl 40)
        assertEquals(instrumentation.targetContext.getString(R.string.escape_hold_action,
            instrumentation.targetContext.getString(R.string.escape_end_fight)), stop.text)
        overlay.setEscapeFeedback(9L shl 40)
        assertFalse(overlay.isControlAt(stop.centerX(), stop.centerY()))
    }

    @Test
    fun quickPressDragOffAndChangedFightStateCannotConfirmSurrender() = instrumentation.runOnMainSync {
        var confirmed = 0
        val overlay = InputControlsView(instrumentation.targetContext, 1f).apply {
            layout(0, 0, 2772, 1280)
            setAvatarMode(AVATAR_ESCAPE)
            setInputSink(object : InputControlsView.InputSink {
                override fun move(x: Int, y: Int) = Unit
                override fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int) = Unit
                override fun tap(binding: Binding, x: Int, y: Int) = Unit
                override fun toggleKeyboard() = Unit
                override fun confirmPlacement() = Unit
                override fun endEscapeFight() { confirmed++ }
            })
            setEscapeFeedback(105L shl 40)
        }
        val stop = overlay.elements.filterIsInstance<ButtonElement>().single { it.binding == Binding.END_ESCAPE_FIGHT }
        fun touch(action: Int, time: Long, outside: Boolean = false) {
            val x = stop.centerX() + if (outside) 120 * overlay.density() else 0f
            val e = MotionEvent.obtain(1000, time, action, x, stop.centerY(), 0)
            try { overlay.onTouchEvent(e) } finally { e.recycle() }
        }
        touch(MotionEvent.ACTION_DOWN, 1000)
        touch(MotionEvent.ACTION_UP, 1200)
        assertEquals(0, confirmed)
        touch(MotionEvent.ACTION_DOWN, 2000)
        touch(MotionEvent.ACTION_MOVE, 2600, outside = true)
        touch(MotionEvent.ACTION_UP, 2700)
        assertEquals(0, confirmed)
        touch(MotionEvent.ACTION_DOWN, 3000)
        overlay.setEscapeFeedback(41L shl 40)
        touch(MotionEvent.ACTION_UP, 3700)
        assertEquals(0, confirmed)
        touch(MotionEvent.ACTION_DOWN, 4000)
        touch(MotionEvent.ACTION_CANCEL, 4600)
        assertEquals(0, confirmed)
        touch(MotionEvent.ACTION_DOWN, 5000)
        touch(MotionEvent.ACTION_UP, 5600)
        assertEquals(1, confirmed)
    }

    @Test
    fun draggingOutOfAnInteractionReleasesItAndDoesNotResumeOnReturn() = instrumentation.runOnMainSync {
        var presses = 0
        var held = false
        val overlay = InputControlsView(instrumentation.targetContext, 1f).apply {
            layout(0, 0, 2772, 1280)
            setAvatarMode(AVATAR_ESCAPE)
            setInputSink(object : InputControlsView.InputSink {
                override fun move(x: Int, y: Int) = Unit
                override fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int) {
                    if (binding == Binding.MOUSE_RIGHT) { held = pressed; if (pressed) presses++ }
                }
                override fun tap(binding: Binding, x: Int, y: Int) = Unit
                override fun toggleKeyboard() = Unit
                override fun confirmPlacement() = Unit
            })
        }
        val button = overlay.elements.filterIsInstance<ButtonElement>().single { it.binding == Binding.MOUSE_RIGHT }
        fun touch(action: Int, outside: Boolean = false) {
            val e = MotionEvent.obtain(1000, 1100, action,
                button.centerX() + if (outside) 120 * overlay.density() else 0f, button.centerY(), 0)
            try { overlay.onTouchEvent(e) } finally { e.recycle() }
        }
        touch(MotionEvent.ACTION_DOWN)
        assertTrue(held)
        touch(MotionEvent.ACTION_MOVE, true)
        assertFalse(held)
        touch(MotionEvent.ACTION_MOVE)
        touch(MotionEvent.ACTION_UP)
        assertFalse(held)
        assertEquals(1, presses)
    }

}
