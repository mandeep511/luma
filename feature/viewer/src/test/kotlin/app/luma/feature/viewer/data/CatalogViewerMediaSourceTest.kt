package app.luma.feature.viewer.data

import app.luma.core.common.Outcome
import app.luma.core.data.CatalogVersion
import app.luma.core.data.LibraryStatus
import app.luma.core.data.LibrarySync
import app.luma.core.data.MediaRepository
import app.luma.core.data.ViewerNeighborsRepository
import app.luma.core.data.api.SearchRepository
import app.luma.core.model.DateSource
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.MediaSort
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchPhase
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchResult
import app.luma.core.model.SearchSuggestion
import app.luma.core.model.SourceId
import app.luma.core.model.ViewerOrigin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ranked-search origin must page the *same* ordered hits the grid showed. It never falls back
 * to catalog/date order, and a changed query or a catalog mutation invalidates the frozen page.
 */
class CatalogViewerMediaSourceTest {
    private val query = SearchQuery(text = "beach")

    private fun item(id: Long): MediaItem =
        MediaItem(
            id = MediaId(id),
            sourceId = SourceId(1),
            sourceItemKey = id.toString(),
            uri = "content://media/$id",
            displayName = "$id.jpg",
            relativePath = "DCIM/Camera/",
            mimeType = "image/jpeg",
            kind = MediaKind.Image,
            sizeBytes = 1,
            widthPx = 100,
            heightPx = 100,
            orientationDegrees = 0,
            dateTakenMillis = 0,
            dateAddedMillis = 0,
            dateModifiedMillis = 0,
            sortTimeMillis = 0,
            dateSource = DateSource.Taken,
            folderId = null,
            durationMillis = null,
            revision = 1,
        )

    private fun hit(id: Long, score: Float): SearchHit =
        SearchHit(
            mediaId = MediaId(id),
            uri = "content://media/$id",
            kind = MediaKind.Image,
            revision = 1,
            orientationDegrees = 0,
            durationMillis = 0,
            score = score,
            evidence = listOf(SearchEvidence.Visual(app.luma.core.model.MatchStrength.Good)),
        )

    private inner class FakeSearch(
        var hits: List<SearchHit>,
        var snapshot: List<SearchHit>? = null,
    ) : SearchRepository {
        val asked = mutableListOf<SearchQuery>()

        override fun lastResult(query: SearchQuery): List<SearchHit>? = snapshot

        override fun search(query: SearchQuery): Flow<SearchResult> = flow {
            asked += query
            val coverage = SearchCoverage(10, 10, 10, 10)
            for (phase in SearchPhase.entries) {
                emit(
                    SearchResult(
                        query,
                        phase,
                        hits,
                        coverage,
                        partial = false,
                        unavailableReason = null,
                    )
                )
            }
        }

        override fun suggestions(prefix: String): Flow<List<SearchSuggestion>> = flowOf(emptyList())

        override fun observeCoverage(): Flow<SearchCoverage> = flowOf(SearchCoverage(0, 0, 0, 0))

        override fun observeRecent(): Flow<List<SearchQuery>> = flowOf(emptyList())

        override suspend fun recordRecent(query: SearchQuery): Outcome<Unit> = Outcome.Success(Unit)

        override suspend fun clearRecent(): Outcome<Unit> = Outcome.Success(Unit)

        override fun prewarm() = Unit
    }

    private class FakeMedia(private val items: Map<Long, MediaItem>) : MediaRepository {
        override suspend fun item(id: MediaId): MediaItem? = items[id.value]

        override suspend fun uris(ids: Collection<MediaId>): List<String> = ids.mapNotNull {
            items[it.value]?.uri
        }
    }

    private class FakeLibrarySync(version: CatalogVersion) : LibrarySync {
        override val status = MutableStateFlow(LibraryStatus.Unknown)
        override val version = MutableStateFlow(version)
        override val requestedPermissions = emptyArray<String>()

        override fun start() = Unit

        override fun requestSync() = Unit

        override fun refreshAccess() = Unit

        override suspend fun seedSynthetic(count: Int) = Unit

        override suspend fun clearSynthetic() = Unit
    }

    private class NoNeighbors : ViewerNeighborsRepository {
        override suspend fun neighbours(
            origin: ViewerOrigin,
            anchor: MediaId,
            before: Boolean,
            count: Int,
        ): List<MediaItem> = emptyList()
    }

    private fun source(
        ids: List<Long>,
        hits: List<SearchHit>,
        search: FakeSearch = FakeSearch(hits),
        sync: FakeLibrarySync = FakeLibrarySync(CatalogVersion.Initial),
    ): Triple<CatalogViewerMediaSource, FakeSearch, FakeLibrarySync> {
        val media = FakeMedia(ids.map { it to item(it) }.toMap())
        val source =
            CatalogViewerMediaSource(
                NoNeighbors(),
                media,
                sync,
                search,
                Dispatchers.Unconfined,
            )
        return Triple(source, search, sync)
    }

