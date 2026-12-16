package app.luma.feature.viewer

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.luma.core.model.MediaItem
import app.luma.core.model.PhotoAction
import app.luma.core.model.PhotoActions
import app.luma.core.model.PhotoSpace
import app.luma.core.model.PhotoSurface
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.fake.SampleMedia
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The More sheet is the same action provider as the grid batch bar, rendered as a menu. These tests
 * pin the words per scope and the rule that a click acts on the photo on screen at click time, not
 * the photo the sheet was built for.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class ViewerActionsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var item: MediaItem by mutableStateOf(SampleMedia.photo(1))
    private var acted: PhotoAction? = null
    private var actedId: Long? = null

    private fun show(space: PhotoSpace = PhotoSpace.Library, kind: MediaItem = item) {
        item = kind
        rule.setContent {
            LumaTheme {
                MoreSheet(
                    visible = true,
                    item = item,
                    space = space,
                    actions = PhotoActions.offers(PhotoSurface.Viewer, space, item.kind),
                    onDismiss = {},
                    onDetails = {},
                    onAction = { action, target ->
                        acted = action
                        actedId = target.id.value
                    },
                )
            }
        }
        rule.mainClock.advanceTimeBy(800)
    }

    @Test
    fun libraryMenuRendersTheProviderAndTrashIsReversible() {
        show()
        rule.onNodeWithText("Share").assertIsDisplayed()
        rule.onNodeWithText("Edit").assertIsDisplayed()
        rule.onNodeWithText("Add to collection").assertIsDisplayed()
        rule.onNodeWithText("Move to Locked").assertIsDisplayed()
        rule.onNodeWithText("Trash").assertIsDisplayed()
        rule.onNodeWithText("Move out of Locked").assertDoesNotExist()
        rule.onNodeWithText("Delete from Locked").assertDoesNotExist()
    }

    @Test
    fun lockedMenuOffersMoveOutAndPermanentDeleteOnly() {
        show(space = PhotoSpace.Locked)
        rule.onNodeWithText("Open with…").assertDoesNotExist()
        rule.onNodeWithText("Use as wallpaper or contact photo").assertDoesNotExist()
        rule.onNodeWithText("Move out of Locked").assertIsDisplayed()
        rule.onNodeWithText("Delete from Locked").assertIsDisplayed()
        rule.onNodeWithText("Move to Locked").assertDoesNotExist()
        rule.onNodeWithText("Trash").assertDoesNotExist()
    }

    @Test
    fun aClipIsNotOfferedMoveToLocked() {
        show(kind = SampleMedia.video(9))
        rule.onNodeWithText("Use as wallpaper or contact photo").assertDoesNotExist()
        rule.onNodeWithText("Slideshow").assertDoesNotExist()
        rule.onNodeWithText("Open with…").assertIsDisplayed()
        rule.onNodeWithText("Move to Locked").assertDoesNotExist()
        rule.onNodeWithText("Trash").assertIsDisplayed()
    }

    @Test
    fun actingAfterThePageChangesActsOnTheCurrentPhoto() {
        show()
        rule.onNodeWithText("Trash").performClick()
        assertEquals(PhotoAction.Delete, acted)
        assertEquals(1L, actedId)

        // The pager settled on the next photo while the sheet was up (a swipe behind it).
        rule.runOnIdle { item = SampleMedia.photo(2) }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithText("Trash").performClick()

        assertEquals(PhotoAction.Delete, acted)
        assertEquals("acted on the photo on screen, not the sheet's first item", 2L, actedId)
    }
}
