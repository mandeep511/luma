package app.luma.feature.folders

import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.model.SearchCoverage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * The Sources resume control event: success confirms with
 * [SourcesViewModel.IndexingControlEvent.Resumed] because a resumed background pass looks identical
 * to a stalled one, and failure keeps its own message. The instant flip and the five-second
 * acknowledgement bound are core:data's `OptimisticIndexingCommandsTest`; this pins what the
 * surface says.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SourcesControlEventsTest {
    private val indexing = FakeIndexing()

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private fun vm() =
        SourcesViewModel(
            folders = FakeFolders(emptyList()),
            sync = FakeSync(),
            indexingSource = indexing,
            indexingControl = indexing,
            activitySource = FakeActivity(),
            search = FakeSearchCoverage(MutableStateFlow(SearchCoverage(0, 0, 0, 0))),
            storageSource = FakeStorage(),
        )

    @Test
    fun resumeSuccessConfirmsAndFailureNamesItself() =
        kotlinx.coroutines.runBlocking {
            val model = vm()
            model.resumeIndexing()
            assertEquals(
                SourcesViewModel.IndexingControlEvent.Resumed,
                model.indexingControlEvents.first(),
            )

            indexing.resumeOutcome = Outcome.Failure(LumaError.Io("indexing runtime unavailable"))
            model.resumeIndexing()
            assertEquals(
                SourcesViewModel.IndexingControlEvent.Failed,
                model.indexingControlEvents.first(),
            )
            assertEquals(2, indexing.resumed)
        }
}
