package app.luma.designsystem

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import app.luma.designsystem.component.RootSwipe
import app.luma.designsystem.component.rootPageSwipe
import app.luma.designsystem.component.rootSwipeGuard
import app.luma.designsystem.theme.LumaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A horizontal carousel owns its own drags. The photographic memories shelf sits inside All, whose
 * root swipe is attached far above it; without the guard, a swipe over the shelf's caption or the
 * gap beside a cover changed the root page (Pixel 9 owner report, 3 December 2026).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w412dp-h915dp-port-420dpi")
class RootSwipeGuardTest {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aHorizontalDragOverAGuardedRegionNeverChangesRoot() {
        val selected = mutableListOf<Int>()
        rule.setContent {
            LumaTheme {
                Box(
                    Modifier.fillMaxSize()
                        .rootPageSwipe(
                            RootSwipe(
                                index = 0,
                                enabled = true,
                                scrolling = false,
                                onSelect = { selected += it },
                            )
                        )
                ) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f).fillMaxWidth().testTag(SHELF).rootSwipeGuard())
                        Box(Modifier.weight(1f).fillMaxWidth().testTag(PAGE))
                    }
                }
            }
        }
        rule.waitForIdle()

        rule.onNodeWithTag(SHELF).performTouchInput {
            swipeLeft(startX = width * .9f, endX = width * .1f)
        }
        rule.waitForIdle()
        assertTrue("the shelf owns its horizontal drag", selected.isEmpty())

        rule.onNodeWithTag(PAGE).performTouchInput {
            swipeLeft(startX = width * .9f, endX = width * .1f)
        }
        rule.waitForIdle()
        assertEquals("the page still pages", listOf(1), selected)
    }

    private companion object {
        const val SHELF = "memories_shelf"
        const val PAGE = "timeline"
    }
}
