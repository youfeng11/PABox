package com.youfeng.pabox

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.desktop.MapTool
import com.youfeng.pabox.ui.desktop.MapToolHint
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class StaffSelectionUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun toolbarTextUsesItsOwnThemeInBothModes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var dark by mutableStateOf(true)
        var multi by mutableStateOf(false)
        compose.setContent {
            val palette = if (dark) darkColorScheme() else lightColorScheme()
            MaterialTheme(colorScheme = palette) {
                // The surrounding desktop may provide a foreground from another surface.
                CompositionLocalProvider(LocalContentColor provides Color.Magenta) {
                    Box {
                        MapToolHint(MapTool.Move, 2, multi, {}, Modifier.testTag("staff-hint"))
                    }
                }
            }
        }
        for (mode in listOf(true, false)) {
            for (selection in listOf(false, true)) {
                compose.runOnIdle { dark = mode; multi = selection }
                val expected = if (mode) darkColorScheme().onSurface else lightColorScheme().onSurface
                val pixels = compose.onNodeWithTag("staff-hint").captureToImage().toPixelMap()
                val expectedPixels = (0 until pixels.height).sumOf { y ->
                    (0 until pixels.width).count { x -> pixels[x, y] == expected }
                }
                assertTrue("Prompt must use onSurface in dark=$mode multi=$selection", expectedPixels > 10)
                compose.onNodeWithText(context.getString(R.string.map_multiselect)).apply {
                    if (selection) assertIsSelected() else assertIsNotSelected()
                }
            }
        }
    }

    @Test fun selectingStaffStartsInSingleModeAndRequiresTheMultiSelectChip() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var multi by mutableStateOf(false)
        var deselected = false
        compose.setContent {
            PABoxTheme {
                MapToolHint(MapTool.Move, 1, multi, { action ->
                    if (action == MapTool.MultiSelect) multi = !multi
                    else if (action == null) deselected = true
                }, Modifier)
            }
        }
        val chip = compose.onNodeWithText(context.getString(R.string.map_multiselect))
        chip.assertIsNotSelected()
        compose.onNodeWithText(context.getString(R.string.map_move_prompt, 1)).assertIsDisplayed()
        chip.performClick().assertIsSelected()
        compose.onNodeWithText(context.getString(R.string.map_move_multi_prompt, 1)).assertIsDisplayed()
        chip.performClick().assertIsNotSelected()
        compose.onNodeWithText(context.getString(R.string.map_deselect)).performClick()
        compose.runOnIdle { assertTrue(deselected) }
    }
}