    @Test
    fun searchPagesTheRankedOrderNotTheCatalogOrder() = runTest {
        // Ranked order is deliberately not id/date order.
        val ranked = listOf(hit(5, 0.9f), hit(1, 0.8f), hit(9, 0.7f), hit(3, 0.6f))
        val (source, _, _) = source(listOf(1, 3, 5, 9), ranked)

        assertEquals(
            listOf(5L, 1L),
            source
                .neighbours(ViewerOrigin.Search(query), MediaId(9), ViewerDirection.Before, 8)
                .map { it.id.value },
        )
        assertEquals(
            listOf(3L),
            source
                .neighbours(ViewerOrigin.Search(query), MediaId(9), ViewerDirection.After, 8)
                .map { it.id.value },
        )
    }

    @Test
    fun pagingUsesTheDisplayedFinalSnapshotInsteadOfAReplay() = runTest {
        val ranked = listOf(hit(5, 0.9f), hit(1, 0.8f), hit(9, 0.7f))
        // A replay would return a different (degraded) list; the pager must not switch orders.
        val search = FakeSearch(hits = listOf(hit(1, 0.1f)), snapshot = ranked)
        val (source, _, _) = source(listOf(1, 5, 9), ranked, search)

        assertEquals(
            listOf(5L, 1L),
            source
                .neighbours(ViewerOrigin.Search(query), MediaId(9), ViewerDirection.Before, 8)
                .map { it.id.value },
        )
        assertTrue("the displayed snapshot avoids a replay", search.asked.isEmpty())
    }

    @Test
    fun aRemovedResultIsSkippedWithoutReplacingTheRankedOrder() = runTest {
        val ranked = listOf(hit(5, 0.9f), hit(1, 0.8f), hit(9, 0.7f), hit(3, 0.6f))
        // 1 was hidden/removed after the grid snapshot, so its catalog row is gone.
        val (source, _, _) = source(listOf(3, 5, 9), ranked)

        assertEquals(
            listOf(5L),
            source
                .neighbours(ViewerOrigin.Search(query), MediaId(9), ViewerDirection.Before, 8)
                .map { it.id.value },
        )
        assertEquals(
            listOf(3L),
            source
                .neighbours(ViewerOrigin.Search(query), MediaId(9), ViewerDirection.After, 8)
                .map { it.id.value },
        )
    }

    @Test
    fun oneReplayServesBothDirectionsAndACatalogMutationInvalidatesIt() = runTest {
        val ranked = listOf(hit(5, 0.9f), hit(1, 0.8f))
        // 3 exists in the catalog but is not ranked until the library changes.
        val (source, search, sync) = source(listOf(1, 3, 5), ranked)

        source.neighbours(ViewerOrigin.Search(query), MediaId(1), ViewerDirection.Before, 8)
        source.neighbours(ViewerOrigin.Search(query), MediaId(1), ViewerDirection.After, 8)
        assertEquals("same query + same revision replays once", 1, search.asked.size)

        sync.version.value = CatalogVersion(1, 1)
        search.hits = listOf(hit(5, 0.9f), hit(1, 0.8f), hit(3, 0.7f))
        assertEquals(
            listOf(3L),
            source
                .neighbours(ViewerOrigin.Search(query), MediaId(1), ViewerDirection.After, 8)
                .map { it.id.value },
        )
        assertEquals("a catalog mutation re-runs the ranked query", 2, search.asked.size)
    }

    @Test
    fun aChangedFilterIsADifferentOriginAndNotASortOfTheOldOne() = runTest {
        val ranked = listOf(hit(5, 0.9f), hit(1, 0.8f))
        val (source, search, _) = source(listOf(1, 5), ranked)

        source.neighbours(ViewerOrigin.Search(query), MediaId(1), ViewerDirection.Before, 8)
        val favorites = query.copy(scope = query.scope.copy(favoritesOnly = true))
        source.neighbours(ViewerOrigin.Search(favorites), MediaId(1), ViewerDirection.Before, 8)

        assertEquals(
            "the second filter is replayed as its own query, not reused",
            listOf(query, favorites),
            search.asked,
        )
    }

    @Test
    fun taskAndSingleOriginsStaySingleButDurableOriginsDelegate() = runTest {
        val ranked = listOf(hit(5, 0.9f))
        val (source, search, _) = source(listOf(5), ranked)
        assertTrue(
            source.neighbours(ViewerOrigin.Single, MediaId(5), ViewerDirection.After, 8).isEmpty()
        )
        assertTrue(source.neighbours(MediaId(5), ViewerDirection.After, 8).isEmpty())
        assertEquals("Single never triggers a search replay", 0, search.asked.size)

        // Folders/collections/people/Documents are durable catalog orders: they delegate to the
        // neighbor repository and never to rank.
        source.neighbours(
            ViewerOrigin.Collection(4, MediaSort.Added),
            MediaId(5),
            ViewerDirection.After,
            8,
        )
        assertEquals("durable origins do not replay a ranked query", 0, search.asked.size)
    }
}
