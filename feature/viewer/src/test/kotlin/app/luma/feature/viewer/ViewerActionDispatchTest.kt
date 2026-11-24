package app.luma.feature.viewer

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.PhotoSpace
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.details.DetailsSamples
import app.luma.feature.viewer.details.FakeViewerDetailsSource
import app.luma.feature.viewer.details.ViewerDetailsSource
import app.luma.feature.viewer.fake.SampleMedia
import app.luma.feature.viewer.pager.ViewerWindow
import app.luma.feature.viewer.testing.FakeViewerImageLoader
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The viewer's More sheet dispatches to the same consequences the grid offers: a reversible trash
 * outside Locked, a confirmed permanent delete inside it, and a confirmed move out.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class ViewerActionDispatchTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val deleted = ArrayList<MediaId>()
    private val movedOut = ArrayList<MediaId>()
    private val movedIn = ArrayList<MediaId>()

    private fun show(
        space: PhotoSpace,
        item: MediaItem = SampleMedia.photo(1),
        detailsSource: ViewerDetailsSource = FakeViewerDetailsSource(),
    ) {
        rule.setContent {
            LumaTheme {
                ViewerContent(
                    window =
                        ViewerWindow(
                            listOf(item, SampleMedia.photo(2)).toImmutableList(),
                            moreBefore = false,
                            moreAfter = false,
                        ),
                    initialId = item.id,
                    favourite = false,
                    images = FakeViewerImageLoader(),
                    detailsSource = detailsSource,
                    onPageSettled = {},
                    onToggleFavourite = {},
                    onNavigate = {},
                    onBack = {},
                    animateOpen = false,
                    space = space,
                    onDelete = { deleted += it },
                    onMoveOutOfLocked = { movedOut += it },
                    onMoveToLocked = { movedIn += it },
                )
            }
        }
        rule.mainClock.advanceTimeBy(800)
    }

    private fun openMore() {
        rule.onAllNodesWithContentDescription("More options")[0].performClick()
        rule.mainClock.advanceTimeBy(600)
    }

    @Test
    fun detailsShowCatalogHeadlineWhileSourceIsStillWaiting() {
        show(
            PhotoSpace.Library,
            DetailsSamples.whatsappItem,
            ViewerDetailsSource { flow { awaitCancellation() } },
        )
        openMore()
        rule.onNodeWithText("Details").performClick()
        rule.mainClock.advanceTimeBy(650)
        rule.onNodeWithText("Saved from WhatsApp").assertIsDisplayed()
    }

    @Test
    fun swipeUpShowsDetailsWhileEnrichmentIsBlocked() {
        show(
            PhotoSpace.Library,
            DetailsSamples.whatsappItem,
            ViewerDetailsSource { flow { awaitCancellation() } },
        )
        rule.onAllNodesWithContentDescription("Photo", substring = true)[0].performTouchInput {
            swipeUp()
        }
        rule.mainClock.advanceTimeBy(650)
        rule.onNodeWithText("Saved from WhatsApp").assertIsDisplayed()
    }

    @Test
    fun libraryTrashAsksWithTheGridWordsThenDispatches() {
        show(PhotoSpace.Library)
        openMore()
        rule.onNodeWithText("Trash").performClick()
        rule.onNodeWithText("Move 1 item to Trash?").assertIsDisplayed()
        rule.onNodeWithText("Move to Trash").performClick()

        rule.runOnIdle { assertEquals(listOf(MediaId(1)), deleted) }
    }

    @Test
    fun lockedDeleteAsksForConfirmationAndIsPermanent() {
        show(PhotoSpace.Locked)
        openMore()
        rule.onNodeWithText("Delete from Locked").performClick()
        rule.onNodeWithText("Delete 1 photo from Locked?").assertIsDisplayed()
        rule.onNodeWithText("Delete").performClick()

        rule.runOnIdle { assertEquals(listOf(MediaId(1)), deleted) }
    }

    @Test
    fun moveOutOfLockedIsConfirmedBeforeItDispatches() {
        show(PhotoSpace.Locked)
        openMore()
        rule.onNodeWithText("Move out of Locked").performClick()
        rule.onNodeWithText("Move 1 photo out of Locked?").assertIsDisplayed()
        rule.onNodeWithText("Move out").performClick()

        rule.runOnIdle { assertEquals(listOf(MediaId(1)), movedOut) }
    }

    @Test
    fun moveToLockedDispatchesWithoutASecondDialog() {
        show(PhotoSpace.Library)
        openMore()
        rule.onNodeWithText("Move to Locked").performClick()

        rule.runOnIdle { assertEquals(listOf(MediaId(1)), movedIn) }
    }
}
