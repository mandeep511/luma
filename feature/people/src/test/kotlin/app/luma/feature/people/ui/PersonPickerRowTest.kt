package app.luma.feature.people.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import app.luma.core.model.PersonId
import app.luma.designsystem.component.LumaBottomSheet
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.people.model.PersonCard
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The move-to-a-person picker is a long horizontal row. It must open on the suggested face instead
 * of the first one, reach every face, and actually respond to a sideways drag inside the sheet.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class PersonPickerRowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun people(count: Long): List<PersonCard> =
        (1L..count).map { id ->
            PersonCard(
                id = PersonId(id),
                name = "P$id",
                photoCount = 4,
                isMe = false,
                hidden = false,
                pendingReview = 0,
                coverPinned = false,
                cover = null,
            )
        }

    private fun picker(suggested: Long?) {
        rule.setContent {
            LumaTheme {
                Box(Modifier.fillMaxSize()) {
                    PersonPickerSheet(
                        visible = true,
                        title = "Move to a different person",
                        people = people(40).toImmutableList(),
                        excludeId = null,
                        suggestedId = suggested,
                        images = FakeFaceImageLoader(),
                        confirmLabel = { "Move" },
                        onPick = {},
                        onDismiss = {},
                    )
                }
            }
        }
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
    }

    @Test
    fun opensOnTheSuggestedPersonInsteadOfTheFirstFace() {
        picker(suggested = 30L)

        // P1 is the first item; the row opened at P30, so the first face must be out of view.
        rule.onNodeWithText("P30").assertIsDisplayed()
        rule.onNodeWithText("P1").assertIsNotDisplayed()
    }

    @Test
    fun theRowCanReachBothEnds() {
        picker(suggested = 30L)
        val row = rule.onNodeWithTag(PICKER_ROW_TAG)

        row.performScrollToIndex(0)
        rule.waitForIdle()
        rule.onNodeWithText("P1").assertIsDisplayed()

        row.performScrollToIndex(39)
        rule.waitForIdle()
        rule.onNodeWithText("P40").assertIsDisplayed()
    }

    /**
     * Regression for the sheet's no-op overscroll effect returning zero without performing the
     * scroll: every touch scroll inside a sheet was dead, so the person row could not be swiped.
     * Robolectric's lazy-list range is unreliable, so this uses a plain horizontal scroller in the
     * same sheet, which exercises the exact same sheet-owned scroll path.
     */
    @Test
    fun aSidewaysDragInsideTheSheetMovesAHorizontalScroller() {
        rule.setContent {
            LumaTheme {
                Box(Modifier.fillMaxSize()) {
                    LumaBottomSheet(visible = true, onDismissRequest = {}, title = "Pick") {
                        Row(
                            Modifier.fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .testTag("plain-row")
                        ) {
                            for (index in 0 until 40) Box(Modifier.size(96.dp))
                        }
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()

        val row = rule.onNodeWithTag("plain-row")
        val before =
            row.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].value()
        row.performTouchInput { swipeLeft() }
        rule.mainClock.advanceTimeBy(400)
        rule.waitForIdle()
        val after =
            row.fetchSemanticsNode().config[SemanticsProperties.HorizontalScrollAxisRange].value()

        assertTrue(
            "a sideways drag must move the row (before=$before, after=$after)",
            after > before,
        )
    }
}
