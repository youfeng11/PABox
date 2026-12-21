package com.youfeng.pabox.ui.controls

import androidx.lifecycle.SavedStateHandle
import com.youfeng.pabox.data.GamepadRepository
import com.youfeng.pabox.input.GamepadMapping
import org.junit.Assert.*
import org.junit.Test

class GamepadViewModelTest {
    @Test fun mappingRestoresPartialProgressAndSavesOnlyAfterAllKeys() {
        val saved = SavedStateHandle()
        var stored: List<Int>? = null
        val gamepad = object : GamepadRepository {
            override fun keys() = List(GamepadMapping.COUNT) { 0 }
            override fun save(keys: List<Int>) { stored = keys }
            override fun reset() { stored = null }
        }
        val initial = GamepadViewModel(gamepad, saved)
        initial.start()
        initial.key(40)
        assertEquals(MappingResult.Duplicate, initial.key(40))
        assertNull(stored)
        val restored = GamepadViewModel(gamepad, saved)
        assertEquals(1, restored.state.value.step)
        for (i in 1 until GamepadMapping.WIZARD_ORDER.size) restored.key(40 + i)
        assertTrue(restored.state.value.completed)
        assertEquals(40, stored!![GamepadMapping.L_A])
        assertEquals(49, stored!![GamepadMapping.L_R3])
        assertEquals(0, stored!![GamepadMapping.L_GUIDE])
    }

    @Test fun invalidMappingFallsBackAndOnlyCommittedKeysAreVisibleToGame() {
        val defaults = GamepadMapping.decode(null)
        assertEquals(GamepadMapping.COUNT, defaults.size)
        assertEquals(defaults, GamepadMapping.decode("1,2,broken"))
        val original = List(GamepadMapping.COUNT) { it + 100 }
        var csv = original.joinToString(",")
        val repository = object : GamepadRepository {
            override fun keys() = GamepadMapping.decode(csv)
            override fun save(keys: List<Int>) { csv = keys.joinToString(",") }
            override fun reset() { csv = "" }
        }
        val model = GamepadViewModel(repository, SavedStateHandle())
        model.start()
        model.key(42)
        assertEquals(original, model.savedKeys())
        model.cancel()
        assertEquals(original, model.savedKeys())
        model.reset()
        assertEquals(defaults, model.savedKeys())
    }
}
