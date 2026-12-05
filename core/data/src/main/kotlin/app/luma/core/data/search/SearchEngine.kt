package app.luma.core.data.search

import android.util.Log
import androidx.room3.RoomRawQuery
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.ml.Embedding
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.TextEncoderState
import app.luma.core.data.util.bindChunks
import app.luma.core.database.IndexScope
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.FuzzyRow
import app.luma.core.database.dao.HitCellRow
import app.luma.core.database.dao.LexicalRow
import app.luma.core.database.dao.TextHitRow
import app.luma.core.model.AiFilter
import app.luma.core.model.AiInfoState
import app.luma.core.model.ImageQuery
import app.luma.core.model.MatchStrength
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.PersonId
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.core.model.SearchUnavailable
import app.luma.core.model.TimeRange
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.text.Normalizer
import java.time.LocalDate
import java.time.ZoneId
import java.util.BitSet
import java.util.LinkedHashMap
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A query after interpretation: which parts go to FTS, which become filters, which go to the
 * semantic index. Built once per committed query (pure string work plus at most one indexed
 * person-name lookup).
 */
class SearchPlan(
    val query: SearchQuery,
    /** FTS5 MATCH expression, or null when there is no literal text to match. */
    val fts: String?,
    /** Text for the semantic encoder, or null. */
    val semanticText: String?,
    val scope: SearchScope,
    /** Evidence implied by the interpretation (date phrase, person name). */
    val impliedEvidence: List<SearchEvidence>,
    /** True when the query is only filters (date, person, AI): results are newest first. */
    val filterOnly: Boolean,
)

/**
 * Search core shared by [CatalogSearchRepository] (streaming) and live collections (one-shot):
 * literal matches from `media_fts`, scope filters in SQL, and semantic ranking from
 * [FlatVectorIndex] with a query vector from the [MlGateway]. Every SQL path filters `accessible =
 * 1 AND hidden = 0`, and the vector path tests the same visibility bitmap, so excluded and trashed
 * items never appear.
 */
