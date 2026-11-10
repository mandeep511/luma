package app.luma.core.data.search

import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.Outcome
import app.luma.core.data.api.SearchRepository
import app.luma.core.data.json.SearchQueryCodec
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.util.Clock
import app.luma.core.data.util.guarded
import app.luma.core.data.util.throttleLatest
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.SearchRecentEntity
import app.luma.core.model.IndexSpace
import app.luma.core.model.PersonId
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchPhase
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchResult
import app.luma.core.model.SearchScope
import app.luma.core.model.SearchSuggestion
import app.luma.core.model.SuggestionKind
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Streaming search: `Coarse` (literal/metadata/filter hits, plus Hamming-only order for example
 * images) as soon as the catalog answers, then one `Final` with semantic hits appended after the
 * literal ones. Hits already shown keep their order (semantic-only hits only ever append), so
 * nothing under the finger jumps. Phases are spaced at least [MIN_PHASE_GAP_MS] apart (≈4 Hz).
 * Cancelling the collector (collectLatest on the committed query) cancels the embedding job; the
 * gateway call carries the `search.query` supersession key.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogSearchRepository(
    private val db: LumaDatabase,
    private val engine: SearchEngine,
    private val index: FlatVectorIndex,
    private val ml: MlGateway,
    private val clock: Clock,
    @ApplicationScope private val scope: CoroutineScope,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : SearchRepository {
    private val dao = db.searchDao()
    private val mediaDao = db.mediaDao()
    private val warming = AtomicBoolean(false)

    override fun search(query: SearchQuery): Flow<SearchResult> = flow {
        if (query.isEmpty && query.scope == SearchScope()) {
            emit(
                SearchResult(
                    query,
                    SearchPhase.Final,
                    emptyList(),
                    coverageNow(),
                    partial = false,
                    unavailableReason = null,
                )
            )
            return@flow
        }
        val coverage = coverageNow()
        val partial = coverage.visualIndexed < coverage.total
        val plan = engine.plan(query)
        val literal = engine.textHits(plan)
        val filtered = if (plan.filterOnly) engine.filterHits(plan) else emptyList()
        val coarseVisual =
            if (query.image != null && query.image!!.region == null)
                engine.semanticHits(plan, coarse = true).first
            else emptyList()
        val coarse = merge(merge(literal, filtered), coarseVisual)
        emit(SearchResult(query, SearchPhase.Coarse, coarse, coverage, partial, null))
        val coarseAt = clock.now()
        if (plan.filterOnly) {
            pace(coarseAt)
            emit(SearchResult(query, SearchPhase.Final, coarse, coverage, partial, null))
            return@flow
        }
        val (semantic, unavailable) = engine.semanticHits(plan, coarse = false)
        val final =
            if (query.image != null) merge(merge(literal, filtered), semantic)
            else merge(coarse, semantic)
        pace(coarseAt)
        emit(SearchResult(query, SearchPhase.Final, final, coverage, partial, unavailable))
    }
        .flowOn(io)

    /** Keeps phases at most ~4 Hz without delaying a Final that is already late. */
    private suspend fun pace(since: Long) {
        val wait = MIN_PHASE_GAP_MS - (clock.now() - since)
        if (wait > 0) delay(wait)
    }

    /**
     * [first] keeps its order; [second] adds evidence to matching hits and appends the rest in its
     * own order.
     */
    private fun merge(first: List<SearchHit>, second: List<SearchHit>): List<SearchHit> {
        if (second.isEmpty()) return first
        if (first.isEmpty()) return second
        val extra = HashMap<Long, SearchHit>(second.size * 2)
        for (h in second) extra[h.mediaId.value] = h
        val out = ArrayList<SearchHit>(first.size + second.size)
        val seen = HashSet<Long>(first.size * 2)
        for (h in first) {
            seen += h.mediaId.value
            val other = extra[h.mediaId.value]
            out +=
                if (other == null) h
                else h.copy(evidence = h.evidence + other.evidence.filter { it !in h.evidence })
        }
        for (h in second) if (h.mediaId.value !in seen) out += h
        return out
    }

    private suspend fun coverageNow(): SearchCoverage =
        withContext(io) {
            SearchCoverage(
                total = mediaDao.visibleCount(),
                visualIndexed = dao.observeVectorCount().first(),
                textIndexed = dao.observeTextCount().first(),
                facesIndexed = 0,
            )
        }

    override fun suggestions(prefix: String): Flow<List<SearchSuggestion>> = flow {
        val p = prefix.trim()
        if (p.isEmpty()) {
            emit(emptyList())
            return@flow
        }
        val like = escapeLike(p)
        val out = ArrayList<SearchSuggestion>(MAX_SUGGESTIONS)
        for (row in dao.peopleLike(like, 3)) {
            val id = dao.personNamed(row.label) ?: continue
            out +=
                SearchSuggestion(
                    SuggestionKind.Person,
                    row.label,
                    SearchQuery(scope = SearchScope(people = setOf(PersonId(id)))),
                )
        }
        DatePhrases.parse(p)?.let { range ->
            out +=
                SearchSuggestion(
                    SuggestionKind.Date,
                    p,
                    SearchQuery(scope = SearchScope(time = range)),
                )
        }
        for (row in dao.placesLike(like, 3)) out +=
            SearchSuggestion(SuggestionKind.Place, row.label, SearchQuery(text = row.label))
        for (row in dao.collectionsLike(like, 2)) {
            out +=
                SearchSuggestion(
                    SuggestionKind.Collection,
                    row.label,
                    SearchQuery(text = row.label),
                )
        }
        val recents = dao.observeRecent(RECENT_KEEP).first()
        for (r in recents) {
            if (out.size >= MAX_SUGGESTIONS) break
            val q = SearchQueryCodec.decode(r.queryJson) ?: continue
            val text = q.text ?: continue
            if (text.startsWith(p, ignoreCase = true))
                out += SearchSuggestion(SuggestionKind.Recent, text, q)
        }
        emit(out.take(MAX_SUGGESTIONS))
    }
        .flowOn(io)

    override fun observeCoverage(): Flow<SearchCoverage> =
        combine(
                mediaDao.observeVisibleCount(),
                dao.observeVectorCount(),
                dao.observeTextCount(),
                ml.coverage(IndexSpace.Faces).map { it.done }.onStart { emit(0) },
            ) { total, visual, text, faces ->
                SearchCoverage(total, minOf(visual, total), minOf(text, total), minOf(faces, total))
            }
            .distinctUntilChanged()
            .throttleLatest(COVERAGE_PERIOD_MS)
            .flowOn(io)

    override fun observeRecent(): Flow<List<SearchQuery>> =
        dao.observeRecent(RECENT_KEEP)
            .map { rows -> rows.mapNotNull { SearchQueryCodec.decode(it.queryJson) } }
            .distinctUntilChanged()
            .flowOn(io)

    override suspend fun recordRecent(query: SearchQuery): Outcome<Unit> =
        withContext(io) {
            if (query.isEmpty) return@withContext Outcome.Success(Unit)
            guarded {
                val key = SearchQueryCodec.key(query)
                val json = SearchQueryCodec.encode(query)
                val now = clock.now()
                val existing = dao.recent(key)
                if (existing != null) dao.touchRecent(existing.id, json, now)
                else
                    dao.insertRecent(
                        SearchRecentEntity(queryKey = key, queryJson = json, usedAtMillis = now)
                    )
                dao.trimRecent(RECENT_KEEP)
            }
        }

    override suspend fun clearRecent(): Outcome<Unit> =
        withContext(io) { guarded { dao.clearRecent() } }

    override fun prewarm() {
        ml.hintSearchLikely()
        // Page the resident vectors in while the finger is still down.
        if (warming.compareAndSet(false, true)) {
            scope.launch(io) {
                try {
                    index.refresh()
                } finally {
                    warming.set(false)
                }
            }
        }
    }

    private fun escapeLike(s: String): String =
        buildString(s.length) {
            for (c in s) {
                if (c == '%' || c == '_' || c == '\\') append('\\')
                append(c)
            }
        }

    private companion object {
        const val MIN_PHASE_GAP_MS = 250L
        const val COVERAGE_PERIOD_MS = 1_000L
        const val RECENT_KEEP = 20
        const val MAX_SUGGESTIONS = 8
    }
}
