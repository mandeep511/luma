package app.luma.core.data.api

import app.luma.core.common.Outcome
import app.luma.core.model.ExploreSpace
import app.luma.core.model.ExploreSpaceKind
import app.luma.core.model.MediaId
import app.luma.core.model.ObjectLabel
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchResult
import app.luma.core.model.SearchSuggestion
import app.luma.core.model.SpaceId
import app.luma.core.model.ThingSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 * Text and example-image search. Implemented in :core:data: exact/OCR/metadata matching on the
 * catalog plus semantic retrieval through the `Ml` client in :core:ml (EmbeddingGemma 2 vectors,
 * tiered flat scan). Features never call the ML runtime directly.
 *
 * Streaming contract: [search] is a cold Flow that emits complete, ordered snapshots in phases:
 * first [app.luma.core.model.SearchPhase.Coarse] (target: under 100 ms on Pixel 9 for a warm
 * index), then zero or more `Refined`, then exactly one `Final`, after which the flow completes.
 * Emissions are throttled to at most ~4 Hz. Collect with `collectLatest` on the committed query:
 * cancelling the collector supersedes the in-flight ML job (the implementation passes a
 * supersession key). An empty query emits one `Final` with no hits. Hits only ever include
 * accessible, non-excluded, non-locked items.
 */
interface SearchRepository {
    fun search(query: SearchQuery): Flow<SearchResult>

    /**
     * The exact final ordered hits this repository last delivered for [query], while the catalog
     * revision still matches. The viewer pages this snapshot so a swipe follows the order the user
     * actually saw; it must not re-run a semantic query whose deadline could degrade to a different
     * list. Implementations without a snapshot return null and replay [search].
     */
    fun lastResult(query: SearchQuery): List<SearchHit>? = null

    /** Suggestions for the query field as the user types; cheap (catalog/name lookups only). */
    fun suggestions(prefix: String): Flow<List<SearchSuggestion>>

    /**
     * Readiness for the Coverage panel and the line under the field. Coarse updates, at most
     * ~1 Hz. Per-space counts are real: `indexed` is committed searchable results, `queued` is
     * durable work waiting now, and `skipped`/`failed` are never reported as understood. The same
     * stream drives Settings through the shared indexing status.
     */
    fun observeCoverage(): Flow<SearchCoverage>

    /** Recent committed queries, newest first (local only). */
    fun observeRecent(): Flow<List<SearchQuery>>

    suspend fun recordRecent(query: SearchQuery): Outcome<Unit>

    suspend fun clearRecent(): Outcome<Unit>

    /**
     * Warm the text encoder because a search is likely (press-down on the search circle). Cheap,
     * idempotent, never forces work over the memory budget.
     */
    fun prewarm()

    /**
     * Whether the text encoder can encode *right now*, at most ~2 Hz.
     *
     * A query answered while the encoder was still loading is retried once this turns true, and the
     * "Preparing visual search" line is only honest while it is false — so a transient load can never
     * leave a loading state on screen after it has finished. Implementations without runtime
     * coupling answer `false` (never ready), which simply disables both behaviours.
     */
    fun observeEncoderReady(): Flow<Boolean> = flowOf(false)
}

/**
 * The object-label catalog: what the Things space lists and what the viewer's object chips show.
 * Implemented in :core:data over `media_objects`; only rows whose revision still matches the file
 * are returned, so a re-detected or changed photo never claims a label it no longer has.
 */
interface ObjectCatalogRepository {
    /** Labels with their photo counts and preview ids, most photos first. */
    fun observeTopLabels(limit: Int = DEFAULT_LIMIT): Flow<List<ThingSummary>>

    /** Labels for one photo, best confidence first. */
    fun observeLabels(mediaId: MediaId): Flow<List<ObjectLabel>>

    companion object {
        const val DEFAULT_LIMIT: Int = 24
    }
}

/** Explore's task spaces. Implemented in :core:data (space prefs + counts from each repository). */
interface ExploreRepository {
    /** Pinned spaces first by order, then the rest. Unconfigured/unavailable spaces are omitted. */
    fun observeSpaces(): Flow<List<ExploreSpace>>

    /** Available kinds not added, plus empty setup-capable kinds that open their owning task. */
    fun observeAddableKinds(): Flow<List<ExploreSpaceKind>>

    suspend fun addSpace(kind: ExploreSpaceKind): Outcome<SpaceId>

    suspend fun removeSpace(id: SpaceId): Outcome<Unit>

    suspend fun setPinned(id: SpaceId, pinned: Boolean): Outcome<Unit>

    /** [ordered] is the complete pinned list in its new order. */
    suspend fun reorder(ordered: List<SpaceId>): Outcome<Unit>
}