@Inject
@SingleIn(AppScope::class)
class SearchEngine(
    private val db: LumaDatabase,
    private val index: FlatVectorIndex,
    private val ml: MlGateway,
    @ApplicationScope private val scope: CoroutineScope,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val dao = db.searchDao()
    private val objects = db.objectDao()
    private val stamp = AtomicLong()

    /**
     * Normalized query text to its unit vector. Encode is ~300 ms p50, but reformulation and a
     * retyped query are the same work; a repeat never crosses the binder again. Access-ordered and
     * bounded, so scrolling through suggestions cannot grow it without limit.
     */
    private data class QueryVectorKey(val space: String, val text: String)

    private val queryVectors =
        object : LinkedHashMap<QueryVectorKey, FloatArray>(MAX_QUERY_VECTORS, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<QueryVectorKey, FloatArray>?
            ) = size > MAX_QUERY_VECTORS
        }

    /** One detached encode at a time; residency does not guarantee immediate runtime admission. */
    private val textWarmLock = Any()

    private data class TextPreparation(
        val key: QueryVectorKey,
        val result: Deferred<Embedding>,
    )

    private var textWarm: TextPreparation? = null

    private data class ImagePreparation(
        val image: ImageQuery,
        val revision: Long?,
        val space: String,
        val result: Deferred<Embedding>,
    )

    private val imageWarmLock = Any()
    private var imageWarm: ImagePreparation? = null

    private val warmingText = AtomicBoolean(false)

    /**
     * The space token the cached query vectors belong to. A migration or a resumed backend changes
     * it, and the cache is dropped: a CPU-space vector must never be ranked against a GPU corpus.
     */
    @Volatile private var spaceToken: String = ""

    init {
        scope.launch {
            db.invalidationTracker
                .createFlow(
                    "media",
                    "media_fts",
                    "media_vectors",
                    "media_text",
                    "media_objects",
                    "faces",
                    "favorites",
                    "ai_provenance",
                )
                .collect { stamp.incrementAndGet() }
        }
    }

    /** Changes whenever anything a saved query depends on changes (cache key for live sets). */
    fun catalogStamp(): Long = stamp.get()

    suspend fun plan(query: SearchQuery): SearchPlan =
        withContext(io) {
            val raw = query.text?.trim().orEmpty()
            val lower = raw.lowercase()
            var scope = query.scope
            val evidence = ArrayList<SearchEvidence>(1)
            var text: String? = raw.ifEmpty { null }
            // "AI images" maps to the provenance filter, not to embeddings (provenance §6.4).
            if (lower in AI_PHRASES) {
                scope = scope.copy(ai = scope.ai ?: AiFilter.AnyAi)
                text = null
            }
            text?.let { t ->
                DatePhrases.parse(t)?.let { range ->
                    scope = scope.copy(time = range)
                    evidence += SearchEvidence.Date(range)
                    text = null
                }
            }
            text?.let { t ->
                dao.personNamed(t)?.let { person ->
                    scope = scope.copy(people = scope.people + PersonId(person))
                    evidence += SearchEvidence.Person(PersonId(person), null)
                    text = null
                }
            }
            val t = text
            SearchPlan(
                query = query,
                fts = t?.let(::ftsExpression),
                semanticText = t,
                scope = scope,
                impliedEvidence = evidence,
                filterOnly = t == null && query.image == null,
            )
        }

    /** Literal matches (file name, folder, place, OCR), best match first, scope applied. */
    suspend fun textHits(plan: SearchPlan, limit: Int = TEXT_LIMIT): List<SearchHit> =
        withContext(io) {
            val fts = plan.fts ?: return@withContext emptyList()
            // An exact term is evidence a human can inspect: a file named `aadhar_1.jpg` is a
            // document even when the semantic classifier did not label it. The Documents scope
            // must not hide the very filename/OCR hit that proves the match; semantic and object
            // hits remain document-filtered below.
            val filter = ScopeSql.build(plan.scope, "m", includeTextScope = false)
            val sql =
                "SELECT m.id, m.uri, m.kind, m.duration_ms, m.revision, m.orientation_degrees, " +
                    "m.display_name, m.relative_path, media_fts.place AS place, " +
                    "snippet(media_fts, -1, char(1), char(2), '…', 10) AS snippet " +
                    "FROM media_fts JOIN media m ON m.id = media_fts.rowid " +
                    "WHERE media_fts MATCH ? AND m.accessible = 1 AND m.hidden = 0${filter.sql} " +
                    "ORDER BY bm25(media_fts, 2.0, 1.0, 1.5, 1.0), m.sort_taken DESC LIMIT ?"
            val rows =
                dao.textHits(
                    RoomRawQuery(sql) { st ->
                        st.bindText(1, fts)
                        var i = 2
                        for (a in filter.args) st.bindLong(i++, a)
                        st.bindLong(i, limit.toLong())
                    }
                )
            val n = rows.size.coerceAtLeast(1)
            rows.mapIndexed { rank, r -> r.toHit(score = 1f - rank / (n * 2f), plan) }
        }

    /**
     * Semantic document labels are metadata: a query that asks for a document/scan/receipt should
     * include the classifier's positive rows even when the word is not in a file name or OCR text.
     */
    private suspend fun documentHits(plan: SearchPlan): List<SearchHit> =
        withContext(io) {
            val text = plan.semanticText?.lowercase(Locale.ROOT)?.trim().orEmpty()
            if (queryTokens(text).none { it in DOCUMENT_LABEL_WORDS })
                return@withContext emptyList()
            val filter = ScopeSql.build(plan.scope, "m", includeTextScope = false)
            val sql =
                "SELECT m.id FROM media_documents d " +
                    "JOIN media m ON m.id = d.media_id AND m.revision = d.revision " +
                    "WHERE m.accessible = 1 AND m.hidden = 0" +
                    filter.sql +
                    " ORDER BY d.score DESC LIMIT ?"
            val ids =
                dao.ids(
                    RoomRawQuery(sql) { st ->
                        var i = 1
                        for (a in filter.args) st.bindLong(i++, a)
                        st.bindLong(i, DOCUMENT_SOURCE_LIMIT.toLong())
                    }
                )
            val cells = cells(ids)
            ids.mapNotNull { id ->
                cells[id]?.toHit(
                    0f,
                    listOf(SearchEvidence.Metadata("Document", "Detected document")),
                )
            }
        }

    /**
     * FTS rows with a per-column snippet. The short `…` window keeps evidence bounded; the column
     * markers tell the ranker whether the hit was the name, OCR, place or path.
     */
    private suspend fun lexicalRows(plan: SearchPlan, limit: Int): List<LexicalRow> =
        withContext(io) {
            val fts = plan.fts ?: return@withContext emptyList()
            val filter = ScopeSql.build(plan.scope, "m", includeTextScope = false)
            val sql =
                "SELECT m.id, m.uri, m.kind, m.duration_ms, m.revision, m.orientation_degrees, " +
                    "m.display_name, m.relative_path, media_fts.place AS place, " +
                    "snippet(media_fts, 0, char(1), char(2), '…', 10) AS name_snippet, " +
                    "snippet(media_fts, 1, char(1), char(2), '…', 10) AS folder_snippet, " +
                    "snippet(media_fts, 2, char(1), char(2), '…', 10) AS place_snippet, " +
                    "snippet(media_fts, 3, char(1), char(2), '…', 10) AS ocr_snippet, " +
                    "media_fts.ocr AS ocr_text " +
                    "FROM media_fts JOIN media m ON m.id = media_fts.rowid " +
                    "WHERE media_fts MATCH ? AND m.accessible = 1 AND m.hidden = 0" +
                    filter.sql +
                    " ORDER BY bm25(media_fts, 2.0, 1.0, 1.5, 1.0), m.sort_taken DESC LIMIT ?"
            dao.lexicalRows(
                RoomRawQuery(sql) { st ->
                    st.bindText(1, fts)
                    var i = 2
                    for (a in filter.args) st.bindLong(i++, a)
                    st.bindLong(i, limit.toLong())
                }
            )
        }

    /** Filter-only results (date, person, AI, favorites, kinds...), newest first. */
    suspend fun filterHits(plan: SearchPlan, limit: Int = FILTER_LIMIT): List<SearchHit> =
        withContext(io) {
            val filter = ScopeSql.build(plan.scope, "m")
            if (!ScopeSql.hasFilters(plan.scope)) return@withContext emptyList()
            val sql =
                "SELECT m.id FROM media m WHERE m.accessible = 1 AND m.hidden = 0${filter.sql} " +
                    "ORDER BY m.sort_taken DESC, m.id DESC LIMIT ?"
            val ids =
                dao.ids(
                    RoomRawQuery(sql) { st ->
                        var i = 1
                        for (a in filter.args) st.bindLong(i++, a)
                        st.bindLong(i, limit.toLong())
                    }
                )
            val cells = cells(ids)
            ids.mapIndexedNotNull { rank, id ->
                cells[id]?.toHit(
                    1f - rank / (ids.size * 2f).coerceAtLeast(1f),
                    plan.impliedEvidence.ifEmpty { listOf(scopeEvidence(plan)) },
                )
            }
        }

    /**
     * Semantic ranking. Returns the hits plus the reason visual search is unavailable, if it is.
     * [coarse] uses Hamming order only (stage A), for the first streamed phase of image queries.
     */
    suspend fun semanticHits(
        plan: SearchPlan,
        coarse: Boolean,
        limit: Int = SEMANTIC_LIMIT,
    ): Pair<List<SearchHit>, SearchUnavailable?> {
        // The one non-negotiable: never rank while the corpus is being rebuilt, and never mix two
        // spaces. Exact/OCR/metadata hits are already on screen; the status line reports
        // "rebuilding" instead of an empty result that looks like "no match". This fail-closed
        // space check comes before consent so a damaged record is never reported as "not started".
        val space = ml.semanticSpace()
        // Only an unknown/unreadable space refuses. `Rebuilding` and `Paused` rank against the
        // *active* space: its rows are complete and untouched, and the query encoder follows that
        // space's backend, so a rebuild no longer blacks out semantic search for hours. Exact/OCR
        // hits were already on screen; the status line reports the improvement separately.
        if (!space.readable) {
            return emptyList<SearchHit>() to SearchUnavailable.Rebuilding
        }
        if (space.token != spaceToken) {
            spaceToken = space.token
            synchronized(queryVectors) { queryVectors.clear() }
        }
        if (!ml.semanticSearchEnabled())
            return emptyList<SearchHit>() to SearchUnavailable.IndexNotStarted
        // A text query must never hold the result surface hostage to a busy embedding runtime.
        // Exact/OCR/metadata hits are already on screen from the coarse phase; the final phase
        // either lands inside the deadline or says honestly that visual refinement was skipped.
        if (coarse) {
            val result =
                semanticHitsBody(plan, coarse = true, limit = limit, expectedSpace = space.token)
            return if (sameSpace(space.token)) result
            else emptyList<SearchHit>() to SearchUnavailable.Rebuilding
        }
        // Residency first, encode second. The deadline below bounds the text encode and the ANN
        // query; it must never run over a first model load. Cancelling a load used to leave the
        // next query to start it again, so the owner never got a single semantic result. A load
        // in progress is a calm [Preparing], and a warm already running gets a bounded chance to
        // finish rather than failing this query.
        prepareText(plan.semanticText, space.token)?.let {
            return emptyList<SearchHit>() to it
        }
        val startedAt = System.nanoTime()
        return try {
            withTimeout(SEMANTIC_DEADLINE_MS) {
                    semanticHitsBody(
                        plan,
                        coarse = false,
                        limit = limit,
                        expectedSpace = space.token,
                    )
                }
                .let { result ->
                    if (sameSpace(space.token)) result
                    else emptyList<SearchHit>() to SearchUnavailable.Rebuilding
                }
                .also { (hits, reason) ->
                    // The one line that says the visual phase really ran and what it found.
                    Log.i(
                        "LumaSearch",
                        "semantic hits=${hits.size} unavailable=$reason " +
                            "ms=${(System.nanoTime() - startedAt) / 1_000_000}",
                    )
                }
        } catch (e: TimeoutCancellationException) {
            Log.i(
                "LumaSearch",
                "semantic deadline ${SEMANTIC_DEADLINE_MS}ms reached; exact results kept",
            )
            emptyList<SearchHit>() to SearchUnavailable.RuntimeBusy
        } catch (c: kotlin.coroutines.cancellation.CancellationException) {
            // Superseded by a newer query: not an answer, just the end of this one.
            throw c
        } catch (t: Throwable) {
            // An unexpected failure in the visual phase must never take the search flow (and the
            // screen's spinner) down with it: answer with what the lexical pass found and say so.
            Log.e("LumaSearch", "semantic phase failed; lexical kept", t)
            emptyList<SearchHit>() to SearchUnavailable.RuntimeError
        }
    }

    /**
     * The query vector for an example photo. A committed whole-image vector is the fast path (zero
     * inference). A photo the index has not learned yet, or an explicit region, is encoded now with
     * the query role: image search must not depend on whether that particular photo has already
     * been indexed. A cold encoder is a calm [SearchUnavailable.Preparing] — the load runs detached
     * on the application scope and the same query is retried when it lands, never a deadline-killed
     * load. The caller's semantic deadline still bounds the encode.
     */
    private suspend fun imageQueryVector(
        image: ImageQuery,
        coarse: Boolean = false,
        expectedSpace: String,
    ): Pair<FloatArray?, SearchUnavailable?> {
        if (image.region == null) {
            index.vectorOf(image.mediaId.value)?.let {
                return it to null
            }
        }
        // The coarse preview is a synchronous first frame; it may only use a vector that already
        // exists. Encoding an unindexed source belongs to the bounded final phase, never before the
        // first emission.
        if (coarse) return null to null
        val revision =
            withContext(io) { dao.cells(listOf(image.mediaId.value)).singleOrNull()?.revision }
                ?: return null to SearchUnavailable.ReferenceUnavailable
        val existing =
            synchronized(imageWarmLock) {
                imageWarm?.takeIf {
                    it.image == image && it.revision == revision && it.space == expectedSpace
                }
            }
        if (existing != null || ml.textEncoderState() != TextEncoderState.Ready) {
            ml.warmTextEncoder()
            val preparation = existing ?: warmImageDetached(image, revision, expectedSpace)
            val result =
                withTimeoutOrNull(PREPARE_WAIT_MS) { preparation.result.await() }
                    ?: return null to SearchUnavailable.Preparing
            if (preparation.image == image && preparation.revision == revision) {
                synchronized(imageWarmLock) { if (imageWarm === preparation) imageWarm = null }
                if (!sameSpace(preparation.space)) return null to SearchUnavailable.Rebuilding
                if (
                    result is Embedding.Ok &&
                        withContext(io) {
                            dao.cells(listOf(image.mediaId.value)).singleOrNull()?.revision
                        } != revision
                )
                    return null to SearchUnavailable.ReferenceUnavailable
                return when (result) {
                    is Embedding.Ok -> FlatVectorIndex.normalized(result.vector) to null
                    is Embedding.Unavailable -> null to result.reason
                }
            }
            // A previous source paid the shared model load. Its result, including source-specific
            // failures, belongs to that source; retry this one with a fresh inference budget.
            return null to SearchUnavailable.Preparing
        }
        return when (val e = ml.embedRegion(image.mediaId, image.region, SUPERSEDE)) {
            is Embedding.Ok -> FlatVectorIndex.normalized(e.vector) to null
            is Embedding.Unavailable -> null to e.reason
        }
    }

    /**
     * Keep the current query subscribed to its detached preparation. Preparing is an intermediate
     * result; completion refines the same query once, without requiring another keystroke. The
     * caller owns only this wait, never the application-scoped model load.
     */
    fun semanticUpdates(
        plan: SearchPlan,
        limit: Int = SEMANTIC_LIMIT,
    ): Flow<Pair<List<SearchHit>, SearchUnavailable?>> = flow {
        val first = semanticHits(plan, coarse = false, limit = limit)
        emit(first)
        if (
            first.second != SearchUnavailable.Preparing &&
                (first.second != SearchUnavailable.RuntimeBusy || plan.query.image != null)
        )
            return@flow
        if (plan.query.image != null) {
            val completed =
                withTimeoutOrNull(PREPARATION_COMPLETION_WAIT_MS) {
                    var next = first
                    while (next.second == SearchUnavailable.Preparing) {
                        val preparation = synchronized(imageWarmLock) { imageWarm } ?: break
                        preparation.result.await()
                        next = semanticHits(plan, coarse = false, limit = limit)
                        emit(next)
                    }
                    next.second != SearchUnavailable.Preparing
                }
            if (completed != true) emit(emptyList<SearchHit>() to SearchUnavailable.RuntimeBusy)
            return@flow
        }
        val completed =
            withTimeoutOrNull(PREPARATION_COMPLETION_WAIT_MS) {
                var next = first
                while (
                    next.second == SearchUnavailable.Preparing ||
                        next.second == SearchUnavailable.RuntimeBusy
                ) {
                    if (next.second == SearchUnavailable.RuntimeBusy) {
                        // The gateway's own admission budget can expire during a cold load.
                        // Keep the visible query subscribed until the bounded recovery window ends.
                        delay(1_000)
                        next = semanticHits(plan, coarse = false, limit = limit)
                        emit(next)
                        continue
                    }
                    val preparation = synchronized(textWarmLock) { textWarm } ?: break
                    val result = preparation.result.await()
                    // A burst of keystrokes shares admission, but an earlier query's failure
                    // belongs
                    // to that query. The current query must get its own encode after admission
                    // frees.
                    val needed = buildList {
                        plan.semanticText?.let { text ->
                            add(queryKey(text))
                            SearchAttributes.parse(text)?.let { attributes ->
                                add(queryKey(attributes.colour))
                                add(queryKey(attributes.item))
                            }
                        }
                    }
                    if (
                        preparation.key.space == ml.semanticSpace().token &&
                            preparation.key.text in needed &&
                            result is Embedding.Unavailable
                    ) {
                        next = emptyList<SearchHit>() to result.reason
                    } else {
                        next = semanticHits(plan, coarse = false, limit = limit)
                    }
                    emit(next)
                }
                next.second != SearchUnavailable.Preparing &&
                    next.second != SearchUnavailable.RuntimeBusy
            }
        if (completed != true) emit(emptyList<SearchHit>() to SearchUnavailable.RuntimeBusy)
    }

    /**
     * Gate the semantic phase on encoder residency. Returns null when the query may encode inside
     * the deadline, or the honest transient reason when it may not.
     *
     * A cold encoder starts a detached first encode (the same work the query will need) on the
     * application scope, so no query deadline and no newer keystroke can cancel the load. The
     * caller then waits a bounded slice of a warm that is already running; a load longer than that
     * reports [SearchUnavailable.Preparing] instead of abandoning it.
     */
    private suspend fun prepareText(text: String?, expectedSpace: String): SearchUnavailable? {
        if (text == null) return null
        if (cachedQuery(text, expectedSpace) != null) return null
        // Even a resident encoder can wait behind another model's lease or an indexing invoke.
        // Preserve its admission across the short UI budget, just as during cold startup. Otherwise
        // each automatic retry cancels the useful request before it gets a chance to run.
        // Both are idempotent and detached: the focus/press-down hint, and this query's own encode
        // (which is also what makes a build with anticipation hints switched off converge).
        ml.warmTextEncoder()
        // Awaiting a detached Deferred returns a completed failure immediately and does not cancel
        // the application-scoped load when this caller times out.
        val preparation = warmDetached(text, expectedSpace)
        return when (
            val result = withTimeoutOrNull(PREPARE_WAIT_MS) { preparation.result.await() }
        ) {
            is Embedding.Ok ->
                when {
                    !sameSpace(expectedSpace) -> SearchUnavailable.Rebuilding
                    cachedQuery(text, expectedSpace) != null -> null
                    else -> SearchUnavailable.Preparing
                }
            is Embedding.Unavailable ->
                if (preparation.key.text == queryKey(text)) result.reason
                else SearchUnavailable.Preparing
            null -> SearchUnavailable.Preparing
        }
    }

    private fun sameSpace(expectedSpace: String): Boolean =
        ml.semanticSpace().let { it.readable && it.token == expectedSpace }

    /** Cache key: case, diacritics and repeated whitespace do not change the embedding. */
    private fun queryKey(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(DIACRITICS, "")
            .lowercase(Locale.ROOT)
            .replace(WHITESPACE, " ")
            .trim()

    private fun cachedQuery(text: String, expectedSpace: String): FloatArray? =
        synchronized(queryVectors) { queryVectors[QueryVectorKey(expectedSpace, queryKey(text))] }

    private fun rememberQuery(text: String, vector: FloatArray, expectedSpace: String) {
        synchronized(queryVectors) {
            if (sameSpace(expectedSpace))
                queryVectors[QueryVectorKey(expectedSpace, queryKey(text))] = vector
        }
    }

    /**
     * The query's own encode on the application scope. No supersession key: this is the useful
     * first encode (and the load it pays), not a type-ahead to cancel. At most one runs at a time;
     * a burst of keystrokes shares the same model load.
     */
    private fun warmDetached(text: String, expectedSpace: String): TextPreparation =
        synchronized(textWarmLock) {
            textWarm?.takeIf { it.result.isActive && it.key.space == expectedSpace }
                ?: TextPreparation(
                        QueryVectorKey(expectedSpace, queryKey(text)),
                        scope.async(io) {
                            try {
                                ml.embedText(text, supersede = null).also { result ->
                                    if (result is Embedding.Ok)
                                        rememberQuery(text, result.vector, expectedSpace)
                                }
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (t: Throwable) {
                                // Keep the native cause in the runtime log; never print query
                                // content
                                // here.
                                Log.e(
                                    "LumaSearch",
                                    "detached query encode failed type=${t.javaClass.simpleName}",
                                )
                                Embedding.Unavailable(SearchUnavailable.RuntimeFailure)
                            }
                        },
                    )
                    .also {
                        textWarm = it
                    }
        }

    /** One cold image encode survives its subscription, sharing the engine load across sources. */
    private fun warmImageDetached(
        image: ImageQuery,
        revision: Long?,
        expectedSpace: String,
    ): ImagePreparation =
        synchronized(imageWarmLock) {
            imageWarm?.takeIf {
                it.space == expectedSpace &&
                    (it.result.isActive || (it.image == image && it.revision == revision))
            }
                ?: ImagePreparation(
                        image,
                        revision,
                        expectedSpace,
                        scope.async(io) {
                            try {
                                ml.embedRegion(image.mediaId, image.region, supersede = null)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                throw cancelled
                            } catch (t: Throwable) {
                                Log.e(
                                    "LumaSearch",
                                    "detached image encode failed type=${t.javaClass.simpleName}",
                                )
                                Embedding.Unavailable(SearchUnavailable.RuntimeFailure)
                            }
                        },
                    )
                    .also { imageWarm = it }
        }

    /**
     * Unit query vector for [text], from the LRU or the encoder. Null vector carries the reason.
     */
    private suspend fun queryVector(
        text: String,
        expectedSpace: String,
    ): Pair<FloatArray?, SearchUnavailable?> {
        cachedQuery(text, expectedSpace)?.let {
            return it to null
        }
        prepareText(text, expectedSpace)?.let {
            return null to it
        }
        val vector = cachedQuery(text, expectedSpace)
        return vector to if (vector == null) SearchUnavailable.Rebuilding else null
    }

    private suspend fun semanticHitsBody(
        plan: SearchPlan,
        coarse: Boolean,
        limit: Int,
        expectedSpace: String,
    ): Pair<List<SearchHit>, SearchUnavailable?> {
        if (!ml.semanticSearchEnabled())
            return emptyList<SearchHit>() to SearchUnavailable.IndexNotStarted
        val query = plan.query
        val vector: FloatArray =
            when {
                query.image != null -> {
                    val (imageVector, reason) =
                        imageQueryVector(query.image!!, coarse, expectedSpace)
                    if (imageVector == null) return emptyList<SearchHit>() to reason
                    imageVector
                }
                plan.semanticText != null -> {
                    val (textVector, reason) = queryVector(plan.semanticText, expectedSpace)
                    if (textVector == null) return emptyList<SearchHit>() to reason
                    textVector
                }
                else -> return emptyList<SearchHit>() to null
            }
        // Consent can change while an encode is suspended. Recheck before touching/ranking the
        // stored corpus, even when the query vector came from the cache or an example image.
        if (!ml.semanticSearchEnabled())
            return emptyList<SearchHit>() to SearchUnavailable.IndexNotStarted
        if (!sameSpace(expectedSpace)) return emptyList<SearchHit>() to SearchUnavailable.Rebuilding
        if (index.size == 0 && !index.refresh())
            return emptyList<SearchHit>() to SearchUnavailable.IndexNotStarted
        val q = refine(FlatVectorIndex.normalized(vector), query.moreLike, query.lessLike)
        val allowed = allowedSet(plan)
        val exclude = query.image?.mediaId?.value
        // A colour+garment query needs a wider candidate set than the visible list so the
        // independent attribute bands can see enough of the corpus. Still bounded; the exact
        // cosine scan is over resident vectors only.
        val attributes = if (coarse) null else plan.semanticText?.let(SearchAttributes::parse)
        val wanted = if (attributes != null) maxOf(limit + 1, HYBRID_CANDIDATES) else limit + 1
        val scored =
            index.search(q, allowed, wanted, coarse).filter { it.mediaId != exclude }.take(wanted)
        if (scored.isEmpty())
            return emptyList<SearchHit>() to
                (if (index.size == 0) SearchUnavailable.IndexNotStarted else null)
        if (attributes != null) return attributeHits(attributes, q, scored, limit, expectedSpace)
        val cells = cells(scored.take(limit).map { it.mediaId })
        val top = scored.first().score.coerceAtLeast(1e-3f)
        // A fixed floor cannot work in this space: the owner's 627-vector index has a median
        // pairwise cosine of 0.64, so an absolute 0.08 kept all 200 hits for every query,
        // including "dog" and "sunset". The list ended in a noise tail that looked random while
        // scrolling. Keep the Strong band relative to the query's own best score instead.
        val floor = semanticFloor(top)
        val hits =
            scored.take(limit).mapNotNull { s ->
                val c = cells[s.mediaId] ?: return@mapNotNull null
                if (s.score < floor) return@mapNotNull null
                c.toHit(s.score, listOf(SearchEvidence.Visual(strength(s.score, top))))
            }
        return hits to null
    }

    /**
     * Colour + garment path. The full phrase alone cannot separate "black t-shirt" from a teal
     * t-shirt or a black object; the independent attribute scores can. Both attributes must be in
     * their own strong band, and the hit says which two signals were required.
     */
    private suspend fun attributeHits(
        attributes: SearchAttributes,
        full: FloatArray,
        scored: List<ScoredId>,
        limit: Int,
        expectedSpace: String,
    ): Pair<List<SearchHit>, SearchUnavailable?> {
        val (colour, colourReason) = queryVector(attributes.colour, expectedSpace)
        if (colour == null) return emptyList<SearchHit>() to colourReason
        val (item, itemReason) = queryVector(attributes.item, expectedSpace)
        if (item == null) return emptyList<SearchHit>() to itemReason
        val vectors = index.vectorsFor(scored.map { it.mediaId })
        val ranked =
            AttributeRanker.rank(
                candidates = scored,
                vectors = vectors,
                full = full,
                colour = FlatVectorIndex.normalized(colour),
                item = FlatVectorIndex.normalized(item),
                limit = limit,
            )
        Log.i(
            "LumaSearch",
            "attributes=${attributes.label} candidates=${scored.size} kept=${ranked.size}",
        )
        if (ranked.isEmpty()) return emptyList<SearchHit>() to null
        val cells = cells(ranked.map { it.mediaId })
        val hits = ranked.mapNotNull { r ->
            val c = cells[r.mediaId] ?: return@mapNotNull null
            c.toHit(
                r.score,
                listOf(
                    SearchEvidence.Visual(strength(r.score, 1f)),
                    SearchEvidence.Metadata("Matched", attributes.label),
                ),
            )
        }
        return hits to null
    }

    /**
     * Literal object-label matches. Only labels the photo really has count: the query text is
     * compared with `media_objects.label` (case-insensitive, plus a conservative singular form), so
     * "dog" never matches a photo whose only animal is a "hot dog" detection and a photo without
     * the label is never borrowed from semantic similarity. Evidence is [SearchEvidence.Thing].
     */
    suspend fun objectHits(plan: SearchPlan, limit: Int = OBJECT_LIMIT): List<SearchHit> =
        withContext(io) {
            val candidates = objectLabelCandidates(plan.query.text.orEmpty())
            if (candidates.isEmpty()) return@withContext emptyList()
            val filter = ScopeSql.build(plan.scope, "m")
            val marks = candidates.joinToString(", ") { "?" }
            val sql =
                "SELECT m.id, m.uri, m.kind, m.duration_ms, m.revision, m.orientation_degrees, " +
                    "o.label, o.best_score " +
                    "FROM media_objects o " +
                    "JOIN media m ON m.id = o.media_id AND m.revision = o.revision " +
                    // Labels are stored lowercase, so this is an index probe on
                    // media_objects.label.
                    "WHERE o.label IN ($marks) AND m.accessible = 1 AND m.hidden = 0 " +
                    "AND m.kind = 0${filter.sql} " +
                    "ORDER BY o.best_score DESC, m.sort_taken DESC, m.id DESC LIMIT ?"
            val rows =
                objects.hits(
                    RoomRawQuery(sql) { st ->
                        var i = 1
                        for (c in candidates) st.bindText(i++, c)
                        for (a in filter.args) st.bindLong(i++, a)
                        st.bindLong(i, limit.toLong())
                    }
                )
            val n = rows.size.coerceAtLeast(1)
            rows
                .distinctBy { it.id }
                .mapIndexed { rank, r ->
                    SearchHit(
                        mediaId = MediaId(r.id),
                        uri = r.uri,
                        kind = MediaKind.Image,
                        revision = r.revision,
                        orientationDegrees = r.orientationDegrees,
                        durationMillis = r.durationMillis ?: 0L,
                        score = 1f - rank / (n * 2f),
                        evidence = listOf(SearchEvidence.Thing(r.label, null)),
                    )
                }
        }

    /**
     * Lexical source lists for the hybrid ranker: file name, OCR, metadata (objects/places/filter)
     * and path, each separately ranked. Fuzzy name/OCR/path only runs when the exact FTS phase
     * found fewer than [FUZZY_EXACT_BELOW] rows, and is cached per token so typing cannot scan the
     * catalog on every keystroke.
     */
    internal suspend fun lexicalHits(
        plan: SearchPlan,
        limit: Int = LEXICAL_LIMIT,
    ): List<SourceList> {
        val queryTokens = queryTokens(plan.semanticText)
        val filtered = if (plan.filterOnly) filterHits(plan, FILTER_LIMIT) else emptyList()
        if (queryTokens.isEmpty()) {
            return if (filtered.isEmpty()) emptyList()
            else listOf(SourceList(LexicalSource.Metadata, MatchKind.Exact, filtered))
        }
        val rows = lexicalRows(plan, limit)
        val documents =
            if (rows.isEmpty()) emptySet()
            else withContext(io) { dao.documentIds(rows.map { it.id }.distinct()).toSet() }
        val groups = LinkedHashMap<Pair<LexicalSource, MatchKind>, MutableSource>()
        for (row in rows) {
            if (hasMarker(row.nameSnippet)) {
                val (kind, matched) = columnMatch(queryTokens, row.displayName) ?: continue
                groups
                    .source(LexicalSource.Name, kind, queryTokens.size)
                    .add(
                        row.toHit(listOf(SearchEvidence.Metadata("File name", row.displayName))),
                        matched,
                    )
            }
            if (hasMarker(row.ocrSnippet)) {
                val text = row.ocrText.orEmpty()
                val (kind, matched) = columnMatch(queryTokens, text) ?: continue
                val evidence = mutableListOf<SearchEvidence>(snippetEvidence(row.ocrSnippet))
                val isDocument = row.id in documents
                if (isDocument) evidence += SearchEvidence.Metadata("Document", "Detected document")
                val source = if (isDocument) LexicalSource.OcrDocument else LexicalSource.Ocr
                groups.source(source, kind, queryTokens.size).add(row.toHit(evidence), matched)
            }
            val place = row.place
            if (hasMarker(row.placeSnippet) && place != null) {
                val (kind, matched) = columnMatch(queryTokens, place) ?: continue
                groups
                    .source(LexicalSource.Metadata, kind, queryTokens.size)
                    .add(row.toHit(listOf(SearchEvidence.Place(place))), matched)
            }
            val path = row.relativePath
            if (hasMarker(row.folderSnippet) && !path.isNullOrBlank()) {
                val (kind, matched) =
                    columnMatch(queryTokens, path, ignoreGenericPath = true) ?: continue
                groups
                    .source(LexicalSource.Path, kind, queryTokens.size)
                    .add(
                        row.toHit(
                            listOf(
                                SearchEvidence.Metadata(
                                    "Folder",
                                    path.trimEnd('/'),
                                )
                            )
                        ),
                        matched,
                    )
            }
        }
        val objects = objectHits(plan, OBJECT_LIMIT)
        if (objects.isNotEmpty())
            groups.source(LexicalSource.Metadata, MatchKind.Exact, queryTokens.size).addAll(objects)
        if (filtered.isNotEmpty())
            groups
                .source(LexicalSource.Metadata, MatchKind.Exact, queryTokens.size)
                .addAll(filtered)

        // Collection names are metadata, not folder paths: membership is explicit and ordered.
        val collections =
            withContext(io) { dao.collectionNames() }
                .mapNotNull { c -> columnMatch(queryTokens, c.name)?.let { c to it } }
                .take(MAX_COLLECTIONS)
        for ((collection, match) in collections) {
            val (kind, matched) = match
            val members = collectionMembers(plan, collection.id)
            val memberCells = cells(members)
            for (id in members) {
                val cell = memberCells[id] ?: continue
                groups
                    .source(LexicalSource.Metadata, kind, queryTokens.size)
                    .add(
                        cell.toHit(
                            0f,
                            listOf(SearchEvidence.Metadata("Collection", collection.name)),
                        ),
                        matched,
                    )
            }
        }
        val documentLabelHits = documentHits(plan)
        if (documentLabelHits.isNotEmpty())
            groups
                .source(LexicalSource.Metadata, MatchKind.Exact, queryTokens.size)
                .addAll(documentLabelHits)

        val exact = groups.values.map { it.toList() }
        val exactCount = exact.sumOf { it.hits.size }
        val exactIds = groups.values.flatMap { it.ids() }.toSet()
        val fuzzy =
            if (exactCount >= FUZZY_EXACT_BELOW) emptyList()
            else fuzzySources(plan, queryTokens, documents, limit, exactIds)
        return exact + fuzzy
    }

    /** Apply scope and visibility before limiting, so matching members cannot be crowded out. */
    private suspend fun collectionMembers(plan: SearchPlan, collectionId: Long): List<Long> =
        withContext(io) {
            val filter = ScopeSql.build(plan.scope, "m")
            val sql =
                "SELECT m.id FROM collection_members cm JOIN media m ON m.id = cm.media_id " +
                    "WHERE cm.collection_id = ? AND m.accessible = 1 AND m.hidden = 0" +
                    filter.sql +
                    " ORDER BY cm.sort_key DESC, cm.media_id DESC LIMIT ?"
            dao.ids(
                RoomRawQuery(sql) { st ->
                    st.bindLong(1, collectionId)
                    var i = 2
                    for (a in filter.args) st.bindLong(i++, a)
                    st.bindLong(i, COLLECTION_MEMBERS.toLong())
                }
            )
        }

    private class MutableSource(
        private val source: LexicalSource,
        private val kind: MatchKind,
        private val tokenCount: Int,
    ) {
        private val seen = HashSet<Long>()
        private val hits = ArrayList<SearchHit>()
        private val coverage = ArrayList<Float>()

        fun add(hit: SearchHit, matchedTokens: Int) {
            if (!seen.add(hit.mediaId.value)) return
            hits += hit
            coverage += (matchedTokens.toFloat() / tokenCount.coerceAtLeast(1)).coerceIn(0f, 1f)
        }

        fun addAll(other: List<SearchHit>) {
            other.forEach { add(it, tokenCount) }
        }

        fun toList(): SourceList = SourceList(source, kind, hits, coverage)

        fun ids(): Set<Long> = seen
    }

    private fun LinkedHashMap<Pair<LexicalSource, MatchKind>, MutableSource>.source(
        source: LexicalSource,
        kind: MatchKind,
        tokenCount: Int,
    ): MutableSource = getOrPut(source to kind) { MutableSource(source, kind, tokenCount) }

    /**
     * Matched-token count for a column. Exact means every query token is a whole token there;
     * otherwise the match is a prefix.
     */
    private fun columnMatch(
        queryTokens: List<String>,
        text: String?,
        ignoreGenericPath: Boolean = false,
    ): Pair<MatchKind, Int>? {
        if (text.isNullOrBlank()) return null
        val column =
            tokens(text).filterNot { ignoreGenericPath && it in GENERIC_PATH_TOKENS }.toSet()
        val matched = queryTokens.filter { q -> column.any { c -> c == q || c.startsWith(q) } }
        if (matched.isEmpty()) return null
        val exact = matched.size == queryTokens.size && matched.all { q -> column.contains(q) }
        return (if (exact) MatchKind.Exact else MatchKind.Prefix) to matched.size
    }

    private fun hasMarker(snippet: String?): Boolean = snippet?.contains('\u0001') == true

    private fun queryTokens(text: String?): List<String> =
        tokens(text).distinct().take(MAX_QUERY_TOKENS)

    private fun tokens(text: String?): List<String> {
        if (text.isNullOrBlank()) return emptyList()
        val normalized =
            Normalizer.normalize(text, Normalizer.Form.NFD)
                .replace(DIACRITICS, "")
                .lowercase(Locale.ROOT)
        return WORD.findAll(normalized).map { it.value }.filter { it.isNotEmpty() }.toList()
    }

    private fun LexicalRow.toHit(evidence: List<SearchEvidence>): SearchHit =
        SearchHit(
            mediaId = MediaId(id),
            uri = uri,
            kind = if (kind == 1) MediaKind.Video else MediaKind.Image,
            revision = revision,
            orientationDegrees = orientationDegrees,
            durationMillis = durationMillis ?: 0L,
            score = 0f,
            evidence = evidence,
        )

    private data class FuzzyMatch(
        val row: FuzzyRow,
        val name: Boolean,
        val ocr: Boolean,
        val path: Boolean,
        val matched: LinkedHashSet<String>,
    )

    private suspend fun fuzzySources(
        plan: SearchPlan,
        queryTokens: List<String>,
        documents: Set<Long>,
        limit: Int,
        exactIds: Set<Long>,
    ): List<SourceList> {
        val eligible = queryTokens.filter { it.length >= MIN_FUZZY_TOKEN }.take(MAX_FUZZY_TOKENS)
        if (eligible.isEmpty()) return emptyList()
        val candidates = LinkedHashMap<Long, FuzzyMatch>()
        for (token in eligible) {
            for (row in fuzzyRowsFor(plan, token)) {
                if (row.id in exactIds) continue
                val inName = fuzzyIn(token, row.displayName)
                val inOcr = fuzzyIn(token, row.ocrText)
                val inPath = fuzzyIn(token, row.relativePath, ignoreGenericPath = true)
                if (!inName && !inOcr && !inPath) continue
                val match =
                    candidates.getOrPut(row.id) {
                        FuzzyMatch(row, name = false, ocr = false, path = false, LinkedHashSet())
                    }
                match.matched += token
                candidates[row.id] =
                    match.copy(
                        name = match.name || inName,
                        ocr = match.ocr || inOcr,
                        path = match.path || inPath,
                    )
            }
        }
        if (candidates.isEmpty()) return emptyList()
        val total = queryTokens.size.coerceAtLeast(1)
        val groups = LinkedHashMap<LexicalSource, MutableList<Pair<SearchHit, Float>>>()
        for (candidate in
            candidates.values.sortedWith(
                compareByDescending<FuzzyMatch> { it.matched.size }
                    .thenBy { sourcePriority(it, documents) }
                    .thenBy { it.row.id }
            )) {
            val source = sourceOf(candidate, documents)
            val evidence = ArrayList<SearchEvidence>()
            if (candidate.name)
                evidence += SearchEvidence.Metadata("File name", candidate.row.displayName)
            if (candidate.ocr) {
                val token = candidate.matched.firstOrNull { fuzzyIn(it, candidate.row.ocrText) }
                if (token != null) evidence += fuzzyTextEvidence(candidate.row.ocrText, token)
            }
            if (candidate.path)
                evidence +=
                    SearchEvidence.Metadata(
                        "Folder",
                        candidate.row.relativePath.orEmpty().trimEnd('/'),
                    )
            evidence += SearchEvidence.Metadata("Spelling", "fuzzy match")
            if (candidate.row.id in documents)
                evidence += SearchEvidence.Metadata("Document", "Detected document")
            val hit =
                SearchHit(
                    mediaId = MediaId(candidate.row.id),
                    uri = candidate.row.uri,
                    kind = if (candidate.row.kind == 1) MediaKind.Video else MediaKind.Image,
                    revision = candidate.row.revision,
                    orientationDegrees = candidate.row.orientationDegrees,
                    durationMillis = candidate.row.durationMillis ?: 0L,
                    score = 0f,
                    evidence = evidence,
                )
            groups.getOrPut(source) { ArrayList() } +=
                hit to (candidate.matched.size.toFloat() / total).coerceIn(0f, 1f)
        }
        return groups.map { (source, rows) ->
            SourceList(
                source,
                MatchKind.Fuzzy,
                rows.map { it.first }.take(limit),
                rows.map { it.second }.take(limit),
            )
        }
    }

    private fun sourceOf(candidate: FuzzyMatch, documents: Set<Long>): LexicalSource =
        when {
            candidate.name -> LexicalSource.Name
            candidate.ocr && candidate.row.id in documents -> LexicalSource.OcrDocument
            candidate.ocr -> LexicalSource.Ocr
            else -> LexicalSource.Path
        }

    private fun sourcePriority(candidate: FuzzyMatch, documents: Set<Long>): Int =
        sourceOf(candidate, documents).priority

    private val fuzzyCache =
        object : LinkedHashMap<String, CachedFuzzy>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedFuzzy>?) =
                size > MAX_FUZZY_CACHE
        }

    private data class CachedFuzzy(val stamp: Long, val rows: List<FuzzyRow>)

    private suspend fun fuzzyRowsFor(plan: SearchPlan, token: String): List<FuzzyRow> {
        val now = stamp.get()
        val key = "$token|${plan.scope}"
        synchronized(fuzzyCache) {
            fuzzyCache[key]
                ?.takeIf { it.stamp == now }
                ?.let {
                    return it.rows
                }
        }
        val anchor = token.take(4)
        val filter = ScopeSql.build(plan.scope, "m", includeTextScope = false)
        val sql =
            "SELECT m.id, m.uri, m.kind, m.duration_ms, m.revision, m.orientation_degrees, " +
                "m.display_name, m.relative_path, t.ocr_text AS ocr_text " +
                "FROM media m LEFT JOIN media_text t " +
                "ON t.media_id = m.id AND t.revision = m.revision " +
                "WHERE m.accessible = 1 AND m.hidden = 0 " +
                "AND (m.display_name LIKE ? OR m.relative_path LIKE ? OR t.ocr_text LIKE ?)" +
                filter.sql +
                " LIMIT ?"
        val rows =
            dao.fuzzyRows(
                RoomRawQuery(sql) { st ->
                    val pattern = "%$anchor%"
                    st.bindText(1, pattern)
                    st.bindText(2, pattern)
                    st.bindText(3, pattern)
                    var i = 4
                    for (a in filter.args) st.bindLong(i++, a)
                    st.bindLong(i, FUZZY_SCAN_LIMIT.toLong())
                }
            )
        synchronized(fuzzyCache) { fuzzyCache[key] = CachedFuzzy(now, rows) }
        return rows
    }

    private fun fuzzyIn(
        query: String,
        text: String?,
        ignoreGenericPath: Boolean = false,
    ): Boolean =
        tokens(text).any {
            (!ignoreGenericPath || it !in GENERIC_PATH_TOKENS) && withinEdits(query, it)
        }

    private fun withinEdits(a: String, b: String): Boolean {
        val shorter = minOf(a.length, b.length)
        if (shorter < MIN_FUZZY_TOKEN) return false
        val max = if (shorter >= 9) 2 else 1
        return editDistanceAtMost(a, b, max)
    }

    private fun editDistanceAtMost(a: String, b: String, max: Int): Boolean {
        if (kotlin.math.abs(a.length - b.length) > max) return false
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            var rowMin = current[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
                if (current[j] < rowMin) rowMin = current[j]
            }
            if (rowMin > max) return false
            previous = current
        }
        return previous[b.length] <= max
    }

    private fun fuzzyTextEvidence(text: String?, token: String): SearchEvidence.Text {
        val source = text.orEmpty()
        val match = WORD.findAll(source).firstOrNull { withinEdits(token, it.value.lowercase()) }
        if (match == null) return SearchEvidence.Text(source.take(120), emptyList())
        val start = (match.range.first - 30).coerceAtLeast(0)
        val end = (match.range.last + 31).coerceAtMost(source.length)
        val highlightStart = match.range.first - start
        val highlightEnd = match.range.last - start + 1
        return SearchEvidence.Text(
            source.substring(start, end),
            listOf(highlightStart until highlightEnd),
        )
    }

    /** One-shot evaluation for live collections: literal + filter + semantic, de-duplicated. */
    suspend fun evaluateIds(query: SearchQuery): List<Long> {
        if (query.isEmpty && query.scope == SearchScope()) return emptyList()
        val plan = plan(query)
        val out = LinkedHashSet<Long>()
        textHits(plan).forEach { out += it.mediaId.value }
        objectHits(plan).forEach { out += it.mediaId.value }
        if (plan.filterOnly || query.isEmpty)
            filterHits(plan, LIVE_LIMIT).forEach { out += it.mediaId.value }
        semanticHits(plan, coarse = false).first.forEach { out += it.mediaId.value }
        return out.toList()
    }

    /** Scope as a bitmap for the vector scan, or null when the scope has no filters. */
    private suspend fun allowedSet(plan: SearchPlan): BitSet? =
        withContext(io) {
            val filter = ScopeSql.build(plan.scope, "m")
            if (!ScopeSql.hasFilters(plan.scope)) return@withContext null
            val sql =
                "SELECT m.id FROM media m WHERE m.accessible = 1 AND m.hidden = 0${filter.sql}"
            val ids =
                dao.ids(
                    RoomRawQuery(sql) { st ->
                        filter.args.forEachIndexed { i, a -> st.bindLong(i + 1, a) }
                    }
                )
            BitSet().apply { for (id in ids) if (id <= Int.MAX_VALUE) set(id.toInt()) }
        }

    /** moreLike/lessLike: Rocchio-style shift of the query vector, renormalized (experimental). */
    private suspend fun refine(
        q: FloatArray,
        more: List<MediaId>,
        less: List<MediaId>,
    ): FloatArray {
        if (more.isEmpty() && less.isEmpty()) return q
        val out = q.copyOf()
        for (m in more) index.vectorOf(m.value)?.let { v ->
            for (d in out.indices) out[d] += 0.5f * v[d] / more.size
        }
        for (m in less) index.vectorOf(m.value)?.let { v ->
            for (d in out.indices) out[d] -= 0.35f * v[d] / less.size
        }
        return FlatVectorIndex.normalized(out)
    }

    private suspend fun cells(ids: List<Long>): Map<Long, HitCellRow> =
        withContext(io) {
            val out = HashMap<Long, HitCellRow>(ids.size * 2)
            for (chunk in ids.bindChunks()) for (c in dao.cells(chunk)) out[c.id] = c
            out
        }

    private fun scopeEvidence(plan: SearchPlan): SearchEvidence =
        when {
            plan.scope.ai != null -> SearchEvidence.Metadata("AI information", plan.scope.ai!!.name)
            plan.scope.favoritesOnly -> SearchEvidence.Metadata("Favorites", "Favorite")
            plan.scope.hasText -> SearchEvidence.Metadata("Document", "Looks like a document")
            else -> SearchEvidence.Metadata("Filter", "Matches filters")
        }

    private fun TextHitRow.toHit(score: Float, plan: SearchPlan): SearchHit {
        val place = place
        val evidence = ArrayList<SearchEvidence>(2)
        val terms = plan.semanticText.orEmpty().lowercase().split(' ').filter { it.isNotBlank() }
        val inName = terms.any { displayName.lowercase().contains(it) }
        val inFolder = terms.any { relativePath.orEmpty().lowercase().contains(it) }
        val inPlace = place != null && terms.any { place.lowercase().contains(it) }
        when {
            inName -> evidence += SearchEvidence.Metadata("File name", displayName)
            inFolder ->
                evidence += SearchEvidence.Metadata("Folder", relativePath.orEmpty().trimEnd('/'))
            inPlace -> evidence += SearchEvidence.Place(place!!)
            else -> evidence += snippetEvidence(snippet)
        }
        evidence += plan.impliedEvidence
        return SearchHit(
            mediaId = MediaId(id),
            uri = uri,
            kind = if (kind == 1) MediaKind.Video else MediaKind.Image,
            revision = revision,
            orientationDegrees = orientationDegrees,
            durationMillis = durationMillis ?: 0L,
            score = score,
            evidence = evidence,
        )
    }

    private fun HitCellRow.toHit(score: Float, evidence: List<SearchEvidence>) =
        SearchHit(
            mediaId = MediaId(id),
            uri = uri,
            kind = if (kind == 1) MediaKind.Video else MediaKind.Image,
            revision = revision,
            orientationDegrees = orientationDegrees,
            durationMillis = durationMillis ?: 0L,
            score = score,
            evidence = evidence,
        )

    companion object {
        const val SUPERSEDE = "search.query"
        private const val TEXT_LIMIT = 300
        private const val FILTER_LIMIT = 2_000
        private const val SEMANTIC_LIMIT = 200
        private const val OBJECT_LIMIT = 200
        private const val LIVE_LIMIT = 10_000

        /** Per-source lexical rows before fusion; enough for a deep first page, not a full scan. */
        private const val LEXICAL_LIMIT = 300

        /** Fuzzy only when exact/prefix found little; avoids a LIKE scan on every common word. */
        private const val FUZZY_EXACT_BELOW = 5
        private const val MIN_FUZZY_TOKEN = 5
        private const val MAX_FUZZY_TOKENS = 3
        private const val MAX_QUERY_TOKENS = 8
        private const val FUZZY_SCAN_LIMIT = 200
        private const val MAX_FUZZY_CACHE = 32
        private const val MAX_COLLECTIONS = 3
        private const val COLLECTION_MEMBERS = 50
        private const val DOCUMENT_SOURCE_LIMIT = 50

        private val DOCUMENT_LABEL_WORDS =
            setOf(
                "document",
                "documents",
                "scan",
                "scans",
                "receipt",
                "receipts",
                "paper",
                "papers",
                "certificate",
                "certificates",
                "invoice",
                "invoices",
                "form",
                "forms",
            )

        private val WORD = Regex("[\\p{L}\\p{N}]+")
        private val DIACRITICS = Regex("\\p{M}+")
        private val GENERIC_PATH_TOKENS =
            setOf(
                "dcim",
                "camera",
                "pictures",
                "picture",
                "internal",
                "storage",
                "sdcard",
                "android",
                "media",
                "whatsapp",
                "images",
                "image",
                "video",
                "videos",
                "download",
                "downloads",
                "documents",
                "document",
                "scan",
                "scans",
                "export",
                "exports",
            )

        /** Final-phase hard cap; exact results stay on screen and the state says why. */
        private const val SEMANTIC_DEADLINE_MS = 2_500L

        /**
         * How long a query waits behind an encoder load that is already running. Long enough for a
         * focus-started CPU load to land (~1.7 s cold), short enough that the status line turns to
         * "preparing" instead of freezing the final phase.
         */
        private const val PREPARE_WAIT_MS = 1_800L
        private const val PREPARATION_COMPLETION_WAIT_MS = 60_000L
        private const val PREPARE_POLL_MS = 50L

        /** Bounded LRU of normalized query text to unit vector; a repeat never re-encodes. */
        private const val MAX_QUERY_VECTORS = 64

        /** Full-phrase candidates the attribute reranker can consider (bounded, resident only). */
        private const val HYBRID_CANDIDATES = 600
        private const val MAX_OBJECT_LABEL_CHARS = 64

        /**
         * Label candidates for a query. COCO labels are singular (`dog`, `hot dog`), so a plain
         * prefix/singular fallback covers "dogs" without matching unrelated labels. Multi-word
         * labels must be typed whole; "dog" must not pull in "hot dog" photos.
         */
        fun objectLabelCandidates(text: String): List<String> {
            val q = text.trim().lowercase(Locale.ROOT).replace(WHITESPACE, " ")
            if (q.isEmpty() || q.length > MAX_OBJECT_LABEL_CHARS) return emptyList()
            val out = ArrayList<String>(3)
            out += q
            if (q.length > 3 && q.endsWith("s") && !q.endsWith("ss")) out += q.dropLast(1)
            // Keep whole labels: plural normalization must never turn "hot dogs" into "dog".
            // Sibilants take -es, while labels such as "ties" retain the ordinary -s fallback.
            if (
                q.endsWith("ches") ||
                    q.endsWith("shes") ||
                    q.endsWith("sses") ||
                    q.endsWith("xes") ||
                    q.endsWith("zes") ||
                    q == "buses"
            )
                out += q.dropLast(2)
            return out.distinct()
        }

        private val WHITESPACE = Regex("\\s+")

        /** Uncalibrated floor for unit vectors; tune with the eval set (IMPLEMENTATION_NOTES). */
        private const val MIN_SCORE = 0.08f

        /**
         * The visible list stops at the same boundary the evidence calls [MatchStrength.Strong].
         * Measured on the owner's 627-vector index: at 0.92 the "dog" query keeps 2 of 627 and
         * "black tshirt" 62 of 627, instead of always padding to the 200-hit cap.
         */
        internal const val STRONG_FLOOR_RATIO = 0.92f

        /** Score floor for a semantic hit list whose best score is [top]. */
        internal fun semanticFloor(top: Float): Float = maxOf(MIN_SCORE, top * STRONG_FLOOR_RATIO)

        private val AI_PHRASES =
            setOf("ai", "ai images", "ai photos", "ai generated", "ai-generated", "made with ai")

        /** Each word becomes a quoted prefix term, AND-ed: `"sunset"* "goa"*`. */
        fun ftsExpression(text: String): String? {
            val words = text.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) return null
            return words.joinToString(" ") { "\"" + it.replace("\"", "") + "\"*" }
        }

        fun strength(score: Float, top: Float): MatchStrength =
            when {
                score >= top * 0.92f -> MatchStrength.Strong
                score >= top * 0.78f -> MatchStrength.Good
                else -> MatchStrength.Weak
            }

        /** Evidence from an FTS snippet with \u0001/\u0002 around matched terms. */
        fun snippetEvidence(snippet: String?): SearchEvidence {
            val s = snippet.orEmpty()
            val text = StringBuilder(s.length)
            val ranges = ArrayList<IntRange>(2)
            var start = -1
            for (ch in s) {
                when (ch) {
                    '\u0001' -> start = text.length
                    '\u0002' -> {
                        if (start >= 0 && text.length > start) ranges += start until text.length
                        start = -1
                    }
                    else -> text.append(ch)
                }
            }
            return SearchEvidence.Text(text.toString(), ranges)
        }
    }
}

