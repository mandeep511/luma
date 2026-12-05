package app.luma.feature.folders

import app.luma.core.data.api.FoldersRepository
import app.luma.core.model.FolderId
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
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
class FolderRefreshTest {
    private val folders = FakeFolders(
        listOf(folderSummary(1, "Camera", count = 1), folderSummary(2, "Trip", count = 4))
    )

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm(source: FoldersRepository): FolderDetailViewModel = FolderDetailViewModel(
        folders = source,
        collections = FakeCollections(),
        trash = FakeTrash(RuntimeEnvironment.getApplication()),
        media = FakeMedia(),
        thumbnails = FakePipeline(),
    )

    @Test
    fun switchingSourcesDoesNotCancelOrDebounceTheNewFirstPage() = runTest {
        val firstPage = CompletableDeferred<Unit>()
        var tripReads = 0
        var cancelled = false
        val source = object : FoldersRepository by folders {
            override suspend fun mediaPage(
                id: FolderId, sort: MediaSort, after: TimelineItem?, limit: Int,
            ): List<TimelineItem> {
                if (id.value == 2L) {
                    tripReads++
                    try {
                        firstPage.await()
                    } catch (e: CancellationException) {
                        cancelled = true
                        throw e
                    }
                }
                return listOf(timelineItem(id.value))
            }
        }
        val vm = vm(source)
        vm.load(GridSource.OfFolder(FolderId(1)))
        runCurrent()
        vm.load(GridSource.OfFolder(FolderId(2)))
        runCurrent()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(1, tripReads)
        assertFalse(cancelled)
        firstPage.complete(Unit)
        runCurrent()
        assertEquals(MediaId(2), vm.items.items.single().id)
    }

    @Test
    fun continuousHeaderChangesCannotStarveAnAdmittedReadAndQueueOnlyOneTrailingPass() = runTest {
        val refresh = CompletableDeferred<Unit>()
        var reads = 0
        var cancelled = false
        val source = object : FoldersRepository by folders {
            override suspend fun mediaPage(
                id: FolderId, sort: MediaSort, after: TimelineItem?, limit: Int,
            ): List<TimelineItem> {
                val pass = ++reads
                if (pass == 2) {
                    try {
                        refresh.await()
                    } catch (e: CancellationException) {
                        cancelled = true
                        throw e
                    }
                }
                return listOf(timelineItem(1).copy(revision = pass.toLong()))
            }
        }
        val vm = vm(source)
        vm.load(GridSource.OfFolder(FolderId(1)))
        runCurrent()
        // Keep invalidating across several admission windows, including while a query is slow.
        repeat(20) { tick ->
            folders.all.value = listOf(folderSummary(1, "Camera", count = tick + 2))
            advanceTimeBy(100)
            runCurrent()
        }
        assertEquals(2, reads)
        assertFalse(cancelled)
        refresh.complete(Unit)
        runCurrent()
        assertEquals(2L, vm.items.items.single().revision)
        advanceTimeBy(500)
        runCurrent()
        assertEquals(3, reads)
        assertEquals(3L, vm.items.items.single().revision)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals("many invalidations collapse into one trailing pass", 3, reads)
    }

    @Test
    fun hidingCancelsAQueuedRefreshAndReturningKeepsRowsUntilReconciliationFinishes() = runTest {
        val refresh = CompletableDeferred<Unit>()
        var reads = 0
        val source = object : FoldersRepository by folders {
            override suspend fun mediaPage(
                id: FolderId, sort: MediaSort, after: TimelineItem?, limit: Int,
            ): List<TimelineItem> {
                val pass = ++reads
                if (pass > 1) refresh.await()
                return listOf(timelineItem(1).copy(revision = pass.toLong()))
            }
        }
        val vm = vm(source)
        vm.load(GridSource.OfFolder(FolderId(1)))
        runCurrent()
        folders.all.value = listOf(folderSummary(1, "Camera", count = 2))
        runCurrent()
        vm.onScreenHidden()
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(1, reads)
        vm.onScreenVisible()
        runCurrent()
        assertEquals(2, reads)
        assertEquals(1L, vm.items.items.single().revision)
        assertFalse(vm.items.loading)
        refresh.complete(Unit)
        runCurrent()
        assertEquals(2L, vm.items.items.single().revision)
    }

    @Test
    fun hidingCancelsARunningRefreshAndReturningRestartsItWithoutPublishingCancelledRows() = runTest {
        val refresh = CompletableDeferred<Unit>()
        var reads = 0
        var cancellations = 0
        val source = object : FoldersRepository by folders {
            override suspend fun mediaPage(
                id: FolderId, sort: MediaSort, after: TimelineItem?, limit: Int,
            ): List<TimelineItem> {
                val pass = ++reads
                if (pass > 1) {
                    try {
                        refresh.await()
                    } catch (e: CancellationException) {
                        cancellations++
                        throw e
                    }
                }
                return listOf(timelineItem(1).copy(revision = pass.toLong()))
            }
        }
        val vm = vm(source)
        vm.load(GridSource.OfFolder(FolderId(1)))
        runCurrent()
        folders.all.value = listOf(folderSummary(1, "Camera", count = 2))
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        assertEquals(2, reads)
        vm.onScreenHidden()
        runCurrent()
        assertEquals(1, cancellations)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(2, reads)
        assertEquals(1L, vm.items.items.single().revision)
        vm.onScreenVisible()
        runCurrent()
        assertEquals(3, reads)
        refresh.complete(Unit)
        runCurrent()
        assertEquals(3L, vm.items.items.single().revision)
    }

    @Test
    fun pagingWaitsForARefreshThenAppendsFromThePublishedRowsWithoutDuplicates() = runTest {
        val all = (1L..300L).map { timelineItem(it) }
        val refresh = CompletableDeferred<Unit>()
        var reads = 0
        val source = object : FoldersRepository by folders {
            override suspend fun mediaPage(
                id: FolderId, sort: MediaSort, after: TimelineItem?, limit: Int,
            ): List<TimelineItem> {
                if (++reads == 2) refresh.await()
                val start = after?.let { all.indexOfFirst { row -> row.id == it.id } + 1 } ?: 0
                return all.drop(start).take(limit)
            }
        }
        val vm = vm(source)
        vm.load(GridSource.OfFolder(FolderId(1)))
        runCurrent()
        folders.all.value = listOf(folderSummary(1, "Camera", count = 301))
        runCurrent()
        advanceTimeBy(500)
        runCurrent()
        vm.loadMore()
        runCurrent()
        assertEquals(2, reads)
        assertEquals(120, vm.items.items.size)
        refresh.complete(Unit)
        runCurrent()
        assertEquals((1L..300L).toList(), vm.items.items.map { it.id.value })
        assertTrue(vm.items.endReached)
    }
}
