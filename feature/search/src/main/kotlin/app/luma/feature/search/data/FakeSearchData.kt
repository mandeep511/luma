package app.luma.feature.search.data

import app.luma.core.common.Outcome
import app.luma.core.data.api.SearchRepository
import app.luma.core.model.AiFilter
import app.luma.core.model.AiInfoState
import app.luma.core.model.MatchStrength
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.PersonId
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchPhase
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchResult
import app.luma.core.model.SearchScope
import app.luma.core.model.SearchSuggestion
import app.luma.core.model.SearchUnavailable
import app.luma.core.model.SuggestionKind
import app.luma.core.model.TimeRange
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn

/** One synthetic library item: enough metadata to exercise every evidence kind. */
internal data class SampleItem(
    val id: Long,
    val kind: MediaKind,
    val takenMillis: Long,
    val tags: List<String>,
    val people: List<Long>,
    val place: String?,
    val ocr: String?,
    val favorite: Boolean,
    val ai: AiInfoState,
    val durationMillis: Long,
)

/**
 * A deterministic synthetic library (people Asha/Rohan/Meera, a Goa trip in August 2026, documents
 * and screenshots). Shared by the fakes, previews and tests.
 */
internal object SampleLibrary {
    const val ASHA = 1L
    const val ROHAN = 2L
    const val MEERA = 3L

    val names: Map<Long, String> = mapOf(ASHA to "Asha", ROHAN to "Rohan", MEERA to "Meera")

    /** 1 Aug 2026 00:00 UTC. */
    const val AUG_2026 = 1_785_542_400_000L
    /** 31 Aug 2026 23:59:59.999 UTC. */
    const val AUG_2026_END = AUG_2026 + 31L * 86_400_000L - 1
    private const val DAY = 86_400_000L

    private val scenes =
        listOf(
            listOf("beach", "sunset", "sea", "white", "shirt"),
            listOf("beach", "palm", "shack", "evening", "lights"),
            listOf("food", "dinner", "coconut", "table"),
            listOf("city", "night", "street", "lights"),
            listOf("mountain", "forest", "hike", "green"),
            listOf("dog", "park", "grass"),
            listOf("document", "passport", "id"),
            listOf("receipt", "invoice", "paper"),
            listOf("screenshot", "phone", "chat"),
            listOf("boat", "harbour", "blue", "sea"),
            listOf("portrait", "smile", "white", "shirt"),
            listOf("cake", "party", "candles"),
        )
    private val places = listOf("Goa", "Mumbai", "Pune", null)

    val items: List<SampleItem> = buildList {
        for (i in 0 until 240) {
            val scene = scenes[(i * 7) % scenes.size]
            val people =
                when {
                    "document" in scene || "receipt" in scene || "screenshot" in scene ->
                        emptyList()
                    i % 3 == 0 -> listOf(ASHA)
                    i % 5 == 0 -> listOf(ASHA, ROHAN)
                    i % 7 == 0 -> listOf(MEERA)
                    else -> emptyList()
                }
            val ocr =
                when {
                    "receipt" in scene -> "TOTAL 1,240.00 INR  Café Mondego"
                    "document" in scene -> "REPUBLIC OF INDIA  PASSPORT"
                    "screenshot" in scene -> "Boarding at 18:40 · Gate 12"
                    else -> null
                }
            add(
                SampleItem(
                    id = 10_000L + i,
                    kind = if (i % 11 == 4) MediaKind.Video else MediaKind.Image,
                    takenMillis = AUG_2026 + 20 * DAY - i * (DAY / 3),
                    tags = scene,
                    people = people,
                    place =
                        if (scene.contains("beach") || scene.contains("boat")) "Goa"
                        else places[i % places.size],
                    ocr = ocr,
                    favorite = i % 9 == 0,
                    ai = if (i % 37 == 5) AiInfoState.AI_TAGGED else AiInfoState.NO_SIGNALS,
                    durationMillis = if (i % 11 == 4) 12_000L + i * 100L else 0L,
                )
            )
        }
    }

    fun uri(id: Long): String = "content://media/external/images/media/$id"

    fun item(id: Long): SampleItem? = items.firstOrNull { it.id == id }
}

/** Timing of the fake stream; [Instant] for screenshot tests. */
internal class FakeTiming(val coarseMillis: Long, val refineMillis: Long, val finalMillis: Long) {
    companion object {
        /** Mirrors the motion.md §g timeline: coarse ~220ms, refined ~900ms. */
        val Realistic = FakeTiming(220, 680, 260)
        val Instant = FakeTiming(0, 0, 0)
    }
}

/**
 * In-memory [SearchRepository] over [SampleLibrary]: exact tag/OCR/place matches first (Coarse),
 * then a re-ranked list that also brings in partial matches (Refined), then Final. Obeys the
 * streaming contract: complete snapshots, at most ~4 Hz, cold, cancellable (cancelling the
 * collector stops the work at the next delay).
 */