/** Scope filters as SQL fragments over a media alias; every argument is a long. */
internal object ScopeSql {
    class Fragment(val sql: String, val args: List<Long>)

    fun build(scope: SearchScope, m: String, includeTextScope: Boolean = true): Fragment {
        val sql = StringBuilder()
        val args = ArrayList<Long>()
        // The AI scope is not a user filter: every source list, document lookup, person filter and
        // vector bitmap uses it, so a folder turned off cannot leak back through another path.
        sql.append(" AND ").append(IndexScope.media(m))
        scope.time?.let { t ->
            t.fromMillis?.let {
                sql.append(" AND $m.sort_taken >= ?")
                args += it
            }
            t.toMillis?.let {
                sql.append(" AND $m.sort_taken <= ?")
                args += it
            }
        }
        if (scope.sources.isNotEmpty())
            inList(sql, args, "$m.source_id", scope.sources.map { it.value })
        if (scope.folders.isNotEmpty())
            inList(sql, args, "$m.folder_id", scope.folders.map { it.value })
        if (scope.kinds.isNotEmpty() && scope.kinds.size < MediaKind.entries.size) {
            inList(sql, args, "$m.kind", scope.kinds.map { if (it == MediaKind.Video) 1L else 0L })
        }
        if (scope.hasText && includeTextScope) {
            // Documents are semantic labels from the image embedding, not "any photo with OCR".
            sql.append(
                " AND $m.id IN (SELECT d.media_id FROM media_documents d" +
                    " WHERE d.revision = $m.revision)"
            )
        }
        if (scope.favoritesOnly) sql.append(" AND $m.id IN (SELECT media_id FROM favorites)")
        if (scope.people.isNotEmpty()) {
            // Every chosen person must be in the photo.
            for (p in scope.people) {
                sql.append(
                    " AND $m.id IN (SELECT media_id FROM faces WHERE person_id = ? AND assignment IN (1, 2, 3))"
                )
                args += p.value
            }
        }
        scope.ai?.let { filter ->
            val states = aiStates(filter, scope.includeAiEstimates).map { it.ordinal.toLong() }
            sql.append(" AND ($m.id IN (SELECT media_id FROM ai_provenance WHERE state IN (")
            sql.append(states.joinToString(",") { "?" }).append("))")
            args += states
            if (AiInfoState.AI_LUMA in aiStates(filter, scope.includeAiEstimates)) {
                sql.append(
                    " OR $m.id IN (SELECT media_id FROM generated_renders WHERE media_id IS NOT NULL)"
                )
            }
            sql.append(")")
        }
        return Fragment(sql.toString(), args)
    }

