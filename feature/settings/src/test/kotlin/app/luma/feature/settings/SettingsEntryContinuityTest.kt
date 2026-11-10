package app.luma.feature.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class SettingsEntryContinuityTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun roomBackReturnsToSettingsBeforeLeavingCaller() {
        val controller = testController(from = "Folders")
        var left = 0
        rule.setContent { LumaTheme { SettingsContent(controller) { left++ } } }
        rule.onNodeWithText("Appearance").performClick()
        rule.runOnIdle { assertEquals("appearance", controller.current.pageId) }
        rule.onNodeWithContentDescription("Back").performClick()
        rule.runOnIdle {
            assertEquals("root", controller.current.pageId)
            assertEquals(0, left)
        }
        rule.onNodeWithContentDescription("Back").performClick()
        rule.runOnIdle { assertEquals(1, left) }
    }
}
