package app.luma.feature.search.explore

import app.luma.core.data.api.ExploreRepository
import app.luma.core.model.ExploreSpace
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.FaceLearning
import app.luma.feature.search.controllerScope
import app.luma.feature.search.data.FakeExploreRepository
import app.luma.feature.search.data.PersonLabel
import app.luma.feature.search.data.PreviewLookup
import app.luma.feature.search.data.PreviewRef
import app.luma.feature.search.data.SearchPeopleDirectory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreLifecycleTest {
    private class Sources {
        var subscriptions = 0
        var resolutions = 0
        val backing = FakeExploreRepository()

        private fun <T> tracked(source: Flow<T>): Flow<T> = flow {
            subscriptions++
            try {
                emitAll(source)
            } finally {
                subscriptions--
            }
        }

        val repository =
            object : ExploreRepository by backing {
                override fun observeSpaces(): Flow<List<ExploreSpace>> =
                    tracked(backing.observeSpaces())

                override fun observeAddableKinds(): Flow<List<ExploreSpaceKind>> =
                    tracked(backing.observeAddableKinds())
            }
        val people =
            object : SearchPeopleDirectory {
                override fun observePeople(): Flow<List<PersonLabel>> =
                    tracked(MutableStateFlow(emptyList()))

                override fun observeFaceLearning(): Flow<FaceLearning> =
                    tracked(MutableStateFlow(FaceLearning(0, 0)))
            }
        val previews = PreviewLookup { id ->
            resolutions++
            PreviewRef(id, "content://test/${id.value}", 1L, 0)
        }
    }

    @Test
    fun leavingExploreStopsEveryObserverWithoutDiscardingItsUsefulContent() = runTest {
        val sources = Sources()
        val controller =
            ExploreController(
                sources.repository,
                sources.people,
                sources.previews,
                controllerScope(),
            )
        controller.start()
        controller.start()
        advanceUntilIdle()
        assertEquals("starting twice must not duplicate subscriptions", 4, sources.subscriptions)
        assertTrue(controller.loaded)
        val spaces = controller.spaces
        val rows = controller.rows
        val refs = controller.refs
        val resolutions = sources.resolutions

        controller.stop()
        controller.stop()
        advanceUntilIdle()

        assertEquals(0, sources.subscriptions)
        assertTrue(controller.loaded)
        assertSame(spaces, controller.spaces)
        assertSame(rows, controller.rows)
        assertSame(refs, controller.refs)

        controller.start()
        advanceUntilIdle()

        assertEquals(4, sources.subscriptions)
        assertEquals(
            "returning must reuse resolved preview identities",
            resolutions,
            sources.resolutions,
        )
        assertSame(refs, controller.refs)
    }

    @Test
    fun writesFinishWhileStoppedAndResumeReconcilesTheLatestCatalog() = runTest {
        val sources = Sources()
        val controller =
            ExploreController(
                sources.repository,
                sources.people,
                sources.previews,
                controllerScope(),
            )
        controller.start()
        advanceUntilIdle()
        controller.stop()
        advanceUntilIdle()
        val previous = controller.spaces

        controller.add(ExploreSpaceKind.Cleanup)
        advanceUntilIdle()

        assertSame("hidden Explore must not process catalog emissions", previous, controller.spaces)
        assertEquals(0, sources.subscriptions)
        assertFalse(controller.spaces.any { it.kind == ExploreSpaceKind.Cleanup })

        controller.start()
        advanceUntilIdle()

        assertTrue(controller.spaces.any { it.kind == ExploreSpaceKind.Cleanup })
        assertFalse(ExploreSpaceKind.Cleanup in controller.addable)
    }

    @Test
    fun leavingAlsoCancelsAnUnfinishedPreviewLookupAndReturnRetriesIt() = runTest {
        val sources = Sources()
        var slow = true
        var resolving = false
        val lookup = PreviewLookup { id ->
            if (slow) {
                resolving = true
                try {
                    awaitCancellation()
                } finally {
                    resolving = false
                }
            }
            PreviewRef(id, "content://test/${id.value}", 1L, 0)
        }
        val controller =
            ExploreController(sources.repository, sources.people, lookup, controllerScope())
        controller.start()
        advanceUntilIdle()
        assertTrue(resolving)

        controller.stop()
        advanceUntilIdle()
        assertFalse(resolving)
        assertEquals(0, sources.subscriptions)
        assertTrue(controller.loaded)

        slow = false
        controller.start()
        advanceUntilIdle()
        assertTrue(controller.refs.isNotEmpty())
    }
}
