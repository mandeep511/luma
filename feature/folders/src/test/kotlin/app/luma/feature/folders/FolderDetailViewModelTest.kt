package app.luma.feature.folders

import app.luma.core.common.LumaError
import app.luma.core.model.FolderId
import app.luma.core.model.MediaId
import app.luma.core.model.SourceId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FolderDetailViewModelTest {
    private val items = (1L..300L).map { timelineItem(it) }
    private val folders =
        FakeFolders(
            listOf(folderSummary(1, "Camera", count = 300), folderSummary(2, "Goa", count = 4)),
            mapOf(1L to items),
        )
    private val collections = FakeCollections()
    private lateinit var trash: FakeTrash
    private lateinit var vm: FolderDetailViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        trash = FakeTrash(RuntimeEnvironment.getApplication())
        vm =
            FolderDetailViewModel(
                folders = folders,
                collections = collections,
                trash = trash,
                media = FakeMedia(),
                thumbnails = FakePipeline(),
            )
        vm.load(GridSource.OfFolder(FolderId(1)))
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private fun selection(vararg ids: Long) =
        SelectionSnapshot(allSelected = false, ids = ids, count = ids.size)

    // Paging ---------------------------------------------------------------------------------

    @Test
    fun firstPageIsSmallThenPagesAppendUntilTheEnd() {
        assertEquals(120, vm.items.items.size)
        assertFalse(vm.items.endReached)
        vm.loadMore()
        assertEquals(300, vm.items.items.size)
        assertTrue(vm.items.endReached)
        // Keys are media ids in catalog order: no duplicates, no gaps.
        assertEquals((1L..300L).toList(), vm.items.items.map { it.id.value })
    }

    @Test
    fun loadMoreAfterTheEndIsANoOp() {
        vm.loadMore()
        val before = vm.items
        vm.loadMore()
        assertTrue(before === vm.items)
    }

    @Test
    fun switchingSortResetsPaging() {
        vm.loadMore()
        vm.updateSort(app.luma.core.model.MediaSort.Added)
        assertEquals(120, vm.items.items.size)
    }

    @Test
    fun loadingAnotherSourceResetsTheGridBeforeItsFirstPage() {
        vm.load(GridSource.OfFolder(FolderId(2)))
        assertTrue(vm.items.items.isEmpty())
        assertTrue(vm.items.endReached)
    }

    @Test
    fun collectionSortReachesTheRepository() {
        collections.all.value = listOf(mediaCollection(7, "Trip"))
        collections.members = mapOf(7L to (1L..5L).map { timelineItem(it) })
        vm.load(GridSource.OfCollection(app.luma.core.model.CollectionId(7)))
        assertEquals(app.luma.core.model.MediaSort.Taken, collections.lastSort)
        assertEquals(5, vm.items.items.size)

        vm.updateSort(app.luma.core.model.MediaSort.Added)
        assertEquals(app.luma.core.model.MediaSort.Added, collections.lastSort)
        assertEquals(5, vm.items.items.size)
    }

    @Test
    fun headerTracksTheFolderAndReportsAMissingOne() = runTest {
        assertTrue(vm.header.first { it is DetailHeader.OfFolder } is DetailHeader.OfFolder)
        folders.all.value = emptyList()
        assertEquals(DetailHeader.Missing, vm.header.first { it is DetailHeader.Missing })
    }

    @Test
    fun aGrowingFolderReloadsWhatIsLoadedWithoutResettingScroll() = runTest {
        vm.loadMore()
        val before = vm.items.items.size
        folders.all.value = listOf(folderSummary(1, "Camera", count = 301), folderSummary(2, "Goa"))
        assertEquals(before, vm.items.items.size)
        assertEquals((1L..300L).toList(), vm.items.items.map { it.id.value })
    }

    // Selection resolve -----------------------------------------------------------------------

    @Test
    fun invertedSelectAllResolvesTheWholeFolderMinusExclusions() = runTest {
        val ids =
            vm.resolve(SelectionSnapshot(allSelected = true, ids = longArrayOf(3, 4), count = 298))
        assertEquals(298, ids.size)
        assertTrue(ids.none { it.value == 3L || it.value == 4L })
    }

    @Test
    fun explicitSelectionResolvesWithoutPaging() = runTest {
        assertEquals(listOf(MediaId(5), MediaId(9)), vm.resolve(selection(5, 9)))
    }

    // Trash and consent -----------------------------------------------------------------------

    @Test
    fun trashLeavesTheGridAtOnceAndOffersUndo() = runTest {
        vm.trash(selection(1, 2))
        assertTrue(vm.items.items.none { it.id.value == 1L || it.id.value == 2L })
        val message = vm.messages.first()
        assertTrue(message is FolderMessage.Trashed)
        assertEquals(2, (message as FolderMessage.Trashed).count)
        assertTrue(message.undo != null)
    }

    @Test
    fun trashingTheOnlyPageReachesTheEndInsteadOfLeavingASkeleton() = runTest {
        folders.setMedia(2, 120)
        vm.load(GridSource.OfFolder(FolderId(2)))
        advanceUntilIdle()
        val page = (1L..120L).map { 20_000L + it }
        // The only page is fully loaded (and therefore at the end) before it is trashed.
        assertTrue(vm.items.items.isNotEmpty())
        folders.removed += page
        vm.trash(
            SelectionSnapshot(allSelected = false, ids = page.toLongArray(), count = page.size)
        )
        advanceUntilIdle()

        assertTrue(vm.items.items.isEmpty())
        assertTrue(
            "items=${vm.items.items.size} end=${vm.items.endReached} loading=${vm.items.loading}",
            vm.items.endReached,
        )
    }

    @Test
    fun consentIsRequestedOnceAndTheResultCompletesTheTrash() = runTest {
        trash.needsConsent = true
        vm.trash(selection(1, 2))
        val request = vm.consentRequests.first()
        assertEquals(9L, request.ticket)
        // Nothing disappears until the system dialog is granted.
        assertTrue(vm.items.items.any { it.id.value == 1L })

        vm.onConsentResult(request.ticket, granted = true)
        val message = vm.messages.first()
        assertTrue(message is FolderMessage.Trashed)
        assertEquals(listOf(9L to true), trash.consentResults)
    }

    @Test
    fun declinedConsentChangesNothingAndSaysSo() = runTest {
        trash.needsConsent = true
        vm.trash(selection(1, 2))
        val request = vm.consentRequests.first()
        vm.onConsentResult(request.ticket, granted = false)
        assertEquals(FolderMessage.ConsentDeclined, vm.messages.first())
        assertTrue(vm.items.items.any { it.id.value == 1L })
    }

    @Test
    fun anUnknownConsentTicketIsReportedNotSwallowed() = runTest {
        vm.onConsentResult(ticket = 404L, granted = true)
        assertEquals(FolderMessage.Failed(LumaError.NotFound), vm.messages.first())
    }

    // Organize: collection ---------------------------------------------------------------------

    @Test
    fun addToCollectionKeepsFilesAndOffersUndo() = runTest {
        vm.organize.open(selection(1, 2, 3))
        vm.organize.chooseCollection()
        assertTrue(vm.organize.stage is OrganizeStage.ChooseCollection)
        vm.organize.addTo(mediaCollection(7, "Trip"))
        assertTrue(vm.organize.stage is OrganizeStage.Idle)
        assertEquals(listOf(MediaId(1), MediaId(2), MediaId(3)), collections.added.single().second)

        val message = vm.messages.first()
        assertTrue(message is FolderMessage.AddedToCollection)
        vm.undo(message)
        assertEquals(1, collections.undone.size)
        // The photos never left the folder.
        assertTrue(vm.items.items.any { it.id.value == 1L })
    }

    @Test
    fun newCollectionStartsWithTheSelection() = runTest {
        vm.organize.open(selection(1, 2))
        vm.organize.chooseCollection()
        vm.organize.createCollection("  Goa  ")
        assertEquals("Goa", collections.created.single().first)
        assertEquals(listOf(MediaId(1), MediaId(2)), collections.created.single().second)
    }

    // Organize: move and copy ------------------------------------------------------------------

    private fun reviewMove(copy: Boolean = false): OrganizeStage.Review {
        vm.organize.open(selection(1, 2, 3))
        vm.organize.chooseDestination(copy)
        vm.organize.pickDestination(SourceId(1), "Pictures/Goa", "Goa")
        return vm.organize.stage as OrganizeStage.Review
    }

    @Test
    fun moveIsReviewedBeforeAnythingRuns() {
        val review = reviewMove()
        assertEquals("Pictures/Goa", review.plan.destinationRelativePath)
        assertTrue(folders.executed.isEmpty())
        assertEquals(3, review.ids.size)
    }

    @Test
    fun confirmedMoveRunsRemovesItemsAndOffersUndoBackToTheOrigin() = runTest {
        reviewMove()
        vm.organize.confirm()
        assertTrue(vm.organize.stage is OrganizeStage.Idle)
        assertEquals(1, folders.executed.size)
        assertTrue(vm.items.items.none { it.id.value in 1L..3L })

        val message = vm.messages.first()
        assertEquals(FolderMessage.Moved(3, "Goa", copy = false, undoable = true), message)

        vm.undo(message)
        val reverse = folders.planned.last()
        assertEquals("DCIM/Camera", reverse.destinationRelativePath)
        assertFalse(reverse.copy)
        assertEquals(2, folders.executed.size)
    }

    @Test
    fun copyKeepsOriginalsAndIsNotUndoable() = runTest {
        reviewMove(copy = true)
        vm.organize.confirm()
        assertTrue(vm.items.items.any { it.id.value == 1L })
        assertEquals(
            FolderMessage.Moved(3, "Goa", copy = true, undoable = false),
            vm.messages.first(),
        )
    }

    @Test
    fun aBlockedPlanCannotBeConfirmed() {
        folders.plan = { ids, copy -> movePlan(ids, copy, blocked = "Not enough space") }
        reviewMove()
        vm.organize.confirm()
        assertTrue(vm.organize.stage is OrganizeStage.Review)
        assertTrue(folders.executed.isEmpty())
    }

    @Test
    fun aPlanFailureReturnsToTheDestinationList() = runTest {
        folders.planFailure = LumaError.NoSpace
        vm.organize.open(selection(1))
        vm.organize.chooseDestination(copy = false)
        vm.organize.pickDestination(SourceId(1), "Pictures/Goa", "Goa")
        assertTrue(vm.organize.stage is OrganizeStage.ChooseDestination)
        assertEquals(FolderMessage.Failed(LumaError.NoSpace), vm.messages.first())
    }

    @Test
    fun partialFailureKeepsTheFailedSubsetSelectedAndRetriesOnlyThat() {
        folders.failIds = setOf(MediaId(2))
        reviewMove()
        vm.organize.confirm()
        val result = vm.organize.stage as OrganizeStage.Result
        assertEquals(listOf(MediaId(2)), result.done.failed)
        assertArrayEquals(longArrayOf(2L), vm.restoreSelection)

        folders.failIds = emptySet()
        vm.organize.retryFailed()
        val retry = vm.organize.stage as OrganizeStage.Review
        assertEquals(listOf(MediaId(2)), retry.ids)
        // Items that already moved are not repeated.
        assertEquals(listOf(MediaId(2)), folders.planned.last().items)
    }

    @Test
    fun switchingSourceDropsThePreviousFoldersPendingRetry() {
        folders.failIds = setOf(MediaId(2))
        reviewMove()
        vm.organize.confirm()
        assertArrayEquals(longArrayOf(2L), vm.restoreSelection)

        vm.load(GridSource.OfFolder(FolderId(2)))

        // A "keep the failed subset selected" request for folder 1 must not re-select those ids
        // when the detail pane moves to folder 2.
        org.junit.Assert.assertNull(vm.restoreSelection)
    }

    @Test
    fun backStepsFromReviewToDestinationsThenCloses() {
        reviewMove()
        vm.organize.back()
        assertTrue(vm.organize.stage is OrganizeStage.ChooseDestination)
        vm.organize.back()
        assertTrue(vm.organize.stage is OrganizeStage.Idle)
    }

    @Test
    fun originFolderIsNotOfferedAsADestinationForAMove() {
        reviewMove()
        val origin = folderSummary(1, "Camera")
        assertTrue(vm.organize.isOrigin(origin))
        assertFalse(vm.organize.isOrigin(folderSummary(2, "Goa")))
    }
}
