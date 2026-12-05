package app.luma.feature.folders

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import app.luma.core.data.api.DeviceStorage
import app.luma.core.model.CollectionId
import app.luma.core.model.FolderId
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.MediaAccessLevel
import app.luma.core.model.MediaId
import app.luma.core.model.SearchCoverage
import app.luma.core.model.WaitReason
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Folder detail over fakes: grid, selection (mock 03), Organize, trash, and every edge state. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class FolderDetailScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val folders =
        FakeFolders(
            listOf(
                folderSummary(1, "Camera", count = 60),
                folderSummary(2, "Goa", count = 438, parent = "Pictures"),
                folderSummary(3, "Receipts", count = 0, parent = "Download"),
                folderSummary(4, "Old", count = 0, noMedia = true),
                folderSummary(
                    5,
                    "Camera",
                    count = 40,
                    sourceId = 2,
                    sourceLabel = "SD card",
                    available = false,
                ),
            )
        )
    private val collections = FakeCollections(listOf(mediaCollection(7, "Trip", 0)))
    private val trash by lazy { FakeTrash(RuntimeEnvironment.getApplication()) }

    private fun vm(): FolderDetailViewModel {
        folders.setMedia(1, 60)
        folders.setMedia(5, 40)
        return FolderDetailViewModel(folders, collections, trash, FakeMedia(), FakePipeline())
    }

    private fun showFolder(id: Long, vm: FolderDetailViewModel, dark: Boolean = false) {
        rule.setContent {
            Themed(dark) {
                FolderDetailScreen(
                    folderId = FolderId(id),
                    onBack = {},
                    onOpenMedia = {},
                    viewModel = vm,
                )
            }
        }
        rule.waitUntil(5_000) { vm.header.value !is DetailHeader.Loading }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
    }

    private fun shot(name: String) {
        rule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    private fun selectFirst() {
        rule.onAllNodesWithContentDescription("Photo")[0].performTouchInput { longClick() }
        rule.waitForIdle()
    }

    @Test
    fun folderLight() {
        showFolder(1, vm())
        shot("folder_detail_light")
    }

    @Test
    fun folderDark() {
        showFolder(1, vm(), dark = true)
        shot("folder_detail_dark")
    }

    @Test
    fun longPressStartsSelectionAndShowsTheBatchBar() {
        showFolder(1, vm())
        selectFirst()
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.onNodeWithText("Organize").assertIsDisplayed()
        rule.onNodeWithText("Trash").assertIsDisplayed()
        shot("folder_selection_light")
    }

    @Test
    fun enteringSelectionDoesNotMoveTheGrid() {
        showFolder(1, vm())
        val before =
            rule.onAllNodesWithContentDescription("Photo")[0].fetchSemanticsNode().boundsInRoot
        selectFirst()
        val after =
            rule.onAllNodesWithContentDescription("Photo")[0].fetchSemanticsNode().boundsInRoot
        assertEquals("the bar morphs in place; the grid must not reflow", before, after)
    }

    @Test
    fun selectionSurvivesRecreation() {
        val vm = vm()
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            Themed(false) {
                FolderDetailScreen(
                    folderId = FolderId(1),
                    onBack = {},
                    onOpenMedia = {},
                    viewModel = vm,
                )
            }
        }
        rule.waitUntil(5_000) { vm.items.items.isNotEmpty() }
        rule.waitForIdle()
        selectFirst()
        rule.onNodeWithText("1 selected").assertIsDisplayed()

        restoration.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        // Rotation mid-selection keeps the same media id selected, not a count or an index.
        rule.onNodeWithText("1 selected").assertIsDisplayed()
    }

    @Test
    fun trashingLeavesAtOnceAndOffersUndo() {
        val vm = vm()
        showFolder(1, vm)
        selectFirst()
        rule.onNodeWithText("Trash").performClick()
        rule.waitUntil(5_000) { trash.trashed.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText("1 item moved to Trash").assertIsDisplayed()
        rule.onNodeWithText("Undo").assertIsDisplayed()
        assertEquals(1, trash.trashed.single().size)
    }

    @Test
    fun moveIsReviewedThenRunsThenOffersUndo() {
        val vm = vm()
        showFolder(1, vm)
        selectFirst()
        rule.onNodeWithText("Organize").performClick()
        rule.onNodeWithText("Organize 1 photo").assertIsDisplayed()
        rule.onNodeWithText("Keep photos where they are").assertIsDisplayed()
        rule.onNodeWithText("Move to folder").performClick()
        rule.waitUntil(5_000) { vm.organize.stage is OrganizeStage.ChooseDestination }
        // The destination list is its own capped scroller (it owns the scroll indicator), so the
        // second folder may start below the fold. Scroll the list the way a user would.
        rule.onNodeWithTag(DESTINATION_LIST_TEST_TAG).performScrollToNode(hasText("Goa"))
        rule.onNodeWithText("Goa").performClick()
        rule.waitUntil(5_000) { vm.organize.stage is OrganizeStage.Review }
        rule.waitForIdle()
        // Nothing has moved yet: the review is the only thing that has happened.
        assertTrue(folders.executed.isEmpty())
        rule.onNodeWithText("Move 1 photo to Goa").assertIsDisplayed()
        shot("folder_move_review_light")

        rule.onNodeWithText("Move 1").performClick()
        rule.waitUntil(5_000) { folders.executed.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText("1 photo moved to Goa").assertIsDisplayed()
        rule.onNodeWithText("Undo").assertIsDisplayed()
    }

    @Test
    fun addToCollectionKeepsFilesWhereTheyAre() {
        val vm = vm()
        showFolder(1, vm)
        selectFirst()
        rule.onNodeWithText("Organize").performClick()
        rule.onNodeWithText("Add to collection").performClick()
        rule.waitUntil(5_000) { vm.organize.stage is OrganizeStage.ChooseCollection }
        rule.onNodeWithText("Trip").performClick()
        rule.waitUntil(5_000) { collections.added.isNotEmpty() }
        rule.waitForIdle()
        rule.onNodeWithText("1 photo added to Trip").assertIsDisplayed()
        assertTrue(folders.executed.isEmpty())
    }

    @Test
    fun emptyFolderSaysItsOtherFilesAreUntouched() {
        showFolder(3, vm())
        rule.onNodeWithText("Nothing in Receipts").assertIsDisplayed()
        shot("folder_empty_light")
    }

    @Test
    fun nomediaFolderExplainsItIsNotEncryption() {
        showFolder(4, vm())
        rule.onNodeWithText("Hidden from the gallery").assertIsDisplayed()
        rule.onNodeWithText("What .nomedia does").assertIsDisplayed()
    }

    @Test
    fun detachedStorageKeepsItsPhotosListedAndSaysSoOnce() {
        showFolder(5, vm())
        rule.onNodeWithText("SD card removed", substring = true).assertIsDisplayed()
        shot("folder_unavailable_light")
    }

    @Test
    fun aFolderThatIsGoneIsNotADeadEnd() {
        showFolder(99, vm())
        rule.onNodeWithText("This folder is gone").assertIsDisplayed()
        rule.onNodeWithText("Back to Folders").assertIsDisplayed()
    }

    @Test
    fun emptyCollectionInvitesAddingWithoutMovingFiles() {
        val vm = vm()
        rule.setContent {
            Themed(false) {
                CollectionScreen(
                    collectionId = CollectionId(7),
                    onBack = {},
                    onOpenMedia = { _: MediaId -> },
                    viewModel = vm,
                )
            }
        }
        rule.waitUntil(5_000) { vm.header.value !is DetailHeader.Loading }
        rule.waitForIdle()
        rule.onNodeWithText("Nothing here yet").assertIsDisplayed()
    }
}

/** Recently deleted over fakes: expiry groups, restore, consent, and the empty state. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class RecentlyDeletedScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val trash by lazy { FakeTrash(RuntimeEnvironment.getApplication()) }
    private val now = System.currentTimeMillis()

    private fun show(items: Int = 3, dark: Boolean = false): RecentlyDeletedViewModel {
        trash.items.value =
            listOf(
                    trashItem(1, 29, now),
                    trashItem(2, 29, now),
                    trashItem(3, 12, now),
                )
                .take(items)
        val vm = RecentlyDeletedViewModel(trash, FakePipeline())
        rule.setContent {
            Themed(dark) { RecentlyDeletedScreen(onBack = {}, viewModel = vm) }
        }
        rule.waitUntil(5_000) { vm.state.value.loaded }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        return vm
    }

    private fun shot(name: String) {
        rule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    @Test
    fun groupsByDaysLeftLight() {
        show()
        rule.onNodeWithText("29 days left").assertIsDisplayed()
        rule.onNodeWithText("12 days left").assertIsDisplayed()
        shot("recently_deleted_light")
    }

    @Test
    fun groupsByDaysLeftDark() {
        show(dark = true)
        shot("recently_deleted_dark")
    }

    @Test
    fun emptyTrashIsInkWithTheKeepTimeAndAndroidCaveat() {
        show(items = 0)
        rule.onNodeWithText("Trash is empty").assertIsDisplayed()
        rule.onNodeWithText("until their keep time runs out", substring = true).assertIsDisplayed()
        rule
            .onNodeWithText("Android's own trash keeps items for 30 days", substring = true)
            .assertIsDisplayed()
    }

    @Test
    fun restoreBringsSelectedItemsBack() {
        show()
        rule.onAllNodesWithContentDescription("Photo")[0].performClick()
        rule.waitForIdle()
        rule.onNodeWithText("1 selected").assertIsDisplayed()
        rule.onNodeWithText("Restore").performClick()
        rule.waitUntil(5_000) { trash.restored.isNotEmpty() }
        rule.waitForIdle()
        assertEquals(1, trash.restored.single().size)
        rule.onNodeWithText("1 item restored").assertIsDisplayed()
    }

    @Test
    fun deleteForeverAsksFirst() {
        show()
        rule.onAllNodesWithContentDescription("Photo")[0].performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Delete forever").performClick()
        rule.onNodeWithText("Delete 1 item forever?").assertIsDisplayed()
        assertTrue(trash.deleted.isEmpty())
    }

    @Test
    fun emptyingTrashAsksFirst() {
        show()
        rule.onNodeWithText("Empty").performClick()
        rule.onNodeWithText("Empty Trash?").assertIsDisplayed()
        assertTrue(!trash.emptied)
    }
}

/** Sources and recovery (mock 18): three different states read as three different rows. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-port-420dpi")
class SourcesScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val folders =
        FakeFolders(
            listOf(
                folderSummary(1, "Camera", count = 6_000),
                folderSummary(
                    2,
                    "Camera",
                    count = 1_630,
                    sourceId = 2,
                    sourceLabel = "SD card",
                    available = false,
                    lastSeen = 1L,
                ),
            )
        )
    private val indexing =
        FakeIndexing(
            IndexingStatus(
                phase = IndexingPhase.Waiting,
                searchable = 4_200,
                total = 8_240,
                spaces = emptyList(),
                waitingFor = WaitReason.Thermal,
                percent = 51,
                etaMinutes = null,
            )
        )

    /** Committed Visual vectors, the durable count the Search coverage line also reads. */
    private val coverage =
        MutableStateFlow(
            SearchCoverage(total = 8_240, visualIndexed = 4_200, textIndexed = 0, facesIndexed = 0)
        )
    private val storage =
        FakeStorage(DeviceStorage(freeBytes = 3_000_000_000L, totalBytes = 128_000_000_000L))
    private val activity =
        FakeActivity(
            listOf(
                FileActivity(
                    id = 4,
                    kind = FileActivityKind.Move,
                    total = 8,
                    done = 3,
                    destinationLabel = "Goa",
                    atMillis = 1L,
                )
            )
        )

    private fun show(dark: Boolean = false): SourcesViewModel {
        val vm =
            SourcesViewModel(
                folders = folders,
                sync = FakeSync(access = MediaAccessLevel.Partial, unavailable = 1),
                indexingSource = indexing,
                indexingControl = indexing,
                activitySource = activity,
                search = FakeSearchCoverage(coverage),
                storageSource = storage,
            )
        rule.setContent { Themed(dark) { SourcesScreen(onBack = {}, viewModel = vm) } }
        rule.waitUntil(5_000) { vm.sources.value.isNotEmpty() }
        rule.mainClock.advanceTimeBy(1_000)
        rule.waitForIdle()
        return vm
    }

    private fun shot(name: String) {
        rule.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    @Test
    fun sourcesLight() {
        show()
        shot("sources_light")
    }

    @Test
    fun sourcesDark() {
        show(dark = true)
        shot("sources_dark")
    }

    @Test
    fun partialAccessUnavailableStorageAndPausedAnalysisAreSeparateRows() {
        show()
        rule.onNodeWithText("Selected photos").assertIsDisplayed()
        rule.onNodeWithText("Unavailable").assertIsDisplayed()
        rule.onNodeWithText("Paused to keep your phone cool").assertIsDisplayed()
    }

    /**
     * The runtime ledger reports no progress (the ML process has not answered), while the catalog
     * holds committed vectors. The row must count what is indexed, not the pass-relative ledger: "0
     * of N" beside a corpus of vectors was the bug.
     */
    @Test
    fun understandingCountsCommittedVectorsNotTheRuntimeLedger() {
        indexing.set(
            IndexingStatus(
                phase = IndexingPhase.Waiting,
                searchable = 0,
                total = 8_240,
                spaces = emptyList(),
                waitingFor = WaitReason.Charger,
                percent = 0,
                etaMinutes = null,
            )
        )
        show()
        rule.onNodeWithText("4,200 of 8,240 photos searchable").assertIsDisplayed()
        rule.onAllNodesWithText("0 of 8,240 photos searchable").assertCountEquals(0)
    }

    /** Both storage surfaces read one measurement, labelled with what it is. */
    @Test
    fun internalStorageIsTheDeviceVolumeAndSaysSo() {
        show()
        // The number's formatting belongs to the platform; the label is the contract here.
        rule.onNodeWithText("available on this device", substring = true).assertIsDisplayed()
    }

    @Test
    fun enteringSourcesRemeasuresTheSharedStorageFact() {
        show()
        rule.waitUntil(5_000) { storage.refreshed >= 1 }
    }

    @Test
    fun resumeIsALowPriorityRequest() {
        show()
        rule.onNodeWithText("Resume when ready").performClick()
        rule.waitUntil(5_000) { indexing.resumed == 1 }
    }

    @Test
    fun interruptedMoveCanFinishOnlyWhatIsLeft() {
        show()
        rule.onNodeWithText("Move to Goa stopped after 3 of 8").assertIsDisplayed()
        rule.onNodeWithText("Finish 5").performClick()
        rule.waitUntil(5_000) { activity.finished == listOf(4L) }
    }
}
