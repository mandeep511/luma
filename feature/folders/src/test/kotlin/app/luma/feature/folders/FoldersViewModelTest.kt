package app.luma.feature.folders

import app.luma.core.model.MediaAccessLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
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

    private fun vm(): FoldersViewModel {
        val context = org.robolectric.RuntimeEnvironment.getApplication()
        return FoldersViewModel(
            folders = folders,
            collections = collections,
            trash = FakeTrash(context),
            media = FakeMedia(),
            sync = sync,
            thumbnails = FakePipeline(),
        )
    }

    @Test
    fun publishesOnePartitionedStateWithoutTouchingStorage() = runTest {
        val state = vm().state.first { it.loaded }
        assertEquals(listOf(1L, 2L, 3L), state.folders.map { it.idValue })
        assertEquals(setOf(1L, 3L), state.ambiguousIds)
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
