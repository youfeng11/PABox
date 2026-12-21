package com.youfeng.pabox

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.platform.app.InstrumentationRegistry
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.settings.DisplayPicker
import com.youfeng.pabox.ui.settings.DisplayPickerDialog
import com.youfeng.pabox.ui.settings.SettingChange
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ResolutionPickerUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun sliderChangesAreSavedOnlyOnConfirmation() {
        verifyPicker(DisplayPicker.Resolution, 25, 63, SettingChange.Resolution(63))
    }

    @Test fun uiScaleChangesAreSavedOnlyOnConfirmation() {
        verifyPicker(DisplayPicker.UiScale, 50, 125, SettingChange.UiScale(125))
    }

    private fun verifyPicker(picker: DisplayPicker, minimum: Int, target: Int, expected: SettingChange) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val changes = mutableListOf<SettingChange>()
        var shown by mutableStateOf(true)
        compose.setContent {
            PABoxTheme {
                DisplayPickerDialog(if (shown) picker else null, GameSettings(), { shown = false }) {
                    changes.add(it)
                }
            }
        }
        fun setProgress(percent: Int) {
            compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
                .performSemanticsAction(SemanticsActions.SetProgress) { update ->
                    check(update(percent.toFloat()))
                }
            compose.onNodeWithText("$percent%").assertIsDisplayed()
        }
        compose.onNodeWithText("100%").assertIsDisplayed()
        setProgress(minimum)
        compose.onNodeWithText(context.getString(android.R.string.cancel)).performClick()
        compose.runOnIdle {
            assertEquals(emptyList<SettingChange>(), changes)
            shown = true
        }
        compose.onNodeWithText("100%").assertIsDisplayed()
        setProgress(target)
        compose.onNodeWithText(context.getString(android.R.string.ok)).performClick()
        compose.runOnIdle { assertEquals(listOf(expected), changes) }
    }
}
