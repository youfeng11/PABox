package com.youfeng.pabox.input

import com.google.gson.Gson
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ControlLayoutTest {
    private fun layout(name: String): List<ControlElementDescription> {
        val json = File("src/main/assets/${name}_controls.json").readText()
        return Gson().fromJson(json, Array<ControlElementDescription>::class.java).toList()
    }

    @Test fun constructionShortcutsOnlyBelongToTheClassicPreset() {
        assertEquals(listOf("WASD_STICK"), layout("default").map { it.type })
        assertEquals("KEY_R", layout("classic").single { it.icon == "rotate_right" }.bindings?.first())
    }

    @Test fun builtInLayoutsKeepAllWorkingButtons() {
        for (name in listOf("classic", "default", "escape")) {
            for (item in layout(name).filter { it.type == "BUTTON" }) {
                val binding = Binding.valueOf(requireNotNull(item.bindings?.first()))
                assertTrue(binding.name, binding.availableFor(name != "classic", name == "escape"))
            }
        }
    }

    @Test fun invalidButtonsCannotBecomeClicksOrAppearInOtherModes() {
        assertFalse(Binding.fromName("REMOVED", Binding.NONE).availableFor(true, false))
        assertFalse(Binding.NONE.availableFor(false, false))
        assertTrue(Binding.NONE.availableFor(true, false, direction = true))
        assertFalse(Binding.CYCLE_ESCAPE_TARGET.availableFor(true, false))
        assertFalse(Binding.END_ESCAPE_FIGHT.availableFor(false, true))
        assertFalse(Binding.PICK_UP_FLOOR_ITEM.availableFor(true, true, direction = true))
    }
}
