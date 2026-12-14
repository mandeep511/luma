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
import app.luma.core.data.ml.TextEncoderState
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
import app.luma.core.model.SearchUnavailable
import app.luma.core.model.SuggestionKind
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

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
    private val doctor: SearchDoctor,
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
            doctor.record("blank-return")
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
        // Coverage is cosmetic (the footer and the sheet) and reads Room plus four runtime flows.
        // It must never be able to hold up the answer, so it has its own small bound and degrades
        // to
        // an empty snapshot.
        val coverage =
            withTimeoutOrNull(COVERAGE_BOUND_MS) { coverageNow() } ?: SearchCoverage.Empty
        val partial = coverage.visualIndexed < coverage.total
        val plan = engine.plan(query)
        val scope = query.scope
        doctor.record(
            "start text=${quote(query.text)} image=${query.image?.mediaId?.value ?: "-"} " +
                "people=${scope.people.size} kinds=${scope.kinds.size} " +
                "sources=${scope.sources.size} folders=${scope.folders.size} " +
                "time=${scope.time != null} favorites=${scope.favoritesOnly} " +
                "ai=${scope.ai} hasText=${scope.hasText} more=${query.moreLike.size} " +
                "less=${query.lessLike.size} index=${index.size} " +
                "encoder=${ml.textEncoderState()} fts=${quote(plan.fts)} " +
                "semantic=${quote(plan.semanticText)} filterOnly=${plan.filterOnly}"
        )
        // Every catalog fact is a ranked source: file name, OCR, metadata (objects/places/filter)
        // and path. They are fused with RRF, never with raw incomparable scores. Bounded too: a
        // stopped database is a terminal state, not a spinner.
        var coarseFailure: SearchUnavailable? = null
        var lexicalError: String? = null
        val lexical =
            withTimeoutOrNull(COARSE_BOUND_MS) {
                runCatching { engine.lexicalHits(plan) }
                    .onFailure {
                        // Supersession and the surrounding timeout own cancellation. A database
                        // failure is an unavailable search, never evidence that nothing matched.
                        if (it is CancellationException) throw it
                        lexicalError = "${it::class.simpleName}: ${it.message}"
                        coarseFailure = SearchUnavailable.RuntimeError
                        Log.e("LumaSearch", "lexical phase failed", it)
                    }
                    .getOrDefault(emptyList())
            }
                ?: run {
                    Log.w(
                        "LumaSearch",
                        "lexical phase exceeded ${COARSE_BOUND_MS}ms q=\"${query.text}\"",
                    )
                    coarseFailure = SearchUnavailable.TimedOut
                    emptyList()
                }
        val coarseVisual =
            if (query.image != null && query.image!!.region == null)
                engine.semanticHits(plan, coarse = true).first
            else emptyList()
        val coarse = HybridRanker.fuse(lexical, coarseVisual, RESULT_LIMIT)
        doctor.record(
            "coarse lexical=${lexical.size} visual=${coarseVisual.size} " +
                "fused=${coarse.size} failure=${coarseFailure} error=${lexicalError} " +
                "ms=${(System.nanoTime() - started) / 1_000_000}"
        )
        Log.i(
            "LumaSearch",
            "exact q=\"${query.text}\" fts=${plan.fts} sources=${lexical.size} " +
                "hits=${coarse.size} ms=${(System.nanoTime() - started) / 1_000_000}",
        )
        emit(SearchResult(query, SearchPhase.Coarse, coarse, coverage, partial, coarseFailure))
        val coarseAt = clock.now()
        if (plan.filterOnly) {
            pace(coarseAt)
            lastFinal = LastFinal(query, sync.version.value.lastMutation, coarse)
            doctor.record("filterOnly final hits=${coarse.size} failure=${coarseFailure}")
            emit(SearchResult(query, SearchPhase.Final, coarse, coverage, partial, coarseFailure))
            return@flow
        }
        val semanticStarted = System.nanoTime()
        var emittedAt = coarseAt
        // A cold query refines its own stream: the first emission is `Preparing` while the detached
        // load runs, then the same query answers without another keystroke. A busy/failed runtime
        // emits its terminal reason and the loop ends.
        engine
            .semanticUpdates(plan)
            .catch { failure ->
                doctor.record("semantic-error ${failure::class.simpleName}: ${failure.message}")
                emit(emptyList<SearchHit>() to (coarseFailure ?: SearchUnavailable.TimedOut))
            }
            .collect { (semantic, unavailable) ->
                val preparing = unavailable == SearchUnavailable.Preparing
                doctor.record(
                    "semantic hits=${semantic.size} unavailable=$unavailable " +
                        "ms=${(System.nanoTime() - semanticStarted) / 1_000_000}"
                )
                Log.i(
                    "LumaSearch",
                    "semantic hits=${semantic.size} unavailable=$unavailable " +
                        "ms=${(System.nanoTime() - semanticStarted) / 1_000_000}",
                )
                val refined = HybridRanker.fuse(lexical, semantic, RESULT_LIMIT)
                pace(emittedAt)
                if (!preparing) {
                    lastFinal = LastFinal(query, sync.version.value.lastMutation, refined)
                }
                emit(
                    SearchResult(
                        query,
                        if (preparing) SearchPhase.Refined else SearchPhase.Final,
                        refined,
                        coverage,
                        partial,
                        coarseFailure ?: unavailable,
                    )
                )
                emittedAt = clock.now()
            }
    }
        .flowOn(io)

    /** Keeps phases at most ~4 Hz without delaying a Final that is already late. */
    private suspend fun pace(since: Long) {
        val wait = MIN_PHASE_GAP_MS - (clock.now() - since)
        if (wait > 0) delay(wait)
    }

    private fun quote(value: String?): String =
        if (value.isNullOrBlank()) "-" else "\"" + value.take(80).replace('"', '\'') + "\""

    private suspend fun coverageNow(): SearchCoverage =
        withContext(io) {
            buildCoverage(
                total = mediaDao.indexableCount(),
                vectorRows = dao.observeActiveImageVectorCount().first(),
                textRows = dao.observeTextCount().first(),
                facePhotoRows = dao.observeFacePhotoCount().first(),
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
     *
     * Faces is the one space whose "indexed" number must come from the catalog, not the ledger: the
     * ledger's `done` rows record that a scan was scheduled and never decrement, so after "Delete
     * face data" they would keep claiming photos as checked (the 18 November owner report: a
     * "checked for faces" count over an empty faces table). The committed face rows are the
     * evidence that survives, and they are what the count says.
     */
    override fun observeCoverage(): Flow<SearchCoverage> {
        val catalog =
            combine(
                mediaDao.observeIndexableCount(),
                dao.observeActiveImageVectorCount(),
                dao.observeTextCount(),
                dao.observeFacePhotoCount(),
                objectDao.observeMediaCount(),
            ) { total, vectors, text, facePhotos, objects ->
                Counts(total, vectors, text, facePhotos, objects)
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
                    facePhotoRows = c.facePhotos,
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

    private class Counts(
        val total: Int,
        val vectors: Int,
        val text: Int,
        val facePhotos: Int,
        val objects: Int,
    )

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
        facePhotoRows: Int,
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
        // Live face rows, never the ledger's `done`: deleting People data empties the faces table
        // while the ledger keeps its scheduling history, and the coverage number must follow the
        // evidence, not the history.
        val facesIndexed = minOf(facePhotoRows, total).coerceAtLeast(0)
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
                    checked = text.done.coerceIn(0, total),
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
                    checked = objects.done.coerceIn(0, total),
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
                    checked = faces.done.coerceIn(0, total),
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

    /**
     * Live encoder readiness. Polled, because the gateway exposes a snapshot (the runtime publishes
     * a residency level, not an event stream), but coalesced to an edge: the UI only needs to know
     * when a cold "preparing" has finished.
     */
    override fun observeEncoderReady(): Flow<Boolean> = flow {
        while (true) {
            emit(ml.textEncoderState() == TextEncoderState.Ready)
            delay(ENCODER_POLL_MS)
        }
    }
        .distinctUntilChanged()
        .flowOn(io)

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

        /** The cosmetic footer/sheet must never delay or block the answer. */
        const val COVERAGE_BOUND_MS = 1_200L

        /** Lexical/metadata hits are a local indexed read; this is a stop, not a target. */
        const val COARSE_BOUND_MS = 2_000L

        /** Readiness polling: fast enough that "preparing" never outlives the load it describes. */
        const val ENCODER_POLL_MS = 500L

        /** Final fused list cap; RRF already ordered it, so this is a stable first page. */
        const val RESULT_LIMIT = 200
        const val RECENT_KEEP = 20
        const val MAX_SUGGESTIONS = 8
    }
}
