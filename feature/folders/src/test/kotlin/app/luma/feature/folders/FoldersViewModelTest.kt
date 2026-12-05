package app.luma.feature.folders

import app.luma.core.data.api.CollectionsRepository
import app.luma.core.data.api.FoldersRepository
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaAccessLevel
import app.luma.core.model.MediaCollection
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FoldersViewModelTest {
    private val folders =
        FakeFolders(
            listOf(
                folderSummary(1, "Camera"),
                folderSummary(2, "Goa"),
                folderSummary(3, "Camera", sourceId = 2, sourceLabel = "SD card"),
            )
        )
    private val collections = FakeCollections()
    private val sync = FakeSync(MediaAccessLevel.Full)

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm(
        trash: FakeTrash = FakeTrash(org.robolectric.RuntimeEnvironment.getApplication()),
        folderSource: FoldersRepository = folders,
        collectionSource: CollectionsRepository = collections,
    ): FoldersViewModel =
        FoldersViewModel(
            folders = folderSource,
            collections = collectionSource,
            trash = trash,
            sync = sync,
            thumbnails = FakePipeline(),
        )

    @Test
    fun publishesOnePartitionedStateWithoutTouchingStorage() = runTest {
        val state = vm().state.first { it.loaded }
        assertEquals(listOf(1L, 2L, 3L), state.folders.map { it.idValue })
        assertEquals(setOf(1L, 3L), state.ambiguousIds)
    }

    @Test
    fun foldersRenderBeforeTheOptionalTrashCountArrives() = runBlocking {
        val trash = FakeTrash(org.robolectric.RuntimeEnvironment.getApplication())
        trash.countGate = CompletableDeferred()
        val now = System.currentTimeMillis()
        trash.items.value = listOf(trashItem(7, 12, now), trashItem(8, 4, now))
        val vm = vm(trash)

        val loaded = vm.state.first { it.loaded }
        assertEquals(listOf(1L, 2L, 3L), loaded.folders.map { it.idValue })
        assertEquals("the optional badge must not hold the folder list", 0, loaded.trashCount)

        trash.countGate?.complete(Unit)
        val counted = vm.state.first { it.trashCount == 2 }
        assertEquals(2, counted.trashCount)
    }

    @Test
    fun physicalFoldersRenderWhileCollectionsAreStillLoading() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        collections.all.value = listOf(mediaCollection(7, "Trip"))
        val delayed =
            object : CollectionsRepository by collections {
                override fun observeCollections(): Flow<List<MediaCollection>> = flow {
                    gate.await()
                    emitAll(collections.all)
                }
            }
        val vm = vm(collectionSource = delayed)
        val ready = vm.state.first { it.loaded }
        assertEquals(listOf(1L, 2L, 3L), ready.folders.map { it.idValue })
        assertTrue("pending collections must not be declared empty", !ready.collectionsLoaded)
        gate.complete(Unit)
        val both = vm.state.first { it.collectionsLoaded }
        assertEquals(listOf(7L), both.collections.map { it.id.value })
        assertTrue(both.loaded)
    }

    @Test
    fun collectionsRenderWhilePhysicalFoldersAreStillLoading() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        collections.all.value = listOf(mediaCollection(7, "Trip"))
        val delayed =
            object : FoldersRepository by folders {
                override fun observeFolders(): Flow<List<FolderSummary>> = flow {
                    gate.await()
                    emitAll(folders.all)
                }
            }
        val vm = vm(folderSource = delayed)
        val ready = vm.state.first { it.collectionsLoaded }
        assertEquals(listOf(7L), ready.collections.map { it.id.value })
        assertTrue(!ready.loaded)
        gate.complete(Unit)
        assertEquals(3, vm.state.first { it.loaded }.visibleCount)
    }

    @Test
    fun failedCollectionReadIsTerminalAndRetryRestoresItWithoutHidingFolders() = runBlocking {
        val retryGate = CompletableDeferred<Unit>()
        var attempts = 0
        collections.all.value = listOf(mediaCollection(7, "Trip"))
        val failing =
            object : CollectionsRepository by collections {
                override fun observeCollections(): Flow<List<MediaCollection>> = flow {
                    if (attempts++ == 0) throw IOException("catalog temporarily busy")
                    retryGate.await()
                    emitAll(collections.all)
                }
            }
        val vm = vm(collectionSource = failing)
        val failed = vm.state.first { it.collectionsFailed && it.loaded }
        assertTrue(!failed.collectionsLoaded)
        assertEquals(3, failed.visibleCount)
        vm.retryCatalog()
        val retrying = vm.state.first { !it.collectionsFailed }
        assertEquals(3, retrying.visibleCount)
        assertTrue(retrying.loaded)
        retryGate.complete(Unit)
        assertEquals(7L, vm.state.first { it.collectionsLoaded }.collections.single().id.value)
    }

    @Test
    fun folderReadFailureIsTerminalAndCanBeRetried() = runBlocking {
        var attempts = 0
        val failing =
            object : FoldersRepository by folders {
                override fun observeFolders(): Flow<List<FolderSummary>> = flow {
                    if (attempts++ == 0) throw IOException("catalog temporarily busy")
                    emitAll(folders.all)
                }
            }
        val vm = vm(folderSource = failing)
        assertTrue(!vm.state.first { it.foldersFailed }.loaded)
        vm.retryCatalog()
        val restored = vm.state.first { it.loaded }
        assertTrue(!restored.foldersFailed)
        assertEquals(3, restored.visibleCount)
    }

    @Test
    fun returningAfterObservationStopsKeepsLoadedRowsWhileTheFreshQueryWaits() = runTest {
        val stopped = CompletableDeferred<Unit>()
        val restarted = CompletableDeferred<Unit>()
        val freshQuery = CompletableDeferred<Unit>()
        var subscriptions = 0
        val slowRestart =
            object : FoldersRepository by folders {
                override fun observeFolders(): Flow<List<FolderSummary>> = flow {
                    val subscription = ++subscriptions
                    try {
                        if (subscription > 1) {
                            restarted.complete(Unit)
                            freshQuery.await()
                        }
                        emitAll(folders.all)
                    } finally {
                        if (subscription == 1) stopped.complete(Unit)
                    }
                }
            }
        collections.all.value = listOf(mediaCollection(7, "Trip"))
        val trash = FakeTrash(org.robolectric.RuntimeEnvironment.getApplication())
        val vm = vm(trash, folderSource = slowRestart)
        val first = vm.state.first { it.loaded && it.collectionsLoaded }
        assertEquals(3, first.visibleCount)

        runCurrent()
        advanceTimeBy(5_001)
        runCurrent()
        stopped.await()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.state.collect() }
        restarted.await()
        // A new optional update forces a publication from the restarted combine while the
        // physical-folder query is still blocked. Merely checking replay would miss the bug.
        trash.items.value = listOf(trashItem(8, 4, System.currentTimeMillis()))
        val whileRefreshing = vm.state.first { it.trashCount == 1 }
        assertTrue(whileRefreshing.loaded)
        assertEquals(listOf(1L, 2L, 3L), whileRefreshing.folders.map { it.idValue })
        assertTrue(whileRefreshing.collectionsLoaded)
        assertEquals(7L, whileRefreshing.collections.single().id.value)
        freshQuery.complete(Unit)
    }

    @Test
    fun pinMovesAFolderIntoThePinnedSection() = runTest {
        val vm = vm()
        vm.setPinned(2, true)
        val state = vm.state.first { it.pinned.isNotEmpty() }
        assertEquals(listOf(2L), state.pinned.map { it.idValue })
    }

    @Test
    fun excludeHidesTheFolderAndUndoBringsItBack() = runTest {
        val vm = vm()
        vm.exclude(2, "Goa")
        val message = vm.messages.first()
        assertEquals(FolderMessage.Excluded(2, "Goa"), message)
        assertTrue(vm.state.first { it.excluded.isNotEmpty() }.folders.none { it.idValue == 2L })

        vm.undo(message)
        val back = vm.state.first { it.excluded.isEmpty() && it.loaded }
        assertTrue(back.folders.any { it.idValue == 2L })
    }

    @Test
    fun blankLabelRestoresTheOnDiskName() = runTest {
        val vm = vm()
        vm.setLabel(2, "Summer in Goa")
        assertEquals(
            "Summer in Goa",
            vm.state.first { it.find(2)?.customLabel != null }.find(2)?.label,
        )
        vm.setLabel(2, "   ")
        assertEquals(
            "Goa",
            vm.state.first { it.loaded && it.find(2)?.customLabel == null }.find(2)?.label,
        )
    }

    @Test
    fun createCollectionIgnoresBlankNamesAndAnnouncesTheRest() = runTest {
        val vm = vm()
        vm.createCollection("   ")
        assertTrue(collections.created.isEmpty())
        vm.createCollection(" Trip ")
        assertEquals(
            listOf("Trip" to emptyList<app.luma.core.model.MediaId>()),
            collections.created,
        )
        assertEquals(FolderMessage.CollectionCreated("Trip"), vm.messages.first())
    }

    @Test
    fun deletingACollectionOffersUndoThatRestoresIt() = runTest {
        collections.all.value = listOf(mediaCollection(7, "Trip"))
        val vm = vm()
        vm.deleteCollection(app.luma.core.model.CollectionId(7), "Trip")
        val message = vm.messages.first()
        assertTrue(message is FolderMessage.CollectionDeleted)
        vm.undo(message)
        assertEquals(1, collections.undone.size)
    }

    @Test
    fun resumeAsksTheLibraryToReReadAccess() {
        vm().refreshAccess()
        assertEquals(1, sync.refreshed)
    }
}