internal class FakeSearchRepository(
    private val cpu: CoroutineContext = EmptyCoroutineContext,
    private val timing: FakeTiming = FakeTiming.Realistic,
    initialCoverage: SearchCoverage = SearchCoverage(240, 182, 240, 200),
    var unavailable: SearchUnavailable? = null,
) : SearchRepository {
    val coverage = MutableStateFlow(initialCoverage)
    private val recent = MutableStateFlow<List<SearchQuery>>(emptyList())

    /** Number of search flows currently being collected (supersession tests). */
    @Volatile
    var activeSearches: Int = 0
        private set

    /** Every query the repository was asked to run, in order. */
    val started: MutableList<SearchQuery> = java.util.Collections.synchronizedList(ArrayList())

    override fun search(query: SearchQuery): Flow<SearchResult> = flow {
        started += query
        activeSearches++
        try {
            val cov = coverage.value
            // Scope-only queries are metadata searches (see SearchController.isBlank).
            if (query.isEmpty && query.scope == SearchScope()) {
                emit(SearchResult(query, SearchPhase.Final, emptyList(), cov, false, null))
                return@flow
            }
            val partial = cov.visualIndexed < cov.total
            if (timing.coarseMillis > 0) delay(timing.coarseMillis)
            emit(result(query, SearchPhase.Coarse, rank(query, exactOnly = true), partial))
            if (timing.refineMillis > 0) delay(timing.refineMillis)
            val refined = rank(query, exactOnly = false)
            emit(result(query, SearchPhase.Refined, refined, partial))
            if (timing.finalMillis > 0) delay(timing.finalMillis)
            emit(result(query, SearchPhase.Final, refined, partial))
        } finally {
            activeSearches--
        }
    }
        .flowOn(cpu)

    private fun result(
        query: SearchQuery,
        phase: SearchPhase,
        hits: List<SearchHit>,
        partial: Boolean,
    ) = SearchResult(query, phase, hits, coverage.value, partial, unavailable)

    private fun rank(query: SearchQuery, exactOnly: Boolean): List<SearchHit> {
        val terms =
            query.text?.lowercase()?.split(' ')?.filter { it.length > 1 && it !in STOP }.orEmpty()
        val source = query.image?.let { SampleLibrary.item(it.mediaId.value) }
        val less = query.lessLike.map { it.value }.toSet()
        val more = query.moreLike.mapNotNull { SampleLibrary.item(it.value) }
        val scored = ArrayList<Pair<SampleItem, Float>>()
        for (item in SampleLibrary.items) {
            if (!inScope(item, query.scope)) continue
            if (item.id in less) continue
            if (source != null && item.id == source.id) continue
            var score = 0f
            var exact = 0
            for (t in terms) {
                val name = SampleLibrary.names.entries.firstOrNull { it.value.lowercase() == t }
                when {
                    name != null && name.key in item.people -> exact++
                    item.tags.any { it == t } -> exact++
                    item.place?.lowercase() == t -> exact++
                    item.ocr?.lowercase()?.contains(t) == true -> exact++
                    !exactOnly && item.tags.any { it.startsWith(t.take(3)) } -> score += 0.3f
                }
            }
            score += exact
            if (source != null) score += item.tags.count { it in source.tags } * 0.5f
            for (m in more) score += item.tags.count { it in m.tags } * 0.25f
            if (terms.isEmpty() && source == null) score += 0.5f // scope-only query
            val needed = if (exactOnly) terms.size.coerceAtLeast(1).toFloat() else 0.6f
            if (terms.isNotEmpty() && score < needed) continue
            if (terms.isEmpty() && source != null && score < 1f) continue
            if (score <= 0f) continue
            scored += item to score + (item.id % 13) / 100f
        }
        scored.sortByDescending { it.second }
        val limit = if (exactOnly) 24 else 120
        return scored.take(limit).map { (item, score) -> hit(item, score, terms) }
    }

    private fun inScope(item: SampleItem, scope: SearchScope): Boolean {
        if (scope.people.isNotEmpty() && !scope.people.all { it.value in item.people }) return false
        val from = scope.time?.fromMillis
        val to = scope.time?.toMillis
        if (from != null && item.takenMillis < from) return false
        if (to != null && item.takenMillis > to) return false
        if (scope.kinds.isNotEmpty() && item.kind !in scope.kinds) return false
        if (scope.favoritesOnly && !item.favorite) return false
        if (scope.hasText && item.ocr.orEmpty().length < SearchScope.MinimumDocumentText)
            return false
        when (scope.ai) {
            null -> Unit
            AiFilter.MadeWithAi -> if (item.ai != AiInfoState.AI_VERIFIED) return false
            AiFilter.EditedWithAi -> if (item.ai != AiInfoState.AI_EDITED) return false
            AiFilter.HasContentCredentials ->
                if (
                    item.ai != AiInfoState.AI_VERIFIED && item.ai != AiInfoState.CAMERA_CREDENTIALED
                )
                    return false
            AiFilter.AnyAi ->
                if (
                    !item.ai.matchesAiFilter &&
                        !(scope.includeAiEstimates && item.ai == AiInfoState.LIKELY_AI_CLASSIFIER)
                )
                    return false
        }
        return true
    }

    private fun hit(item: SampleItem, score: Float, terms: List<String>): SearchHit {
        val evidence = ArrayList<SearchEvidence>(4)
        val strength =
            when {
                score >= 2.5f -> MatchStrength.Strong
                score >= 1f -> MatchStrength.Good
                else -> MatchStrength.Weak
            }
        evidence += SearchEvidence.Visual(strength)
        for (p in item.people) {
            val name = SampleLibrary.names[p]?.lowercase()
            if (name != null && name in terms) evidence += SearchEvidence.Person(PersonId(p), null)
        }
        val ocr = item.ocr
        if (ocr != null) {
            val lower = ocr.lowercase()
            val ranges = terms.mapNotNull { t ->
                val at = lower.indexOf(t)
                if (at < 0) null else at until at + t.length
            }
            if (ranges.isNotEmpty()) evidence += SearchEvidence.Text(ocr, ranges)
        }
        val place = item.place
        if (place != null && place.lowercase() in terms) evidence += SearchEvidence.Place(place)
        item.tags.firstOrNull { it in terms }?.let { evidence += SearchEvidence.Thing(it, null) }
        return SearchHit(
            mediaId = MediaId(item.id),
            uri = SampleLibrary.uri(item.id),
            kind = item.kind,
            revision = 1L,
            orientationDegrees = 0,
            durationMillis = item.durationMillis,
            score = score,
            evidence = evidence,
        )
    }

    override fun suggestions(prefix: String): Flow<List<SearchSuggestion>> {
        val p = prefix.trim()
        if (p.isEmpty()) return flowOf(emptyList())
        val last = p.substringAfterLast(' ').lowercase()
        val head = p.substringBeforeLast(' ', missingDelimiterValue = "").trim().ifEmpty { null }
        if (last.length < 2) return flowOf(emptyList())
        val out = ArrayList<SearchSuggestion>(5)
        for ((id, name) in SampleLibrary.names) {
            if (name.lowercase().startsWith(last))
                out +=
                    SearchSuggestion(
                        SuggestionKind.Person,
                        name,
                        SearchQuery(text = head, scope = SearchScope(people = setOf(PersonId(id)))),
                        id = "person:$id",
                    )
        }
        if ("goa".startsWith(last))
            out +=
                SearchSuggestion(
                    SuggestionKind.Place,
                    "Goa",
                    SearchQuery(text = join(head, "Goa")),
                    id = "place:goa",
                )
        if ("august".startsWith(last) || "aug".startsWith(last))
            out +=
                SearchSuggestion(
                    SuggestionKind.Date,
                    "Aug 2026",
                    SearchQuery(
                        text = head,
                        scope =
                            SearchScope(
                                time = TimeRange(SampleLibrary.AUG_2026, SampleLibrary.AUG_2026_END)
                            ),
                    ),
                    id = "date:aug 2026",
                )
        for (t in THINGS) {
            if (!t.startsWith(last) || t == last) continue
            val label = t.replaceFirstChar { it.uppercase() }
            out +=
                SearchSuggestion(
                    SuggestionKind.Thing,
                    label,
                    SearchQuery(text = join(head, t)),
                    id = "thing:$t",
                )
        }
        return flowOf(out.take(5)).flowOn(cpu)
    }

    private fun join(head: String?, word: String): String =
        if (head == null) word else "$head $word"

    override fun observeCoverage(): Flow<SearchCoverage> = coverage

    override fun observeRecent(): Flow<List<SearchQuery>> = recent

    override suspend fun recordRecent(query: SearchQuery): Outcome<Unit> {
        if (!query.isEmpty)
            recent.value = (listOf(query) + recent.value.filter { it != query }).take(8)
        return Outcome.Success(Unit)
    }

    override suspend fun clearRecent(): Outcome<Unit> {
        recent.value = emptyList()
        return Outcome.Success(Unit)
    }

    override fun prewarm() = Unit

    private companion object {
        val STOP = setOf("in", "a", "an", "the", "at", "on", "of", "with", "and", "my")
        val THINGS =
            listOf(
                "beach",
                "sunset",
                "food",
                "document",
                "receipt",
                "screenshot",
                "mountain",
                "boat",
                "party",
            )
    }
}

/** People for chips and Explore's preview, from [SampleLibrary]. */
internal class FakeSearchPeopleDirectory : SearchPeopleDirectory {
    private val people =
        SampleLibrary.names.map { (id, name) ->
            val photos = SampleLibrary.items.filter { id in it.people }
            PersonLabel(
                PersonId(id),
                name,
                photos.size,
                photos.firstOrNull()?.let { MediaId(it.id) },
            )
        }

    override fun observePeople(): Flow<List<PersonLabel>> = flowOf(people)
}
