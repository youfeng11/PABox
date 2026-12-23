package com.youfeng.pabox

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.youfeng.pabox.data.ReportSnapshot
import com.youfeng.pabox.data.settings.FrameRateLimit
import com.youfeng.pabox.data.settings.GameSettings
import com.youfeng.pabox.diagnostics.DiagnosticAlerts.Reason
import com.youfeng.pabox.domain.launch.DesktopMode
import com.youfeng.pabox.domain.launch.GameAvailability
import com.youfeng.pabox.domain.launch.LaunchPlan
import com.youfeng.pabox.domain.launch.SteamAccountState
import com.youfeng.pabox.input.Binding
import com.youfeng.pabox.input.ControlElementDescription
import com.youfeng.pabox.input.InputControlsView
import com.youfeng.pabox.input.MouseStickElement
import com.youfeng.pabox.ui.common.PABoxTheme
import com.youfeng.pabox.ui.controls.ControlsEditorScreen
import com.youfeng.pabox.ui.controls.GamepadMapperScreen
import com.youfeng.pabox.ui.desktop.ControlAction
import com.youfeng.pabox.ui.desktop.GameControlsPanel
import com.youfeng.pabox.ui.desktop.DesktopScreen
import com.youfeng.pabox.ui.desktop.SteamStatusCard
import com.youfeng.pabox.ui.launcher.LauncherAction
import com.youfeng.pabox.ui.launcher.LauncherContent
import com.youfeng.pabox.ui.launcher.LauncherPage
import com.youfeng.pabox.ui.launcher.LauncherPrompt
import com.youfeng.pabox.ui.launcher.LauncherScreen
import com.youfeng.pabox.ui.launcher.LauncherUiState
import com.youfeng.pabox.ui.settings.LogUploadDialog
import com.youfeng.pabox.ui.settings.ReportDialog
import com.youfeng.pabox.ui.settings.ReportState
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ComposeScreensTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun launcherOffersPlayWorkshopAndGitHub() {
        var files by mutableStateOf(GameAvailability.MISSING)
        var account by mutableStateOf(SteamAccountState.SIGNED_OUT)
        var action = ""
        compose.setContent {
            PABoxTheme {
                LauncherScreen(LaunchPlan.resolve(files, account), { action = "primary" }, { action = "workshop" }, { action = "github" },
                    accountState = account, onAccount = { action = "account" })
            }
        }
        compose.onNodeWithText(label(R.string.steam_account_title)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.game_sign_in)).assertHeightIsAtLeast(56.dp).performClick()
        compose.runOnIdle { assertEquals("primary", action); files = GameAvailability.REGISTERED }
        compose.onNodeWithText(label(R.string.steam_play)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.steam_workshop_web)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.steam_sign_in_summary)).assertExists()
        compose.onNodeWithText(label(R.string.steam_account_title)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals("account", action); account = SteamAccountState.READY }
        compose.onNodeWithText(label(R.string.steam_account_title)).assertDoesNotExist()
        compose.onAllNodes(hasClickAction()).assertCountEquals(4)
        val workshop = compose.onNodeWithText(label(R.string.steam_workshop_web))
        val github = compose.onNodeWithText(label(R.string.launcher_github))
        assertTrue(github.fetchSemanticsNode().positionInRoot.y > workshop.fetchSemanticsNode().positionInRoot.y)
        workshop.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals("workshop", action) }
        github.performScrollTo().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals("github", action) }
    }

    @Test
    fun shortLandscapeKeepsSyncActionBesideCoverAndAboveWorkshop() {
        var accepted = false
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(800.dp, 360.dp))) {
                PABoxTheme {
                    LauncherScreen(
                        LaunchPlan.Register, { accepted = true }, {}, {}, accountState = SteamAccountState.READY,
                    )
                }
            }
        }
        val cover = compose.onNodeWithContentDescription(label(R.string.steam_game_title)).fetchSemanticsNode()
        val action = compose.onNodeWithText(label(R.string.game_sync_play)).assertIsDisplayed()
        val button = action.fetchSemanticsNode()
        val workshop = compose.onNodeWithText(label(R.string.steam_workshop_web)).fetchSemanticsNode()
        assertTrue(cover.boundsInRoot.right <= button.boundsInRoot.left)
        assertEquals(button.size.height.toFloat(), button.boundsInRoot.height, 1f)
        assertTrue(button.boundsInRoot.bottom <= workshop.positionInRoot.y)
        action.performClick()
        compose.runOnIdle { assertTrue(accepted) }
    }

    @Test
    fun launcherReflectsCurrentDisplaySettingsAndOpensSettings() {
        var settings by mutableStateOf(GameSettings())
        var opened = false
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        fun summary() = context.getString(
            R.string.launcher_settings_summary, "${settings.resolutionPercent}%", settings.frameRate.fps,
        )
        compose.setContent {
            PABoxTheme {
                LauncherScreen(LaunchPlan.Local, {}, {}, {}, onSettings = { opened = true }, settings = settings)
            }
        }
        val original = summary()
        compose.onNodeWithText(original).assertExists()
        compose.runOnIdle {
            settings = settings.copy(resolutionPercent = 100, frameRate = FrameRateLimit.FPS_45)
        }
        compose.onNodeWithText(original).assertDoesNotExist()
        compose.onNodeWithText(summary()).performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test
    fun reportPreviewIsOptInAndCannotSubmitTwice() {
        val snapshot = ReportSnapshot("sample line")
        var shared: ReportSnapshot? = null
        var state by mutableStateOf<ReportState>(ReportState.Review(snapshot))
        var uploads = 0
        var copied = ""
        compose.setContent {
            PABoxTheme {
                LogUploadDialog(
                    ReportDialog(Reason.GAME, state),
                    onUpload = { uploads++; state = ReportState.Uploading },
                    onCopy = { copied = it },
                    onShare = { shared = it },
                    dismiss = {},
                )
            }
        }
        compose.onNodeWithText("sample line").assertDoesNotExist()
        compose.onNodeWithText(label(R.string.report_preview)).performClick()
        compose.onNodeWithText("sample line").assertExists()
        compose.onNodeWithText(label(R.string.report_share)).performClick()
        compose.runOnIdle {
            assertTrue(shared === snapshot)
            assertEquals(0, uploads)
        }
        compose.onNodeWithText(label(R.string.report_title)).performClick()
        compose.onNodeWithText(label(R.string.report_title)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.report_uploading)).assertExists()
        compose.runOnIdle { assertEquals(1, uploads); state = ReportState.Sent("PA-TEST") }
        compose.onNodeWithText(label(R.string.report_copy)).performClick()
        compose.runOnIdle { assertEquals("PA-TEST", copied) }
    }

    @Test
    fun primaryActionTracksSignInRegistrationAndLocalFiles() {
        var ui by mutableStateOf(LauncherUiState())
        var action: LauncherAction? = null
        compose.setContent {
            PABoxTheme { LauncherContent(ui, GameSettings(), { action = it }, {}, {}, {}, {}, {}) }
        }
        compose.onNodeWithText(label(R.string.steam_preparing_game)).assertIsNotEnabled()
        compose.onNodeWithText(label(R.string.steam_play)).assertDoesNotExist()
        compose.runOnIdle { ui = ui.copy(files = GameAvailability.BUNDLED) }
        compose.onNodeWithText(label(R.string.game_first_launch)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.steam_play)).performClick()
        compose.runOnIdle {
            assertEquals(LauncherAction.Primary, action)
            ui = ui.copy(files = GameAvailability.LOCAL, account = SteamAccountState.READY)
        }
        compose.onNodeWithText(label(R.string.game_sync_play)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.steam_play)).assertDoesNotExist()
        compose.runOnIdle { ui = ui.copy(files = GameAvailability.INCOMPLETE) }
        compose.onNodeWithText(label(R.string.game_resume_install)).assertIsDisplayed()
        compose.runOnIdle { ui = ui.copy(files = GameAvailability.REGISTERED) }
        compose.onNodeWithText(label(R.string.game_online_ready)).assertIsDisplayed()
        compose.runOnIdle { ui = ui.copy(account = SteamAccountState.OFFLINE) }
        compose.onNodeWithText(label(R.string.game_offline_ready)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.steam_reconnect_summary)).assertExists()
        compose.onNodeWithText(label(R.string.steam_workshop_web)).assertDoesNotExist()
        compose.runOnIdle { ui = ui.copy(account = SteamAccountState.VERIFY_FAILED) }
        compose.onNodeWithText(label(R.string.steam_account_retry)).assertIsDisplayed()
        compose.runOnIdle { ui = ui.copy(account = SteamAccountState.SIGNED_OUT,
            prompt = LauncherPrompt.Download(DesktopMode.ACCOUNT)) }
        compose.onNodeWithText(label(R.string.steam_download_confirm)).performClick()
        compose.runOnIdle { assertEquals(LauncherAction.ConfirmDownload, action) }
    }

    @Test
    fun settingsMovesInAndOutBeforeThePreviousPageIsDisposed() {
        var ui by mutableStateOf(LauncherUiState(files = GameAvailability.REGISTERED))
        compose.setContent {
            PABoxTheme { LauncherContent(ui, GameSettings(), {}, {}, {}, {}, {}, {}) }
        }
        val back = compose.onNodeWithContentDescription(label(R.string.steam_workshop_back))
        val play = compose.onNodeWithText(label(R.string.steam_play))
        play.assertExists()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnUiThread { ui = ui.copy(page = LauncherPage.Settings) }
            compose.mainClock.advanceTimeBy(80)
            val entering = back.fetchSemanticsNode().positionInRoot.x
            compose.mainClock.advanceTimeBy(350)
            val settled = back.fetchSemanticsNode().positionInRoot.x
            assertTrue("Settings should slide into place", entering > settled)
            play.assertDoesNotExist()

            compose.runOnUiThread { ui = ui.copy(page = LauncherPage.Home) }
            compose.mainClock.advanceTimeBy(112)
            assertTrue("Back should reverse the slide", back.fetchSemanticsNode().positionInRoot.x > settled)
            compose.mainClock.advanceTimeBy(350)
            back.assertDoesNotExist()
            play.assertExists()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun unchangedNavigationEntryReflectsAccountAndSettingsChanges() {
        var ui by mutableStateOf(LauncherUiState(files = GameAvailability.REGISTERED))
        var settings by mutableStateOf(GameSettings())
        compose.setContent {
            PABoxTheme { LauncherContent(ui, settings, {}, {}, {}, {}, {}, {}) }
        }
        compose.onNodeWithText(label(R.string.steam_account_title)).assertExists()
        compose.runOnIdle { ui = ui.copy(account = SteamAccountState.READY) }
        compose.onNodeWithText(label(R.string.steam_account_title)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.steam_workshop_web)).assertExists()
        compose.runOnIdle { ui = ui.copy(page = LauncherPage.Settings) }
        compose.onNodeWithText(label(R.string.steam_account_ready)).assertExists()
        compose.runOnIdle {
            settings = settings.copy(resolutionPercent = 25)
            ui = ui.copy(account = SteamAccountState.REJECTED)
        }
        compose.onNodeWithText(label(R.string.steam_account_rejected)).assertExists()
        compose.onNodeWithText("25%").assertExists()
    }

    @Test
    fun mapperWizardHidesStartAndKeepsResetAndBackAvailable() {
        var active by mutableStateOf(false)
        var action = ""
        compose.setContent {
            PABoxTheme {
                GamepadMapperScreen(if (active) "Map A" else "Ready", active,
                    { action = "back" }, { active = true }, { active = false })
            }
        }
        compose.onNodeWithText(label(R.string.gamepad_mapper_start)).performClick()
        compose.onNodeWithText("Map A").assertIsDisplayed()
        compose.onNodeWithText(label(R.string.gamepad_mapper_start)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.gamepad_mapper_reset)).assertHeightIsAtLeast(48.dp).performClick()
        compose.onNodeWithText(label(R.string.gamepad_mapper_start)).assertIsDisplayed()
        compose.onNodeWithContentDescription(label(R.string.steam_workshop_back)).performClick()
        compose.runOnIdle { assertEquals("back", action) }
    }

    @Test
    fun desktopChromeShowsTheCurrentModeWithoutReplacingItsContent() {
        var game by mutableStateOf(false)
        var action = ""
        compose.setContent {
            PABoxTheme {
                DesktopScreen(if (game) null else SteamStatusCard("Steam starting"), game, false, !game,
                    {}, { action = "settings" }, { action = "back" }) {
                    androidx.compose.material3.Text("Native display")
                }
            }
        }
        compose.onNodeWithText("Steam starting").assertIsDisplayed()
        compose.onNodeWithText(label(R.string.steam_workshop_back)).performClick()
        compose.runOnIdle { assertEquals("back", action); game = true }
        compose.onNodeWithText("Steam starting").assertDoesNotExist()
        compose.onNodeWithText("Native display").assertIsDisplayed()
        compose.onNodeWithContentDescription(label(R.string.steam_game_controls))
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        compose.runOnIdle { assertEquals("settings", action) }
    }

    @Test
    fun fullscreenExpandsTheSurfaceWithoutMovingTheButtonIntoTheCutout() {
        var fullscreen by mutableStateOf(true)
        val cutout = WindowInsets(left = 96, top = 0, right = 0, bottom = 0)
        compose.setContent {
            PABoxTheme {
                val padding = if (fullscreen) WindowInsets(0, 0, 0, 0) else cutout
                Box(Modifier.fillMaxSize().windowInsetsPadding(padding)) {
                    DesktopScreen(
                        status = null, gameVisible = true, keyboardEnabled = false, backVisible = false,
                        onKeyboard = {}, onSettings = {}, onBack = {},
                        settingsPosition = Offset.Zero, overlayInsets = cutout,
                    ) { Box(Modifier.fillMaxSize().testTag("game-surface")) }
                }
            }
        }
        val surface = compose.onNodeWithTag("game-surface")
        val button = compose.onNodeWithContentDescription(label(R.string.steam_game_controls))
        val fullBounds = surface.fetchSemanticsNode().boundsInRoot
        val buttonBounds = button.fetchSemanticsNode().boundsInRoot
        assertTrue(buttonBounds.left >= fullBounds.left + 96f)
        compose.runOnIdle { fullscreen = false }
        assertEquals(fullBounds.left + 96f, surface.fetchSemanticsNode().boundsInRoot.left, 0.5f)
        assertEquals(buttonBounds, button.fetchSemanticsNode().boundsInRoot)
    }

    @Test
    fun draggingSettingsMovesItAndTappingStillOpensIt() {
        var position by mutableStateOf(Offset(1f, 1f))
        var opens = 0
        compose.setContent {
            PABoxTheme {
                DesktopScreen(
                    status = null, gameVisible = true, keyboardEnabled = false, backVisible = false,
                    onKeyboard = {}, onSettings = { opens++ }, onBack = {},
                    settingsPosition = position, onSettingsMoved = { position = it },
                ) {}
            }
        }
        val settings = compose.onNodeWithContentDescription(label(R.string.steam_game_controls))
        settings.performTouchInput { swipe(center, center - Offset(90.dp.toPx(), 75.dp.toPx())) }
        compose.runOnIdle {
            assertTrue(position.x < 1f && position.y < 1f)
            assertEquals(0, opens)
        }
        settings.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, opens) }
    }

    @Test
    fun fpsSharesTheSettingsButtonAndKeepsItsPositionWhenToggled() {
        var position by mutableStateOf(Offset(1f, 1f))
        var fps by mutableStateOf<Int?>(-1)
        var opens = 0
        compose.setContent {
            PABoxTheme {
                DesktopScreen(
                    status = null, gameVisible = true, keyboardEnabled = false, backVisible = false,
                    onKeyboard = {}, onSettings = { opens++ }, onBack = {},
                    settingsPosition = position, onSettingsMoved = { position = it }, fps = fps,
                ) {}
            }
        }
        val settings = compose.onNodeWithContentDescription(label(R.string.steam_game_controls))
        settings.assertTextContains("--").assertTextContains("FPS")
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        compose.runOnIdle { fps = 60 }
        settings.assertTextContains("60").performTouchInput {
            swipe(center, center - Offset(90.dp.toPx(), 75.dp.toPx()))
        }
        compose.runOnIdle {
            assertTrue(position.x < 1f && position.y < 1f)
            assertEquals(0, opens)
        }
        val moved = settings.fetchSemanticsNode().boundsInRoot
        compose.runOnIdle { fps = 120 }
        settings.assertTextContains("120").performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, opens); fps = null }
        compose.onNodeWithText("FPS").assertDoesNotExist()
        assertEquals(moved, settings.fetchSemanticsNode().boundsInRoot)
        settings.performClick()
        compose.runOnIdle { assertEquals(2, opens) }
    }

    @Test
    fun cancelledSettingsDragSavesOnceWithoutOpeningTheMenu() {
        val writes = mutableListOf<Offset>()
        var opens = 0
        compose.setContent {
            PABoxTheme {
                DesktopScreen(
                    status = null, gameVisible = true, keyboardEnabled = false, backVisible = false,
                    onKeyboard = {}, onSettings = { opens++ }, onBack = {},
                    onSettingsMoved = { writes.add(it) },
                ) {}
            }
        }
        compose.onNodeWithContentDescription(label(R.string.steam_game_controls)).performTouchInput {
            down(center)
            moveTo(center - Offset(50.dp.toPx(), 40.dp.toPx()))
            moveTo(center - Offset(90.dp.toPx(), 75.dp.toPx()))
            cancel()
        }
        compose.runOnIdle {
            assertEquals(0, opens)
            val position = writes.single()
            assertTrue(position.x < 1f && position.y < 1f)
        }
    }

    @Test
    fun draggingEditorMenuMovesItAndAddStillWorks() {
        var position by mutableStateOf(Offset(0.5f, 0.1f))
        var added = -1
        compose.setContent {
            PABoxTheme {
                ControlsEditorScreen(
                    background = null, selected = null, controlsLayer = {}, onAdd = { added = it },
                    onDismissPanel = {}, onReset = {}, onBackground = {}, onClear = {},
                    onDone = {}, onDelete = {}, onInvalidate = {}, onApplyAlpha = {},
                    menuPosition = position, onMenuMoved = { position = it },
                )
            }
        }

        compose.onNodeWithContentDescription(label(R.string.editor_move_menu)).performTouchInput {
            swipe(center, center + Offset((-40).dp.toPx(), 65.dp.toPx()))
        }
        compose.runOnIdle {
            assertTrue(position.x < 0.5f && position.y > 0.1f)
            assertEquals(-1, added)
        }
        compose.onNodeWithContentDescription(label(R.string.editor_add)).performTouchInput { click(center) }
        compose.onNodeWithText(label(R.string.editor_button)).performClick()
        compose.runOnIdle { assertEquals(0, added) }
    }

    @Test
    fun editorSliderDragUpdatesTheControlAndPercentage() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val stick = compose.runOnUiThread {
            MouseStickElement(testControls(context), ControlElementDescription.mouseStick(0.5f, 0.5f))
        }
        var invalidations = 0
        compose.setContent {
            PABoxTheme {
                ControlsEditorScreen(
                    background = null, selected = stick, controlsLayer = {}, onAdd = {},
                    onDismissPanel = {}, onReset = {}, onBackground = {}, onClear = {},
                    onDone = {}, onDelete = {}, onInvalidate = { invalidations++ }, onApplyAlpha = {},
                )
            }
        }
        val size = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))[0]
        size.performScrollTo().performTouchInput {
            swipe(Offset(width / 3f, center.y), Offset(width * 0.85f, center.y))
        }
        val value = compose.runOnIdle {
            assertTrue(invalidations > 0)
            assertTrue(stick.scale > 1f)
            (stick.scale * 100).roundToInt()
        }
        compose.onNodeWithText(context.getString(R.string.editor_slider_value, label(R.string.editor_size), value))
            .assertExists()
        assertEquals(
            value.toFloat(),
            size.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current,
        )
    }

    @Test
    fun gamePanelShowsBothGroupsAndKeepsTogglesOpen() {
        var settings by mutableStateOf(GameSettings(resolutionPercent = 75, frameRate = FrameRateLimit.FPS_60))
        var visible by mutableStateOf(true)
        var dismissed = false
        var chosen: ControlAction? = null
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(564.dp, 332.dp))) {
                PABoxTheme {
                    GameControlsPanel(settings, true, visible, 49, wide = true, dismiss = { dismissed = true }) {
                        chosen = it
                        when (it) {
                            ControlAction.ToggleControls -> visible = !visible
                            ControlAction.ToggleFps -> settings = settings.copy(showFps = !settings.showFps)
                            ControlAction.ToggleFullscreen -> settings = settings.copy(fullscreen = !settings.fullscreen)
                            else -> Unit
                        }
                    }
                }
            }
        }
        compose.onNodeWithText(label(R.string.map_tools)).assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText(label(R.string.game_menu_pan)).assertDoesNotExist()
        compose.onNodeWithText("75%").assertIsDisplayed()
        compose.onNodeWithText("60").assertIsDisplayed()
        compose.onNodeWithText(label(R.string.game_menu_keys)).assertIsOn().performClick().assertIsOff()
        compose.onNodeWithText(label(R.string.steam_show_fps)).assertIsOff().performClick().assertIsOn()
        compose.onNodeWithText(InstrumentationRegistry.getInstrumentation().targetContext
            .getString(R.string.steam_fps_value, 49)).assertIsDisplayed()
        compose.onNodeWithText(label(R.string.steam_fullscreen)).performScrollTo().assertIsOn().performClick().assertIsOff()
        compose.runOnIdle { assertFalse(dismissed) }
        compose.onNodeWithText(label(R.string.steam_resolution)).performScrollTo().performClick()
        compose.runOnIdle {
            assertTrue(dismissed)
            assertEquals(ControlAction.Resolution, chosen)
        }
    }

    @Test
    fun narrowGamePanelScrollsAndShowsOnlyAvailableTools() {
        var settings by mutableStateOf(GameSettings())
        var chosen: ControlAction? = null
        var dismissed = false
        compose.setContent {
            DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(DpSize(300.dp, 320.dp))) {
                PABoxTheme {
                    GameControlsPanel(settings, false, true, null, wide = false, dismiss = { dismissed = true }) {
                        chosen = it
                    }
                }
            }
        }
        compose.onNodeWithText(label(R.string.map_tools)).assertDoesNotExist()
        compose.onNodeWithText(label(R.string.game_menu_pan)).assertDoesNotExist()
        compose.runOnIdle { settings = settings.copy(touchAdaptation = false) }
        compose.onNodeWithText(label(R.string.game_menu_pan)).assertIsOff().performClick()
        compose.runOnIdle {
            assertFalse(dismissed)
            assertEquals(ControlAction.TogglePan, chosen)
        }
        compose.onNodeWithText(label(R.string.steam_max_fps)).performScrollTo().assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertTrue(dismissed)
            assertEquals(ControlAction.FrameRate, chosen)
        }
    }

    @Test
    fun directTouchHidesCursorAndMouseStickShowsIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.runOnUiThread {
            val overlay = testControls(context).apply {
                elements.clear()
                layout(0, 0, 120, 120)
            }
            var pointer = Offset.Zero
            var click: Pair<Binding, Offset>? = null
            overlay.setInputSink(object : InputControlsView.InputSink {
                override fun move(x: Int, y: Int) { pointer = Offset(x.toFloat(), y.toFloat()) }
                override fun binding(binding: Binding, pressed: Boolean, x: Int, y: Int) = Unit
                override fun tap(binding: Binding, x: Int, y: Int) {
                    click = binding to Offset(x.toFloat(), y.toFloat())
                }
                override fun toggleKeyboard() = Unit
                override fun confirmPlacement() = Unit
            })
            val bitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)

            fun cursorIsDrawn(): Boolean {
                bitmap.eraseColor(0)
                overlay.draw(canvas)
                return (0 until bitmap.height).any { y ->
                    (0 until bitmap.width).any { x -> bitmap.getPixel(x, y) != 0 }
                }
            }

            overlay.moveCursorTo(30f, 30f)
            assertTrue(cursorIsDrawn())
            overlay.hideCursor()
            assertFalse(cursorIsDrawn())
            overlay.moveCursorTo(40f, 50f, showCursor = false)
            assertEquals(Offset(40f, 50f), pointer)
            assertFalse(cursorIsDrawn())

            val stick = MouseStickElement(overlay, ControlElementDescription.mouseStick(0.5f, 0.5f))
            stick.sensitivity = 1f
            fun touchStick(action: Int, x: Float, y: Float) {
                val event = MotionEvent.obtain(0L, 100L, action, x, y, 0).apply {
                    source = InputDevice.SOURCE_TOUCHSCREEN
                }
                try {
                    assertTrue(stick.handleTouch(event))
                } finally {
                    event.recycle()
                }
            }
            touchStick(MotionEvent.ACTION_DOWN, 60f, 60f)
            touchStick(MotionEvent.ACTION_UP, 60f, 60f)
            assertEquals(Binding.MOUSE_LEFT to Offset(40f, 50f), click)
            assertTrue(cursorIsDrawn())

            touchStick(MotionEvent.ACTION_DOWN, 60f, 60f)
            touchStick(MotionEvent.ACTION_MOVE, 70f, 70f)
            assertEquals(Offset(50f, 60f), pointer)
            assertTrue(cursorIsDrawn())
            overlay.hideCursor()
        }
    }

    private fun label(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)
}
