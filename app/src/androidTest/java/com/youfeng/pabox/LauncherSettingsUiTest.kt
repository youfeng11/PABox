package com.youfeng.pabox

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.settings.LauncherSettingsScreen
import com.youfeng.pabox.ui.settings.SettingChange
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LauncherSettingsUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun settingsRowsStayReachableAndReflectChanges() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var settings by mutableStateOf(GameSettings())
        var accounts = 0
        var reports = 0
        compose.setContent {
            PABoxTheme {
                LauncherSettingsScreen(
                    settings = settings,
                    onBack = {},
                    onAccount = { accounts++ },
                    onReport = { reports++ },
                    onChange = {
                        settings = when (it) {
                            is SettingChange.PreferMobileGL -> settings.copy(preferMobileGL = it.value)
                            is SettingChange.DebugMode -> settings.copy(debugMode = it.value)
                            else -> error("Unexpected settings change")
                        }
                    },
                )
            }
        }
        fun row(label: Int) = compose.onNodeWithText(context.getString(label))
        row(R.string.steam_account_title).performScrollTo().performClick()
        row(R.string.mobilegl_backend).assertDoesNotExist()
        row(R.string.prefer_mobilegl).performScrollTo().assertIsOff().performClick()
        row(R.string.mobilegl_backend).performScrollTo().assertIsDisplayed()
        row(R.string.prefer_mobilegl).performScrollTo().assertIsOn().performClick()
        row(R.string.mobilegl_backend).assertDoesNotExist()
        row(R.string.debug_mode).performScrollTo().assertIsOff().performClick().assertIsOn()
        row(R.string.report_logs).performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals(1, accounts)
            assertEquals(1, reports)
        }
    }
}
