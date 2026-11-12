package app.luma.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import app.luma.core.model.MediaAccessLevel
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Every enabled Library command row must actually run the host command. These are the four rows the
 * 13 November audit found enabled with no production binding; the test clicks each one and asserts
 * the matching [SettingsLibraryActions] callback, so an unwired row cannot return silently.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class LibraryCommandRowsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val actions =
        SettingsLibraryActions(
            managePhotoAccess = { calls += "access" },
            openTrash = { calls += "trash" },
            connectFolder = { calls += "folder" },
            openRecovery = { calls += "recovery" },
        )

    private fun show(page: String, access: MediaAccessLevel = MediaAccessLevel.Partial) {
        val env = testEnvironment()
        (env.facts as FakeSettingsFacts).library.value = LibraryFacts(access = access)
        val c = testController(env, SettingsDestination(page))
        c.library = actions
        rule.setContent {
            LumaTheme(darkTheme = false, reducedMotion = true) { SettingsContent(c) {} }
        }
        rule.waitForIdle()
    }

    @Test
    fun libraryRowsRunTheirHostCommands() {
        show("library")
        rule.onNodeWithText("Photo access").performClick()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Open Trash"))
        rule.onNodeWithText("Open Trash").performClick()
        assertEquals(listOf("access", "trash"), calls)
    }

    @Test
    fun sourcesRowsRunTheirHostCommands() {
        show("library.sources")
        rule.onNodeWithText("Connect a folder").performClick()
        rule.onNode(hasScrollAction()).performScrollToNode(hasText("Sources and recovery"))
        rule.onNodeWithText("Sources and recovery").performClick()
        assertEquals(listOf("folder", "recovery"), calls)
    }

    @Test
    fun fullAccessDisablesManageAccessInsteadOfOfferingADeadTap() {
        show("library", access = MediaAccessLevel.Full)
        rule.onNodeWithText("Photo access").assertIsNotEnabled()
        rule.onNodeWithText("Full photo access").assertIsDisplayed()
        rule.onNodeWithText("Manage access ↗").assertDoesNotExist()
        rule.runOnIdle { assertEquals(emptyList<String>(), calls) }
    }
}
