package app.luma.feature.search.state

import app.luma.core.common.Outcome
import app.luma.core.data.api.SearchRepository
import app.luma.core.model.MatchStrength
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchPhase
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchResult
import app.luma.core.model.SearchSuggestion
import app.luma.feature.search.controllerScope
import app.luma.feature.search.data.FakeSearchPeopleDirectory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The viewer pages the query that produced the **displayed** hits. While the next query is still
 * running, the previous results remain tappable; their origin must not silently switch to the new
 * field text (which would page a set that does not contain the tapped photo).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewerQueryTest {
    private val hit =
        SearchHit(
            mediaId = MediaId(7),
            uri = "content://media/7",
            kind = MediaKind.Image,
            revision = 1,
            orientationDegrees = 0,
            durationMillis = 0,
            score = 1f,
            evidence = listOf(SearchEvidence.Visual(MatchStrength.Good)),
        )

    /** `beach` answers once; any later query suspends, so the old results stay on screen. */
    private class GatedRepository(private val hit: SearchHit) : SearchRepository {
        val recent = mutableListOf<SearchQuery>()

        override fun search(query: SearchQuery): Flow<SearchResult> = flow {
            if (query.text != "beach") {
                awaitCancellation()
            }
            val coverage = SearchCoverage(10, 10, 10, 10)
            for (phase in SearchPhase.entries) {
                emit(SearchResult(query, phase, listOf(hit), coverage, false, null))
            }
        }

        override fun suggestions(prefix: String): Flow<List<SearchSuggestion>> = flowOf(emptyList())

        override fun observeCoverage(): Flow<SearchCoverage> = flowOf(SearchCoverage(0, 0, 0, 0))

        override fun observeRecent(): Flow<List<SearchQuery>> = flowOf(emptyList())

        override suspend fun recordRecent(query: SearchQuery): Outcome<Unit> {
            recent += query
            return Outcome.Success(Unit)
        }

        override suspend fun clearRecent(): Outcome<Unit> = Outcome.Success(Unit)

        override fun prewarm() = Unit
    }

    private fun TestScope.controller(repo: SearchRepository) =
        SearchController(
            repo,
            FakeSearchPeopleDirectory(),
            controllerScope(),
            StandardTestDispatcher(testScheduler),
        )

    @Test
    fun aTapDuringTheNextQueryPagesTheResultSetOnScreen() = runTest {
        val repo = GatedRepository(hit)
        val c = controller(repo)
        c.start()
        c.onTextChange("beach")
        advanceUntilIdle()
        assertEquals(SearchQuery(text = "beach"), c.viewerQuery(7))

        // The user types the next query: the old (beach) results stay visible until its first
        // snapshot lands. A tap now must still page beach, not the half-typed query.
        c.onTextChange("mountain")
        runCurrent()
        assertEquals(SearchQuery(text = "beach"), c.viewerQuery())
        assertEquals(SearchQuery(text = "beach"), c.viewerQuery(7))

        c.onOpenResult(7)
        advanceUntilIdle()
        assertEquals(listOf(SearchQuery(text = "beach")), repo.recent)
    }
}
