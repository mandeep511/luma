package app.luma.core.data.search

import android.util.Log
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.Outcome
import app.luma.core.data.LibrarySync
import app.luma.core.data.api.SearchRepository
import app.luma.core.data.json.SearchQueryCodec
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.util.Clock
import app.luma.core.data.util.guarded
import app.luma.core.data.util.throttleLatest
import app.luma.core.database.LumaDatabase
import app.luma.core.database.model.SearchRecentEntity
import app.luma.core.ml.api.Coverage
import app.luma.core.ml.api.ModelPresence
import app.luma.core.model.IndexSpace
import app.luma.core.model.PersonId
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchModelState
import app.luma.core.model.SearchPhase
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchResult
import app.luma.core.model.SearchScope
import app.luma.core.model.SearchSpaceCoverage
import app.luma.core.model.SearchSuggestion
import app.luma.core.model.SuggestionKind
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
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
    private val runtime: app.luma.core.ml.api.Ml,
    private val settings: SettingsStore,
    private val sync: LibrarySync,
    private val clock: Clock,
    @ApplicationScope private val scope: CoroutineScope,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) : SearchRepository {
    private val dao = db.searchDao()
    private val mediaDao = db.mediaDao()
    private val objectDao = db.objectDao()
    private val warming = AtomicBoolean(false)

    private data class LastFinal(
        val query: SearchQuery,
        val mutation: Long,
        val hits: List<SearchHit>,
    )

    @Volatile private var lastFinal: LastFinal? = null

    /**
     * Snapshot for the viewer pager. Keyed by the library mutation (not the embedding stamp) so
     * background vector writes do not invalidate the order the grid just showed. A media change
     * still forces a replay.
     */
    override fun lastResult(query: SearchQuery): List<SearchHit>? {
        val mutation = sync.version.value.lastMutation
        return lastFinal?.takeIf { it.query == query && it.mutation == mutation }?.hits
    }

    override fun search(query: SearchQuery): Flow<SearchResult> = flow {
        if (query.isEmpty && query.scope == SearchScope()) {
            lastFinal = null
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
        val started = System.nanoTime()
        val coverage = coverageNow()
        val partial = coverage.visualIndexed < coverage.total
        val plan = engine.plan(query)
        // Literal text and object labels share the fast phase: both are catalog facts.
        val literal = merge(engine.textHits(plan), engine.objectHits(plan))
        val filtered = if (plan.filterOnly) engine.filterHits(plan) else emptyList()
        val coarseVisual =
            if (query.image != null && query.image!!.region == null)
                engine.semanticHits(plan, coarse = true).first
            else emptyList()
        val coarse = merge(merge(literal, filtered), coarseVisual)
        Log.i(
            "LumaSearch",
            "exact q=\"${query.text}\" fts=${plan.fts} hits=${coarse.size} " +
                "ms=${(System.nanoTime() - started) / 1_000_000}",
        )
        emit(SearchResult(query, SearchPhase.Coarse, coarse, coverage, partial, null))
        val coarseAt = clock.now()
        if (plan.filterOnly) {
            pace(coarseAt)
            emit(SearchResult(query, SearchPhase.Final, coarse, coverage, partial, null))
            return@flow
        }
        val semanticStarted = System.nanoTime()
        val (semantic, unavailable) = engine.semanticHits(plan, coarse = false)
        Log.i(
            "LumaSearch",
            "semantic q=\"${query.text}\" hits=${semantic.size} unavailable=$unavailable " +
                "ms=${(System.nanoTime() - semanticStarted) / 1_000_000}",
        )
        val final =
            if (query.image != null) merge(merge(literal, filtered), semantic)
            else merge(coarse, semantic)
        pace(coarseAt)
        lastFinal = LastFinal(query, sync.version.value.lastMutation, final)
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
            buildCoverage(
                total = mediaDao.visibleCount(),
                vectorRows = dao.observeVectorCount().first(),
                textRows = dao.observeTextCount().first(),
                objectRows = objectDao.observeMediaCount().first(),
                visual = runtime.coverage(IndexSpace.Visual).value,
                text = runtime.coverage(IndexSpace.Text).value,
                faces = runtime.coverage(IndexSpace.Faces).value,
                objects = runtime.coverage(IndexSpace.Objects).value,
                understanding = settings.observe(SettingKeys.AiUnderstandEnabled).value,
                facesConsent = settings.observe(SettingKeys.AiFaces).value,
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
                    id = "person:$id",
                )
        }
        DatePhrases.parse(p)?.let { range ->
            out +=
                SearchSuggestion(
                    SuggestionKind.Date,
                    p,
                    SearchQuery(scope = SearchScope(time = range)),
                    id = "date:${p.lowercase()}",
                )
        }
        for (row in dao.placesLike(like, 3)) out +=
            SearchSuggestion(
                SuggestionKind.Place,
                row.label,
                SearchQuery(text = row.label),
                id = "place:${row.label.lowercase()}",
            )
        for (row in objectDao.labelsLike(like, 3)) out +=
            SearchSuggestion(
                SuggestionKind.Thing,
                row.label.replaceFirstChar { it.uppercaseChar() },
                SearchQuery(text = row.label),
                id = "thing:${row.label.lowercase()}",
            )
        for (row in dao.collectionsLike(like, 2)) {
            out +=
                SearchSuggestion(
                    SuggestionKind.Collection,
                    row.label,
                    SearchQuery(text = row.label),
                    id = "collection:${row.label.lowercase()}",
                )
        }
        val recents = dao.observeRecent(RECENT_KEEP).first()
        for (r in recents) {
            if (out.size >= MAX_SUGGESTIONS) break
            val q = SearchQueryCodec.decode(r.queryJson) ?: continue
            val text = q.text ?: continue
            if (text.startsWith(p, ignoreCase = true))
                out +=
                    SearchSuggestion(
                        SuggestionKind.Recent,
                        text,
                        q,
                        id = "recent:${r.queryKey}",
                    )
        }
        emit(out.take(MAX_SUGGESTIONS))
    }
        .flowOn(io)

    /**
     * One authoritative readiness stream for the Coverage sheet and the line under the field.
     * Catalog counts say what is actually searchable; runtime [Coverage] says what is queued,
     * failed or intentionally skipped and whether the slot's weights are verified. Consent is read
     * from the same settings the indexer obeys, so People can say "off" honestly.
     */
    override fun observeCoverage(): Flow<SearchCoverage> {
        val catalog =
            combine(
                mediaDao.observeVisibleCount(),
                dao.observeVectorCount(),
                dao.observeTextCount(),
                objectDao.observeMediaCount(),
            ) { total, vectors, text, objects ->
                Counts(total, vectors, text, objects)
            }
        val spaces =
            combine(
                runtime.coverage(IndexSpace.Visual),
                runtime.coverage(IndexSpace.Text),
                runtime.coverage(IndexSpace.Faces),
                runtime.coverage(IndexSpace.Objects),
            ) { visual, text, faces, objects ->
                Spaces(visual, text, faces, objects)
            }
        val consent =
            combine(
                settings.observe(SettingKeys.AiUnderstandEnabled),
                settings.observe(SettingKeys.AiFaces),
            ) { understanding, faces ->
                understanding to faces
            }
        return combine(catalog, spaces, consent) { c, s, consentState ->
                buildCoverage(
                    total = c.total,
                    vectorRows = c.vectors,
                    textRows = c.text,
                    objectRows = c.objects,
                    visual = s.visual,
                    text = s.text,
                    faces = s.faces,
                    objects = s.objects,
                    understanding = consentState.first,
                    facesConsent = consentState.second,
                )
            }
            .distinctUntilChanged()
            .throttleLatest(COVERAGE_PERIOD_MS)
            .flowOn(io)
    }

    private class Counts(val total: Int, val vectors: Int, val text: Int, val objects: Int)

    private class Spaces(
        val visual: Coverage,
        val text: Coverage,
        val faces: Coverage,
        val objects: Coverage,
    )

    private fun buildCoverage(
        total: Int,
        vectorRows: Int,
        textRows: Int,
        objectRows: Int,
        visual: Coverage,
        text: Coverage,
        faces: Coverage,
        objects: Coverage,
        understanding: Boolean,
        facesConsent: Boolean,
    ): SearchCoverage {
        val visualIndexed = minOf(vectorRows, total).coerceAtLeast(0)
        val textIndexed = minOf(textRows, total).coerceAtLeast(0)
        val facesIndexed = minOf(faces.done, total).coerceAtLeast(0)
        val objectsIndexed = minOf(objectRows, total).coerceAtLeast(0)
        val spaces =
            listOf(
                SearchSpaceCoverage(
                    space = IndexSpace.Visual,
                    total = total,
                    indexed = visualIndexed,
                    failed = visual.failed,
                    skipped = visual.skipped,
                    queued = visual.pending,
                    skippedForMissingModel = visual.skippedForMissingModel,
                    model = modelOf(visual),
                    consented = understanding,
                    supported = visual.supported,
                ),
                SearchSpaceCoverage(
                    space = IndexSpace.Text,
                    total = total,
                    indexed = textIndexed,
                    failed = text.failed,
                    skipped = text.skipped,
                    queued = text.pending,
                    skippedForMissingModel = text.skippedForMissingModel,
                    model = modelOf(text),
                    consented = understanding,
                    // The OCR pack may not be installed yet; committed text still counts.
                    supported = text.supported || textIndexed > 0,
                ),
                SearchSpaceCoverage(
                    space = IndexSpace.Objects,
                    total = total,
                    indexed = objectsIndexed,
                    failed = objects.failed,
                    skipped = objects.skipped,
                    queued = objects.pending,
                    skippedForMissingModel = objects.skippedForMissingModel,
                    model = modelOf(objects),
                    consented = understanding,
                    supported = objects.supported || objectsIndexed > 0,
                ),
                SearchSpaceCoverage(
                    space = IndexSpace.Faces,
                    total = total,
                    indexed = facesIndexed,
                    failed = faces.failed,
                    skipped = faces.skipped,
                    queued = faces.pending,
                    skippedForMissingModel = faces.skippedForMissingModel,
                    model = modelOf(faces),
                    consented = facesConsent,
                    supported = faces.supported,
                ),
            )
        return SearchCoverage(
            total = total,
            visualIndexed = visualIndexed,
            textIndexed = textIndexed,
            facesIndexed = facesIndexed,
            objectsIndexed = objectsIndexed,
            spaces = spaces,
        )
    }

    private fun modelOf(c: Coverage): SearchModelState =
        when (c.model) {
            ModelPresence.OnDisk -> SearchModelState.OnDisk
            ModelPresence.Missing -> SearchModelState.Missing
            ModelPresence.Unknown -> SearchModelState.Unknown
        }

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