    /**
     * True when the caller asked for a real scope filter. The AI index scope is not one: the vector
     * index's own visibility bitmap already excludes out-of-scope media, so paying a full-library
     * BitSet build for every unfiltered semantic query would be waste.
     */
    fun hasFilters(scope: SearchScope, includeTextScope: Boolean = true): Boolean =
        scope.time != null ||
            scope.sources.isNotEmpty() ||
            scope.folders.isNotEmpty() ||
            scope.kinds.isNotEmpty() ||
            scope.favoritesOnly ||
            scope.people.isNotEmpty() ||
            scope.ai != null ||
            (scope.hasText && includeTextScope)

    private fun inList(
        sql: StringBuilder,
        args: MutableList<Long>,
        column: String,
        values: List<Long>,
    ) {
        sql.append(" AND $column IN (").append(values.joinToString(",") { "?" }).append(")")
        args += values
    }

    fun aiStates(filter: AiFilter, estimates: Boolean): Set<AiInfoState> {
        val base =
            when (filter) {
                AiFilter.MadeWithAi ->
                    setOf(
                        AiInfoState.AI_LUMA,
                        AiInfoState.AI_VERIFIED,
                        AiInfoState.AI_TAGGED,
                        AiInfoState.AI_WATERMARK_USER,
                    )
                AiFilter.EditedWithAi -> setOf(AiInfoState.AI_EDITED)
                AiFilter.HasContentCredentials ->
                    setOf(
                        AiInfoState.AI_VERIFIED,
                        AiInfoState.AI_EDITED,
                        AiInfoState.CAMERA_CREDENTIALED,
                        AiInfoState.SIGNED_UNTRUSTED,
                    )
                AiFilter.AnyAi -> AiInfoState.entries.filter { it.matchesAiFilter }.toSet()
            }
        return if (estimates && filter != AiFilter.HasContentCredentials)
            base + AiInfoState.LIKELY_AI_CLASSIFIER
        else base
    }
}

