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

    @Test fun sharedLayoutKeepsCustomButtonsWithoutRestoringBuildButtons() {
        val classic = layout("classic")
        val touch = layout("default")
        val custom = layout("classic").first { it.text == "Space" }.apply { centerXRelative = 0.42f }
        val migrated = ControlLayoutRepository.migrateLegacyTouchLayout(classic + custom, classic, touch)
        assertEquals(touch.toSet() + custom, migrated.toSet())
        assertEquals(touch.size + 1, migrated.size)
        assertTrue(classic.any { it.text == "Space" })
        assertEquals(migrated, ControlLayoutRepository.migrateLegacyTouchLayout(migrated, classic, touch))
    }

    @Test fun previewActionsAreNotPartOfTheEditableTouchLayout() {
        val touch = layout("default")
        assertEquals(listOf("WASD_STICK"), touch.map { it.type })
        val rotate = layout("classic").single { it.icon == "rotate_right" }
        assertEquals("KEY_R", rotate.bindings?.first())
        val confirm = ControlElementDescription().apply {
            type = "BUTTON"
            bindings = arrayOf("CONFIRM_PLACEMENT")
        }
        val shortcut = ControlElementDescription.button("R", Binding.KEY_R, "CIRCLE", 0.1f, 0.8f)
        val old = touch + listOf(rotate, confirm, shortcut)
        assertEquals(touch + shortcut, ControlLayoutRepository.withoutBuildButtons(old))
        assertTrue(ControlLayoutRepository.withoutBuildButtons(listOf(rotate, confirm)).isEmpty())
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
        assertEquals(Binding.NONE, Binding.fromName("CONFIRM_PLACEMENT", Binding.NONE))
        assertFalse(Binding.CYCLE_ESCAPE_TARGET.availableFor(true, false))
        assertFalse(Binding.END_ESCAPE_FIGHT.availableFor(false, true))
        assertFalse(Binding.PICK_UP_FLOOR_ITEM.availableFor(true, true, direction = true))
    }
}
