package app.luma.feature.editor

import app.luma.core.data.api.ExportEvent
import app.luma.core.model.ExportOptions
import app.luma.core.model.MediaId
import app.luma.feature.editor.data.EditorDraftStore
import app.luma.feature.editor.data.FakeFrameSubjectSource
import app.luma.feature.editor.data.FrameSuggester
import app.luma.feature.editor.data.InMemoryEditRepository
import app.luma.feature.editor.data.InMemoryEditorDraftStore
import app.luma.feature.editor.data.SyntheticEditorSource
import app.luma.feature.editor.export.EditorExport
import app.luma.feature.editor.recipe.EditRecipe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class EditorLifecycleTest {
    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm(
        events: Flow<ExportEvent>,
        drafts: EditorDraftStore = InMemoryEditorDraftStore(),
    ) =
        EditorViewModel(
            SyntheticEditorSource(Dispatchers.Unconfined),
            InMemoryEditRepository(),
            drafts,
            object : EditorExport {
                override suspend fun memoryBudgetBytes() = 128L * 1024 * 1024

                override fun export(id: MediaId, recipe: EditRecipe, options: ExportOptions) =
                    events
            },
            FrameSuggester(FakeFrameSubjectSource(), Dispatchers.Unconfined),
            EditClipboard(),
        )

    @Test
    fun repeatedExitWaitsForOneDraftRemovalAndLeavesOnlyOnce() = runTest {
        val release = CompletableDeferred<Unit>()
        val backing = InMemoryEditorDraftStore()
        val store =
            object : EditorDraftStore by backing {
                override suspend fun clearDraft(id: MediaId) {
                    release.await()
                    backing.clearDraft(id)
                }
            }
        val vm = vm(flow {}, store)
        vm.open(MediaId(1), 720)
        advanceUntilIdle()
        var exits = 0
        vm.done { exits++ }
        vm.discard { exits++ }
        runCurrent()
        assertTrue(exits == 0)
        release.complete(Unit)
        advanceUntilIdle()
        assertTrue(exits == 1)
    }

    @Test
    fun exporterExceptionBecomesRetryableFailure() = runTest {
        val vm = vm(flow { error("write stopped") })
        vm.open(MediaId(1), 720)
        advanceUntilIdle()
        vm.exportCopy(ExportOptions())
        advanceUntilIdle()
        assertTrue(vm.export is ExportUi.Failed)
    }

    @Test
    fun exportWithoutTerminalEventCannotStayBusyForever() = runTest {
        val vm = vm(flow {})
        vm.open(MediaId(1), 720)
        advanceUntilIdle()
        vm.exportCopy(ExportOptions())
        advanceUntilIdle()
        assertTrue(vm.export is ExportUi.Failed)
    }
}
