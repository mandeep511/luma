package app.luma.core.data.search

import android.util.Log
import androidx.room3.RoomRawQuery
import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.data.ml.Embedding
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.util.bindChunks
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.HitCellRow
import app.luma.core.database.dao.TextHitRow
import app.luma.core.model.AiFilter
import app.luma.core.model.AiInfoState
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
import java.time.LocalDate
import java.time.ZoneId
import java.util.BitSet
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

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
    @ApplicationScope scope: CoroutineScope,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
) {
    private val dao = db.searchDao()
    private val objects = db.objectDao()
    private val stamp = AtomicLong()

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

    /** Filter-only results (date, person, AI, favorites, kinds...), newest first. */
    suspend fun filterHits(plan: SearchPlan, limit: Int = FILTER_LIMIT): List<SearchHit> =
        withContext(io) {
            val filter = ScopeSql.build(plan.scope, "m")
            if (filter.sql.isEmpty()) return@withContext emptyList()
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
        // A text query must never hold the result surface hostage to a busy embedding runtime.
        // Exact/OCR/metadata hits are already on screen from the coarse phase; the final phase
        // either lands inside the deadline or says honestly that visual refinement was skipped.
        if (coarse) return semanticHitsBody(plan, coarse = true, limit = limit)
        return try {
            withTimeout(SEMANTIC_DEADLINE_MS) {
                semanticHitsBody(plan, coarse = false, limit = limit)
            }
        } catch (e: TimeoutCancellationException) {
            Log.i(
                "LumaSearch",
                "semantic deadline ${SEMANTIC_DEADLINE_MS}ms reached; exact results kept",
            )
            emptyList<SearchHit>() to SearchUnavailable.RuntimeBusy
        }
    }

    private suspend fun semanticHitsBody(
        plan: SearchPlan,
        coarse: Boolean,
        limit: Int,
    ): Pair<List<SearchHit>, SearchUnavailable?> {
        val query = plan.query
        val vector: FloatArray =
            when {
                query.image != null && query.image!!.region == null ->
                    index.vectorOf(query.image!!.mediaId.value)
                        ?: return emptyList<SearchHit>() to SearchUnavailable.IndexNotStarted
                query.image != null ->
                    when (
                        val e =
                            ml.embedRegion(query.image!!.mediaId, query.image!!.region, SUPERSEDE)
                    ) {
                        is Embedding.Ok -> e.vector
                        is Embedding.Unavailable -> return emptyList<SearchHit>() to e.reason
                    }
                plan.semanticText != null ->
                    when (val e = ml.embedText(plan.semanticText, SUPERSEDE)) {
                        is Embedding.Ok -> e.vector
                        is Embedding.Unavailable -> return emptyList<SearchHit>() to e.reason
                    }
                else -> return emptyList<SearchHit>() to null
            }
        if (index.size == 0 && !index.refresh())
            return emptyList<SearchHit>() to SearchUnavailable.IndexNotStarted
        val q = refine(FlatVectorIndex.normalized(vector), query.moreLike, query.lessLike)
        val allowed = allowedSet(plan)
        val exclude = query.image?.mediaId?.value
        // A colour+garment query needs a wider candidate set than the visible list so the
        // independent attribute bands can see enough of the corpus. Still bounded; the exact
        // cosine scan is over resident vectors only.
        val attributes =
            if (coarse) null else plan.semanticText?.let(SearchAttributes::parse)
        val wanted = if (attributes != null) maxOf(limit + 1, HYBRID_CANDIDATES) else limit + 1
        val scored =
            index.search(q, allowed, wanted, coarse).filter { it.mediaId != exclude }.take(wanted)
        if (scored.isEmpty())
            return emptyList<SearchHit>() to
                (if (index.size == 0) SearchUnavailable.IndexNotStarted else null)
        if (attributes != null) return attributeHits(attributes, q, scored, limit)
        val cells = cells(scored.take(limit).map { it.mediaId })
        val top = scored.first().score.coerceAtLeast(1e-3f)
        // A fixed floor cannot work in this space: the owner's 627-vector index has a median
        // pairwise cosine of 0.64, so an absolute 0.08 kept all 200 hits for every query,
        // including "dog" and "sunset". The list ended in a noise tail that looked random while
        // scrolling. Keep the Strong band relative to the query's own best score instead.
        val floor = semanticFloor(top)
        val hits = scored.take(limit).mapNotNull { s ->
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
    ): Pair<List<SearchHit>, SearchUnavailable?> {
        val colour =
            when (val e = ml.embedText(attributes.colour, SUPERSEDE)) {
                is Embedding.Ok -> e.vector
                is Embedding.Unavailable -> return emptyList<SearchHit>() to e.reason
            }
        val item =
            when (val e = ml.embedText(attributes.item, SUPERSEDE)) {
                is Embedding.Ok -> e.vector
                is Embedding.Unavailable -> return emptyList<SearchHit>() to e.reason
            }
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
            if (filter.sql.isEmpty()) return@withContext null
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

        /** Final-phase hard cap; exact results stay on screen and the state says why. */
        private const val SEMANTIC_DEADLINE_MS = 2_500L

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
            val out = ArrayList<String>(2)
            out += q
            if (q.length > 3 && q.endsWith("s") && !q.endsWith("ss")) out += q.dropLast(1)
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
