package app.luma.feature.viewer.data

import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.LibrarySync
import app.luma.core.data.MediaRepository
import app.luma.core.data.ViewerNeighborsRepository
import app.luma.core.data.api.SearchRepository
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchQuery
import app.luma.core.model.ViewerOrigin
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Stateless origin delegate: separate viewer entries never overwrite each other's scope.
 *
 * The ranked [ViewerOrigin.Search] case replays the **same** search query and pages its final
 * ordered hits. The cache is keyed by the full query and the catalog mutation counter: a changed
 * filter, query, or library invalidates it instead of falling back to date order.
 */
@Inject
@ContributesBinding(AppScope::class)
class CatalogViewerMediaSource(
    private val neighbors: ViewerNeighborsRepository,
    private val media: MediaRepository,
    private val sync: LibrarySync,
    private val search: SearchRepository,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : ViewerMediaSource {
    override suspend fun item(id: MediaId): MediaItem? = withContext(io) { media.item(id) }

    override val mutations: Flow<Unit> =
        sync.version.map { it.lastMutation }.distinctUntilChanged().drop(1).map { Unit }

    override suspend fun neighbours(
        id: MediaId,
        direction: ViewerDirection,
        count: Int,
    ): List<MediaItem> = neighbours(ViewerOrigin.All(), id, direction, count)

    override suspend fun neighbours(
        origin: ViewerOrigin,
        id: MediaId,
        direction: ViewerDirection,
        count: Int,
    ): List<MediaItem> {
        if (origin is ViewerOrigin.Search) {
            return searchNeighbours(origin.query, id, direction, count)
        }
        return neighbors.neighbours(origin, id, direction == ViewerDirection.Before, count)
    }

    private data class SearchPage(
        val query: SearchQuery,
        val mutation: Long,
        val hits: List<SearchHit>,
    )

    private val searchMutex = Mutex()
    @Volatile private var searchPage: SearchPage? = null

    private suspend fun searchHits(query: SearchQuery): List<SearchHit> {
        // Prefer the exact final snapshot the grid displayed. Replaying a semantic query after a
        // deadline can legitimately degrade to a different list; a swipe must not silently switch
        // orders under the user. The repository invalidates this on a media mutation.
        search.lastResult(query)?.let {
            return it
        }
        val mutation = sync.version.value.lastMutation
        searchPage
            ?.takeIf { it.query == query && it.mutation == mutation }
            ?.let {
                return it.hits
            }
        return searchMutex.withLock {
            val current = sync.version.value.lastMutation
            searchPage?.takeIf { it.query == query && it.mutation == current }?.hits
                ?: search.search(query).lastOrNull()?.hits.orEmpty().also {
                    searchPage = SearchPage(query, current, it)
                }
        }
    }

    private suspend fun searchNeighbours(
        query: SearchQuery,
        id: MediaId,
        direction: ViewerDirection,
        count: Int,
    ): List<MediaItem> {
        val limit = count.coerceIn(0, 48)
        if (limit == 0) return emptyList()
        val hits = searchHits(query)
        val index = hits.indexOfFirst { it.mediaId == id }
        if (index < 0) return emptyList()
        val ids =
            if (direction == ViewerDirection.Before) {
                hits.subList((index - limit).coerceAtLeast(0), index).map { it.mediaId }
            } else {
                hits.subList(index + 1, (index + 1 + limit).coerceAtMost(hits.size)).map {
                    it.mediaId
                }
            }
        return withContext(io) { media.items(ids) }
    }
}
