package app.luma.designsystem

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.luma.designsystem.component.LumaRootInsets
import app.luma.designsystem.component.LumaRootScaffold
import app.luma.designsystem.foundation.LumaHeightClass
import app.luma.designsystem.foundation.LumaWindowInfo
import app.luma.designsystem.foundation.ProvideLumaWindowInfo
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The root scaffold's contract: content padded with [LumaRootInsets.contentBottom] always ends above
 * the floating dock, and the dock disappears in rail mode or when a selection/picker replaced it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port-420dpi")
class LumaRootScaffoldTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun contentPaddedWithContentBottomClearsTheDock() {
        var captured: LumaRootInsets? = null
        rule.setContent {
            LumaTheme {
                LumaRootScaffold(dock = { Box(Modifier.size(52.dp).testTag(DOCK)) }) { insets ->
                    captured = insets
                    Box(Modifier.fillMaxSize().padding(bottom = insets.contentBottom)) {
                        Box(Modifier.fillMaxSize().testTag(CONTENT))
                    }
                }
            }
        }
        rule.waitForIdle()

        val insets = requireNotNull(captured)
        assertTrue(
            "contentBottom must include the dock clearance",
            insets.contentBottom > insets.navigationBar,
        )
        val contentBottom = rule.onNodeWithTag(CONTENT).getUnclippedBoundsInRoot().bottom
        val dockTop = rule.onNodeWithTag(DOCK).getUnclippedBoundsInRoot().top
        assertTrue(
            "content ends at $contentBottom, dock starts at $dockTop",
            contentBottom <= dockTop,
        )
    }

    @Test
    fun dockIsHiddenWhileSelectionReplacesRootChrome() {
        rule.setContent {
            LumaTheme {
                LumaRootScaffold(
                    dock = { Box(Modifier.size(52.dp).testTag(DOCK)) },
                    dockVisible = false,
                ) {
                    Box(Modifier.fillMaxSize().testTag(CONTENT))
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag(DOCK).assertDoesNotExist()
        rule.onNodeWithTag(CONTENT).assertExists()
    }

    @Test
    fun railModeLeavesNoBottomDockAndOnlyTheNavigationInset() {
        var captured: LumaRootInsets? = null
        rule.setContent {
            ProvideLumaWindowInfo(LumaWindowInfo(heightClass = LumaHeightClass.Compact)) {
                LumaTheme {
                    LumaRootScaffold(dock = { Box(Modifier.size(52.dp).testTag(DOCK)) }) { insets ->
                        captured = insets
                        Box(Modifier.fillMaxSize().testTag(CONTENT))
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag(DOCK).assertDoesNotExist()
        val insets = requireNotNull(captured)
        assertEquals(
            "a rail adds no dock clearance",
            insets.navigationBar,
            insets.contentBottom,
        )
    }

    private companion object {
        const val DOCK = "root_dock"
        const val CONTENT = "root_content"
    }
}
