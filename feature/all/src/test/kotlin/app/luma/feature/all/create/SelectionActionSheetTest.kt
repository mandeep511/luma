package app.luma.feature.all.create

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.luma.core.model.PhotoSpace
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.all.CollectionsUi
import app.luma.feature.all.SelectionState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class SelectionActionSheetTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val presses = androidx.compose.runtime.mutableStateOf(0L)

    private fun show(
        selection: SelectionState,
        creationsAllowed: Boolean = true,
        space: PhotoSpace = PhotoSpace.Library,
        resolvePhotos: (suspend (List<Long>) -> List<Long>)? = null,
        onCreateCollage: (List<Long>) -> Unit = {},
    ) {
        rule.setContent {
            LumaTheme {
                Box(Modifier.fillMaxSize()) {
                    SelectionActionSheet(
                        selection = selection,
                        gridPress = presses.value,
                        resolvePhotos = resolvePhotos,
                        space = space,
                        collections = CollectionsUi(loaded = true),
                        collectionBusy = false,
                        creationsAllowed = creationsAllowed,
                        onOpen = null,
                        onShare = {},
                        onAddToCollection = {},
                        onCreateCollection = {},
                        onCreateCollage = onCreateCollage,
                        onMoveToLocked = {},
                        onMoveOut = if (space == PhotoSpace.Locked) ({}) else null,
                        onDelete = if (space == PhotoSpace.Locked) ({}) else null,
                        onTrash = {},
                        trashEnabled = { true },
                        onRetryCollections = {},
                    )
                }
            }
        }
    }

    @Test
    fun touchingGridFoldsCreationToolsAndKeepsTheSelection() {
        val selection = SelectionState().apply { start(1L) }
        show(selection)
        rule.onNodeWithText("Create").performClick()
        rule.onNodeWithText("Collage").assertIsDisplayed()
        rule.runOnIdle { presses.value++ }
        rule.waitForIdle()
        rule.onNodeWithText("Collage").assertDoesNotExist()
        rule.onNodeWithText("Share").assertIsDisplayed()
        assertEquals(listOf(1L), selection.explicitIds().toList())
    }

    @Test
    fun overviewOffersMoreThanCreateAndClosesWithoutClearingSelection() {
        val selection = SelectionState().apply { start(1L) }
        show(selection)
        rule.onNodeWithContentDescription("Show all actions").performClick()
        rule.onNodeWithText("Collage").assertIsDisplayed()
        rule.onNodeWithText("Hide from your library and search").assertIsDisplayed()
        rule.onNodeWithContentDescription("Hide tools").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Collage").assertDoesNotExist()
        assertEquals(listOf(1L), selection.explicitIds().toList())
    }

    @Test
    fun createOpensTheInlineTrayAndExplainsTheCollageLimit() {
        val selection = SelectionState().apply { start(1L) }
        show(selection)
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/reports/sheet-peek.png")
        rule.onNodeWithText("Create").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Collection").assertIsDisplayed()
        rule.onNodeWithText("Collage").assertIsDisplayed()
        rule.onNodeWithText("Choose 2–9 photos for a collage").assertIsDisplayed()
        rule.onRoot().captureRoboImage("build/reports/create-sheet.png")
    }

    @Test
    @Config(sdk = [35], qualifiers = "w320dp-h640dp-port-420dpi")
    fun theSheetHoldsOnANarrowPhone() {
        val selection =
            SelectionState().apply {
                start(1L)
                set(2L, true)
                set(3L, true)
            }
        show(selection)
        rule.onNodeWithText("Create").performClick()
        rule.waitForIdle()
        rule.onRoot().captureRoboImage("build/reports/create-sheet-narrow.png")
    }

    @Test
    fun collageIsTheExplicitSelectionAndOnlyWhenItFits() {
        var ids: List<Long>? = null
        val selection =
            SelectionState().apply {
                start(1L)
                set(2L, true)
                set(3L, true)
            }
        show(selection) { ids = it }
        rule.onNodeWithText("Create").performClick()
        rule.onNodeWithText("Collage").performClick()
        assertEquals(listOf(1L, 2L, 3L), ids)
    }

    @Test
    fun mixedSelectionKeepsPhotoOrderAndRejectsTooFewImages() {
        var ids: List<Long>? = null
        val selection = SelectionState().apply {
            start(7L)
            set(3L, true)
        }
        show(selection, resolvePhotos = { it.filter { id -> id != 3L } }) { ids = it }
        rule.onNodeWithText("Create").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Collage").assertHasNoClickAction()
        rule.runOnIdle { selection.set(2L, true) }
        rule.waitForIdle()
        rule.onNodeWithText("Use only the 2 photos in this selection").assertIsDisplayed()
        rule.onNodeWithText("Collage").performClick()
        assertEquals(listOf(7L, 2L), ids)
    }

    @Test
    fun switchingPanelsKeepsTheSelectionAndRefreshesTheCollagePreview() {
        val selection = SelectionState().apply { selectOnly(longArrayOf(8L, 4L)) }
        var opened: List<Long>? = null
        show(selection, resolvePhotos = { ids -> ids.filter { it != 5L } }) { opened = it }
        rule.onNodeWithContentDescription("Show all actions").performClick()
        rule.onNodeWithText("Arrange 2 photos in one image").assertIsDisplayed()
        rule.onNodeWithText("Add to").performClick()
        rule.onNodeWithText("New collection").assertIsDisplayed()
        rule.onNodeWithText("Collage").assertDoesNotExist()
        rule.onNodeWithText("Create").performClick()
        rule.runOnIdle { selection.selectOnly(longArrayOf(8L, 5L)) }
        rule.waitForIdle()
        rule.onNodeWithText("Collage").assertHasNoClickAction()
        rule.runOnIdle { selection.selectOnly(longArrayOf(4L, 9L)) }
        rule.waitForIdle()
        rule.onNodeWithText("Collage").performClick()
        assertEquals(listOf(4L, 9L), opened)
    }

    @Test
    fun collageSaysWhyTenPhotosIsTooManyAndDoesNotOpen() {
        var opened = false
        val selection =
            SelectionState().apply {
                start(1L)
                for (id in 2L..10L) set(id, true)
            }
        show(selection) { opened = true }
        rule.onNodeWithText("Create").performClick()
        rule.onNodeWithText("9 photos at most").assertIsDisplayed()
        rule.onNodeWithText("Collage").assertHasNoClickAction()
        assertEquals(false, opened)
    }

    @Test
    fun selectAllIsAScopeNotACollage() {
        val selection =
            SelectionState().apply {
                total = 12
                selectAll()
            }
        show(selection)
        rule.onNodeWithText("Create").performClick()
        rule.onNodeWithText("Select photos individually").assertIsDisplayed()
    }

    @Test
    fun explicitSelectionKeepsThePickOrder() {
        val selection = SelectionState()
        selection.start(3L)
        selection.set(1L, true)
        selection.set(9L, true)
        assertEquals(listOf(3L, 1L, 9L), selection.explicitIds().toList())
        selection.set(1L, false)
        assertEquals(listOf(3L, 9L), selection.explicitIds().toList())
    }

    @Test
    fun lockedSelectionHasNoVisibleCreationPath() {
        val selection = SelectionState().apply { start(1L) }
        show(selection, creationsAllowed = false, space = PhotoSpace.Locked)
        rule.onNodeWithText("Create").assertDoesNotExist()
        rule.onNodeWithText("Add to").assertDoesNotExist()
        rule.onNodeWithText("Move out of Locked").assertIsDisplayed()
    }

    @Test
    fun collectionAndTrashAreBothReachableInTheRail() {
        val selection = SelectionState().apply { start(1L) }
        show(selection)
        rule.onNodeWithText("Add to").assertIsDisplayed()
        rule.onNodeWithText("Trash").assertIsDisplayed()
    }
}