/** "August 2026", "aug 2026", "2026", "24 aug 2026": a time range in the device zone. */
internal object DatePhrases {
    private val months =
        listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    fun parse(text: String, zone: ZoneId = ZoneId.systemDefault()): TimeRange? {
        val words = text.lowercase().replace(",", " ").split(' ').filter { it.isNotBlank() }
        if (words.isEmpty() || words.size > 3) return null
        var year: Int? = null
        var month: Int? = null
        var day: Int? = null
        for (w in words) {
            val n = w.toIntOrNull()
            when {
                n != null && n in 1900..2100 && year == null -> year = n
                n != null && n in 1..31 && day == null -> day = n
                n == null && w.length >= 3 && months.indexOf(w.take(3)) >= 0 && month == null -> {
                    val full = MONTH_NAMES[months.indexOf(w.take(3))]
                    if (!full.startsWith(w)) return null
                    month = months.indexOf(w.take(3)) + 1
                }
                else -> return null
            }
        }
        val y = year ?: return null
        return try {
            val (from, to) =
                when {
                    month == null -> LocalDate.of(y, 1, 1) to LocalDate.of(y + 1, 1, 1)
                    day == null -> LocalDate.of(y, month, 1).let { it to it.plusMonths(1) }
                    else -> LocalDate.of(y, month, day).let { it to it.plusDays(1) }
                }
            TimeRange(
                from.atStartOfDay(zone).toInstant().toEpochMilli(),
                to.atStartOfDay(zone).toInstant().toEpochMilli() - 1,
            )
        } catch (_: java.time.DateTimeException) {
            null
        }
    }

    private val MONTH_NAMES =
        listOf(
            "january",
            "february",
            "march",
            "april",
            "may",
            "june",
            "july",
            "august",
            "september",
            "october",
            "november",
            "december",
        )
}
