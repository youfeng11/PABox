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
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var settings by mutableStateOf(GameSettings())
        var shown by mutableStateOf(true)
        compose.setContent {
            PABoxTheme {
                DisplayPickerDialog(if (shown) DisplayPicker.Resolution else null, settings, { shown = false }) {
                    if (it is SettingChange.Resolution) settings = settings.copy(resolutionPercent = it.value)
                }
            }
        }
        compose.onNodeWithText("100%").assertIsDisplayed()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress) { it(25f) }
        compose.onNodeWithText("25%").assertIsDisplayed()
        compose.onNodeWithText(context.getString(android.R.string.cancel)).performClick()
        compose.runOnIdle { assertEquals(100, settings.resolutionPercent); shown = true }
        compose.onNodeWithText("100%").assertIsDisplayed()
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)).performSemanticsAction(SemanticsActions.SetProgress) { it(63f) }
        compose.onNodeWithText(context.getString(android.R.string.ok)).performClick()
        compose.runOnIdle { assertEquals(63, settings.resolutionPercent); shown = true }
        compose.onNodeWithText("63%").assertIsDisplayed()
    }
}
