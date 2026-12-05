package app.luma.feature.search.state

import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import app.luma.core.data.api.SearchRepository
import app.luma.core.model.AiFilter
import app.luma.core.model.ImageQuery
import app.luma.core.model.IndexSpace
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
import app.luma.feature.search.data.PersonLabel
import app.luma.feature.search.data.SearchPeopleDirectory
import kotlin.coroutines.CoroutineContext
import kotlinx.collections.immutable.PersistentSet
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** How Search was opened. */
@Immutable
sealed interface SearchEntry {
    /** From the dock's AI Search circle: empty, field focused. */
    data object Blank : SearchEntry

    /** A preset text query (a Things label, "Try it" from the ready pill, a saved search). */
    data class Text(val text: String) : SearchEntry

    /**
     * A preset scope with no text, e.g. Explore's Documents (`SearchScope(hasText = true)`): the
     * results are real catalog facts, not a query string that happens to spell "Documents".
     */
    data class Scope(val scope: SearchScope) : SearchEntry

    /** Find similar: an example image (or a region of it) from the viewer. */
    data class Similar(val image: ImageQuery) : SearchEntry
}

/** The one coarse fact the screen layout switches on; everything finer is read in leaves. */
enum class SearchMode {
    /** Nothing to search yet: recent, try and suggestions. */
    Idle,
    /** A query is running and nothing has arrived yet. */
    Searching,
    Results,
    /** Complete index, nothing above the relevance floor: reformulations and Closest. */
    NoResults,
    /**
     * Nothing yet, but the visual index is partial or unavailable: never claims "no such photo".
     */
    NotReady,

    /**
     * The query found person matches and the user hid them. A named state, not "no results": the
     * people are still there and one tap brings them back.
     */
    PeopleHidden,
}

/**
 * Search state and its streaming pipeline, separate from the ViewModel so tests can drive it with
 * fakes and a test scope. All writes happen on [coroutineScope]'s (main) dispatcher; the repository
 * does its work upstream, and the only CPU work here (the touched merge) runs on [cpu].
 *
 * Supersession, without a debounce: every edit replaces the value of one `MutableStateFlow`
 * (conflated, distinct), collected with `collectLatest`. A new query cancels the collector of the
 * previous one, which cancels its ML job in the repository, so at most one query owns delivery and
 * a fast typist never queues work. Results of the previous query stay on screen until the new
 * query's first (coarse) snapshot replaces them, so typing never flashes an empty grid.
 *
 * Recomposition: each value is its own snapshot state, read only by the leaf that shows it (the
 * field reads [text], the grid reads [hits], the coverage line reads [coverage], the sparkle reads
 * [running]); the screen itself reads only [mode].
 */
@Stable
class SearchController
internal constructor(
    private val repository: SearchRepository,
    private val people: SearchPeopleDirectory,
    private val coroutineScope: CoroutineScope,
    private val cpu: CoroutineContext,
    private val reformulator: Reformulator,
    private val doctor: app.luma.core.data.search.SearchDoctor =
        app.luma.core.data.search.SearchDoctor.None,
) {
    constructor(
        repository: SearchRepository,
        people: SearchPeopleDirectory,
        coroutineScope: CoroutineScope,
        cpu: CoroutineContext,
        doctor: app.luma.core.data.search.SearchDoctor =
            app.luma.core.data.search.SearchDoctor.None,
    ) : this(repository, people, coroutineScope, cpu, Reformulator(), doctor)

    // Query parts (edited by the field, chips and sheets).
    var text: String by mutableStateOf("")
        private set

    var scope: SearchScope by mutableStateOf(SearchScope())
        private set

    var image: ImageQuery? by mutableStateOf(null)
        private set

    var moreLike: List<MediaId> by mutableStateOf(emptyList())
        private set

    var lessLike: List<MediaId> by mutableStateOf(emptyList())
        private set

    // Streaming results.
    /**
     * Ordered hits on screen after the current face scope; a complete snapshot, keyed by media id
     * in the grid. [rawHits] keeps what the query delivered so hiding people is reversible without
     * re-running anything.
     */
    var hits: List<SearchHit> by mutableStateOf(emptyList())
        private set

    /**
     * "Hide people" for the current query. State, not a global setting: the same query restores the
     * same choice when Back or Recent returns to it.
     */
    var hidePeople: Boolean by mutableStateOf(false)
        private set

    /** Named people in the query, plus faces the delivered results actually matched. */
    var peopleMatches: List<PersonMatch> by mutableStateOf(emptyList())
        private set

    /** True when at least one delivered hit carries face evidence (the face scope is relevant). */
    var hasPersonResults: Boolean by mutableStateOf(false)
        private set

    /** The region editor is open over the current image query. */
    var regionOpen: Boolean by mutableStateOf(false)

    var phase: SearchPhase? by mutableStateOf(null)
        private set

    /** True while a query is running (drives the petals and hairline; never longer than work). */
    var running: Boolean by mutableStateOf(false)
        private set

    /** True while a model-ready/manual recovery re-runs the current query, so the UI can say so. */
    var retrying: Boolean by mutableStateOf(false)
        private set

    var partial: Boolean by mutableStateOf(false)
        private set

    var unavailable: SearchUnavailable? by mutableStateOf(null)
        private set

    /** Live encoder readiness (at most ~2 Hz); drives [unavailableNow] and the one retry. */
    var encoderReady: Boolean by mutableStateOf(false)
        private set

    /**
     * True when the current result set contains at least one semantic (vector) hit. The results
     * footer uses it to state that the list is bounded by what is searchable; it is recomputed once
     * per delivered phase, never in composition.
     */
    var hasVisualResults: Boolean by mutableStateOf(false)
        private set

    /** A refined order is waiting because the results were touched ("Show refined results"). */
    var refinedPending: Boolean by mutableStateOf(false)
        private set

    /**
     * The current result selection, by stable media id. Long press enters the mode; a tap toggles
     * while it is active. The set is independent of the result list so a refinement arriving while
     * the user is selecting cannot silently drop or add a photo; a new query clears it.
     */
    var selection: PersistentSet<Long> by mutableStateOf(persistentSetOf())
        private set

    val selecting: Boolean
        get() = selection.isNotEmpty()

    fun isSelected(id: Long): Boolean = id in selection

    fun setSelected(id: Long, selected: Boolean) {
        selection = if (selected) selection.adding(id) else selection.removing(id)
    }

    fun toggleSelected(id: Long) = setSelected(id, !isSelected(id))

    /** The whole visible result set, not a hidden scope: what the grid actually shows. */
    fun selectAllVisible() {
        selection = hits.mapTo(HashSet()) { it.mediaId.value }.toPersistentSet()
    }

    fun clearSelection() {
        if (selection.isNotEmpty()) selection = persistentSetOf()
    }

    /**
     * Drops ids that just left the catalog from the delivered snapshot, so a trashed photo does not
     * linger in the results until the next query. The query itself is untouched; Undo re-runs it.
     */
    fun removeHits(ids: Set<Long>) {
        if (ids.isEmpty()) return
        fun keep(hit: SearchHit) = hit.mediaId.value !in ids
        primaryShown = primaryShown.filter(::keep)
        rawHits = rawHits.filter(::keep)
        hits = hits.filter(::keep)
        pendingHits = pendingHits?.filter(::keep)
        reformulations = reformulations.mapNotNull { result ->
            val top = result.top.filter(::keep)
            if (top.isEmpty()) null else result.copy(top = top)
        }
        for (id in ids) personQueries.remove(id)
        selection = persistentSetOf()
    }

    /** Bumped when a new query's first snapshot replaces the previous results (scroll to top). */
    var epoch: Int by mutableIntStateOf(0)
        private set

    /** Bumped once per query when an AI result lands (the glint plays once per bump). */
    var glint: Int by mutableIntStateOf(0)
        private set

    // Empty-result help.
    internal var reformulations: List<ReformulationResult> by mutableStateOf(emptyList())
        private set

    /** True once this query's reformulation candidates have all answered (or there were none). */
    var reformulated: Boolean by mutableStateOf(false)
        private set

    // Idle and typing aids.
    var suggestions: List<SearchSuggestion> by mutableStateOf(emptyList())
        private set

    var recent: List<SearchQuery> by mutableStateOf(emptyList())
        private set

    /** Coarse readiness (at most ~1 Hz); read only by the coverage line and sheet. */
    var coverage: SearchCoverage by mutableStateOf(SearchCoverage.Empty)
        private set

    var personNames: Map<PersonId, String> by mutableStateOf(emptyMap())
        private set

    // Surfaces.
    /** The hit whose evidence sheet is open (long press). */
    var evidence: SearchHit? by mutableStateOf(null)
        private set

    var filtersOpen: Boolean by mutableStateOf(false)
    var coverageOpen: Boolean by mutableStateOf(false)

    /** Reformulation or find-similar history: Back restores the previous query first. */
    var canGoBack: Boolean by mutableStateOf(false)
        private set

    /** True when the face scope can change this result set, so the calm toggle is worth showing. */
    val showFaceScope: Boolean by derivedStateOf {
        hasPersonResults || peopleMatches.isNotEmpty()
    }

    val mode: SearchMode by derivedStateOf {
        val blank = text.isBlank() && image == null && scope == SearchScope()
        when {
            blank -> SearchMode.Idle
            hits.isNotEmpty() -> SearchMode.Results
            hidePeople && rawHits.isNotEmpty() && phase == SearchPhase.Final ->
                SearchMode.PeopleHidden
            phase != SearchPhase.Final -> SearchMode.Searching
            partial || unavailableNow != null -> SearchMode.NotReady
            else -> SearchMode.NoResults
        }
    }

    /** Residency alone cannot clear a pending query's admission or inference state. */
    val unavailableNow: SearchUnavailable? by derivedStateOf {
        unavailable
    }

    private val queries = MutableStateFlow(SearchQuery())

    /** Bumped to re-run the current query when a transient blocker (a cold encoder) has cleared. */
    private val reruns = MutableStateFlow(0L)

    /** The query already retried once for a cold encoder, so a flapping load cannot loop. */
    private var retriedFor: SearchQuery? = null
    private val history = ArrayDeque<QueryState>()
    private val localNames = HashMap<PersonId, String>()
    private var directory: List<PersonLabel> = emptyList()
    /** Normalized names, rebuilt only when the people directory changes (not per keystroke). */
    private var nameIndex = PeopleInSearch.NameIndex(emptyList())
    private var directoryNames: Map<PersonId, String> = emptyMap()

    /** The query whose face choice is current, and the choice per query (state, not settings). */
    private var policyQuery: SearchQuery? = null
    private val faceScopeByQuery = HashMap<SearchQuery, Boolean>()

    /** Primary results as delivered (face evidence may still be overlaid). */
    private var rawHits: List<SearchHit> = emptyList()
    private var primaryShown: List<SearchHit> = emptyList()

    /** One person-scoped result list per matched person, applied in order. */
    private val personOverlay = LinkedHashMap<PersonId, List<SearchHit>>()

    /** Extra-only hit -> the query that produced it, so the viewer pages the list the user saw. */
    private val personQueries = HashMap<Long, SearchQuery>()

    /**
     * People visible in the delivered result photos, filled in after the list lands. This is
     * presence, not a matching reason; it makes the people strip (and Hide people) work for image
     * and visual queries, not only for a name or a face-scoped query.
     */
    private var presenceByMedia: Map<MediaId, List<PersonId>> = emptyMap()
    private var presenceJob: kotlinx.coroutines.Job? = null

    private var pendingHits: List<SearchHit>? = null
    /** The query that produced the hits currently shown (the live field may already be ahead). */
    private var shownQuery: SearchQuery = SearchQuery()
    private var started = false

    /** Set on the first gesture over the results; plain field, read only by the merge. */
    @Volatile private var touched = false

    /** Idempotent: a configuration change keeps the query, results and scroll. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(entry: SearchEntry = SearchEntry.Blank) {
        if (started) return
        started = true
        when (entry) {
            SearchEntry.Blank -> Unit
            is SearchEntry.Text -> text = entry.text
            is SearchEntry.Scope -> scope = entry.scope
            is SearchEntry.Similar -> image = entry.image
        }
        repository.prewarm()
        coroutineScope.launch { collectQueries() }
        coroutineScope.launch { watchEncoder() }
        coroutineScope.launch {
            snapshotFlow { text.trim() }
                .distinctUntilChanged()
                .flatMapLatest { t ->
                    if (t.isEmpty()) flowOf(emptyList()) else repository.suggestions(t)
                }
                .collect { suggestions = it }
        }
        coroutineScope.launch { repository.observeRecent().collect { recent = it } }
        coroutineScope.launch {
            var previous: SearchCoverage? = null
            repository.observeCoverage().distinctUntilChanged().collect { next ->
                val before = previous?.space(IndexSpace.Visual)
                val after = next.space(IndexSpace.Visual)
                previous = next
                coverage = next
                // Settings lives outside this controller. Reconcile its permission edge on return,
                // including revocation; ordinary progress must not keep resetting the result grid.
                val firstVectors =
                    before != null &&
                        before.indexed == 0 &&
                        after.indexed > 0 &&
                        unavailable == SearchUnavailable.IndexNotStarted
                if (
                    before != null &&
                        (before.consented != after.consented || firstVectors) &&
                        !shownQuery.isBlank()
                ) {
                    retriedFor = null
                    reruns.value++
                }
            }
        }
        coroutineScope.launch {
            people.observePeople().collect { list ->
                val map = HashMap<PersonId, String>(list.size * 2)
                for (p in list) p.name?.let { map[p.id] = it }
                directory = list
                nameIndex = PeopleInSearch.NameIndex(list)
                directoryNames = map
                personNames = map + localNames
                refreshPeople()
            }
        }
        publish()
    }

    /**
     * The query field gained focus: a text query is likely now, so warm the semantic encoder before
     * the first keystroke. Idempotent and safe on every focus change; the warm is detached from any
     * query, and the hint never forces a load over the memory budget.
     */
    fun onSearchFocus() {
        repository.prewarm()
    }

    // ---- Editing -----------------------------------------------------------------------------

    /** Every edit supersedes the running query at once (no debounce). */
    fun onTextChange(value: String) {
        if (value == text) return
        text = value
        // The engine gives an image example priority over the text vector, so a stale image would
        // silently turn a typed search into "more like that photo". Typing a new query replaces
        // the example; the image chip's own X is for clearing without typing.
        if (
            value.isNotBlank() && (image != null || moreLike.isNotEmpty() || lessLike.isNotEmpty())
        ) {
            doctor.record(
                "text-clears image=${image?.mediaId?.value ?: "-"} " +
                    "more=${moreLike.size} less=${lessLike.size}"
            )
            image = null
            moreLike = emptyList()
            lessLike = emptyList()
            regionOpen = false
        }
        publish()
    }

    /** IME search: commits the query to Recent. */
    fun onSubmit() {
        val q = currentQuery()
        if (!q.isBlank()) coroutineScope.launch { repository.recordRecent(q) }
    }

    fun applySuggestion(suggestion: SearchSuggestion) {
        val q = suggestion.query
        if (suggestion.kind == SuggestionKind.Person) {
            for (id in q.scope.people) localNames[id] = suggestion.label
            personNames = directoryNames + localNames
        }
        text = q.text.orEmpty()
        q.image?.let { image = it }
        scope = merge(scope, q.scope)
        publish()
    }

    fun runRecent(query: SearchQuery) = setQuery(query, remember = false)

    fun removePerson(id: PersonId) = editScope { it.copy(people = it.people - id) }

    fun setTime(range: TimeRange?) = editScope { it.copy(time = range) }

    fun setKind(kind: MediaKind, on: Boolean) = editScope {
        it.copy(kinds = if (on) it.kinds + kind else it.kinds - kind)
    }

    fun setFavoritesOnly(on: Boolean) = editScope { it.copy(favoritesOnly = on) }

    fun setAiFilter(filter: AiFilter?) = editScope { it.copy(ai = filter) }

    fun setIncludeAiEstimates(on: Boolean) = editScope { it.copy(includeAiEstimates = on) }

    fun setHasText(on: Boolean) = editScope { it.copy(hasText = on) }

    fun clearSources() = editScope { it.copy(sources = emptySet(), folders = emptySet()) }

    /** Keeps the document scope: "reset filters" inside Documents must still show documents. */
    fun resetFilters() = editScope { SearchScope(people = it.people, hasText = it.hasText) }

    fun clearImage() {
        if (image == null && moreLike.isEmpty() && lessLike.isEmpty()) return
        image = null
        moreLike = emptyList()
        lessLike = emptyList()
        regionOpen = false
        publish()
    }

    /** Replace the region of the current image query; null means the whole photo. */
    fun setImageRegion(region: app.luma.core.model.NormBox?) {
        val current = image ?: return
        if (current.region == region) {
            regionOpen = false
            return
        }
        image = current.copy(region = region)
        regionOpen = false
        publish()
    }

    /**
     * The calm face toggle. It changes only what is shown: the delivered hits are untouched, so
     * showing people again is instant and never a second search. The choice sticks to this query.
     */
    fun setPeopleHidden(hide: Boolean) {
        if (hidePeople == hide) return
        val q = policyQuery
        if (q != null) faceScopeByQuery[q] = hide
        hidePeople = hide
        hits = PeopleInSearch.applyFaceScope(rawHits, hide)
    }

    /** Image-to-image search from a result or the viewer. Back returns to the previous query. */
    fun findSimilar(id: MediaId) {
        pushHistory()
        evidence = null
        text = ""
        image = ImageQuery(id)
        moreLike = emptyList()
        lessLike = emptyList()
        regionOpen = false
        publish()
    }

    /** Example refinements (experimental, spec "Search by examples"). */
    fun moreLikeThis(id: MediaId) {
        evidence = null
        moreLike = (moreLike - id) + id
        lessLike = lessLike - id
        publish()
    }

    fun lessLikeThis(id: MediaId) {
        evidence = null
        lessLike = (lessLike - id) + id
        moreLike = moreLike - id
        publish()
    }

    internal fun applyReformulation(result: ReformulationResult) {
        // TODO(telemetry): record search.reformulate[result.reformulation.kind.metric].
        setQuery(result.reformulation.query, remember = true)
    }

    /**
     * Re-runs the current query in place. Used after Undo restored a trashed photo: the grid
     * dropped it optimistically, and the repository's own answer is the only truthful way back.
     */
    fun refreshCurrent() {
        // A manual retry is user consent to try the readiness recovery again; otherwise the
        // one-shot guard from a previous attempt could outlive the model load and strand this query.
        retriedFor = null
        retrying = true
        reruns.value++
    }

    /** Back: restores the query before the last reformulation or find-similar. */
    fun back(): Boolean {
        val previous = history.removeLastOrNull() ?: return false
        canGoBack = history.isNotEmpty()
        text = previous.text
        scope = previous.scope
        image = previous.image
        moreLike = previous.moreLike
        lessLike = previous.lessLike
        regionOpen = false
        publish()
        return true
    }

    // ---- Results ----------------------------------------------------------------------------

    /** The first gesture over the results freezes their order (principle 7). Cheap, idempotent. */
    fun markTouched() {
        if (!touched && hits.isNotEmpty()) touched = true
    }

    fun applyRefined() {
        val pending = pendingHits ?: return
        pendingHits = null
        primaryShown = pending
        refinedPending = false
        recomposeRawHits()
    }

    /** The hit shown for [id], in the results or the Closest strip. Allocation-free. */
    fun hitById(id: Long): SearchHit? {
        val shown = hits
        for (i in shown.indices) if (shown[i].mediaId.value == id) return shown[i]
        val alternatives = reformulations
        for (r in alternatives) for (h in r.top) if (h.mediaId.value == id) return h
        return null
    }

    fun showEvidence(hit: SearchHit) {
        markTouched()
        evidence = hit
    }

    fun dismissEvidence() {
        evidence = null
    }

    /**
     * The exact ranked-result identity a viewer opened from this surface must page.
     *
     * It is the query that produced the *displayed* hits, not the live field text: while a new
     * query is running the previous results stay on screen, and tapping one must page the set the
     * user actually saw. A Closest-strip hit pages that reformulation's own ranked query.
     */
    fun viewerQuery(id: Long? = null): SearchQuery {
        if (id == null) return shownQuery
        if (primaryShown.any { it.mediaId.value == id }) return shownQuery
        personQueries[id]?.let {
            return it
        }
        if (hits.any { it.mediaId.value == id }) return shownQuery
        reformulations
            .firstOrNull { r -> r.top.any { it.mediaId.value == id } }
            ?.let {
                return it.reformulation.query
            }
        return shownQuery
    }

    /** Opening a result commits the ranked query that produced it to Recent. */
    fun onOpenResult(id: Long) {
        val q = viewerQuery(id)
        if (!q.isBlank()) coroutineScope.launch { repository.recordRecent(q) }
    }

    fun clearRecent() {
        coroutineScope.launch { repository.clearRecent() }
    }

    // ---- Internals --------------------------------------------------------------------------

    private inline fun editScope(edit: (SearchScope) -> SearchScope) {
        val next = edit(scope)
        if (next == scope) return
        scope = next
        publish()
    }

    private fun setQuery(q: SearchQuery, remember: Boolean) {
        if (remember) pushHistory()
        text = q.text.orEmpty()
        scope = q.scope
        image = q.image
        moreLike = q.moreLike
        lessLike = q.lessLike
        publish()
    }

    private fun pushHistory() {
        history.addLast(QueryState(text, scope, image, moreLike, lessLike))
        if (history.size > MAX_HISTORY) history.removeFirst()
        canGoBack = true
    }

    private fun currentQuery(): SearchQuery =
        SearchQuery(
            text = text.trim().ifEmpty { null },
            image = image,
            scope = scope,
            moreLike = moreLike,
            lessLike = lessLike,
        )

    private fun publish() {
        val q = currentQuery()
        if (q != policyQuery) {
            policyQuery = q
            hidePeople = faceScopeByQuery[q] ?: false
            hits = PeopleInSearch.applyFaceScope(rawHits, hidePeople)
        }
        refreshPeople()
        queries.value = q
    }

    /**
     * Keeps the strip and the face toggle tied to the real directory and the delivered evidence.
     */
    private fun refreshPeople() {
        val named = nameIndex.matching(text)
        val inResults = PeopleInSearch.peopleInResults(rawHits, directory)
        peopleMatches = PeopleInSearch.combine(named, inResults)
        hasPersonResults = PeopleInSearch.hasPersonEvidence(rawHits)
    }

    /** Primary + every person overlay, in their stable order, then the current face scope. */
    private fun recomposeRawHits() {
        var merged = primaryShown
        for ((id, list) in personOverlay) {
            merged = PeopleInSearch.overlayPerson(merged, list, id)
        }
        if (presenceByMedia.isNotEmpty()) {
            merged = merged.map { hit ->
                PeopleInSearch.withPeopleInPhoto(
                    hit,
                    presenceByMedia[hit.mediaId].orEmpty(),
                )
            }
        }
        rawHits = merged
        hits = PeopleInSearch.applyFaceScope(merged, hidePeople)
        refreshPeople()
    }

    /**
     * Reads the visible people in the first screen of results. Bounded, off the render path, and
     * never a second search: it only annotates the list the engine already ranked.
     */
    private fun loadPresence() {
        val ids =
            primaryShown.asSequence().map { it.mediaId }.distinct().take(PRESENCE_ROWS).toList()
        if (ids.isEmpty()) {
            presenceByMedia = emptyMap()
            recomposeRawHits()
            return
        }
        presenceJob?.cancel()
        presenceJob = coroutineScope.launch {
            val found =
                withTimeoutOrNull(PRESENCE_BOUND_MS) {
                    runCatching { people.peopleIn(ids) }.getOrNull()
                } ?: return@launch
            val visible = directory.mapTo(HashSet()) { it.id }
            val filtered = found.mapValues { (_, persons) ->
                persons.filter { it in visible }.distinct().take(PeopleInSearch.MAX_PEOPLE)
            }
            presenceByMedia = filtered
            recomposeRawHits()
        }
    }

    /**
     * Consumes committed queries forever, and re-runs the current one when a transient blocker
     * clears (see [watchEncoder]).
     *
     * A collector that dies takes the whole screen with it: no later keystroke is ever collected
     * again and `running` stays true, which is exactly an endless spinner. So this loop can absorb
     * a failing query and re-subscribe, and [run] never propagates anything but cancellation.
     */
    private suspend fun collectQueries() {
        while (currentCoroutineContext().isActive) {
            try {
                combine(queries, reruns) { q, generation -> q to generation }
                    .distinctUntilChanged()
                    .collectLatest { (q, _) -> run(q) }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                // A bug in one query must not disable search for the rest of the session.
                Log.e("LumaSearch", "search collector failed; resubscribing", t)
                doctor.record("ui-collector-error ${t::class.simpleName}: ${t.message}")
                finishQuietly(SearchUnavailable.TimedOut, "collector")
                delay(RESUBSCRIBE_DELAY_MS)
            }
        }
    }

    /**
     * Encoder recovery retries a transiently unavailable query once, so the user gets the visual
     * results they asked for without touching anything. Edge-triggered and one-shot per query, so a
     * flapping encoder can never loop.
     */
    private suspend fun watchEncoder() {
        var wasReady = false
        try {
            repository.observeEncoderReady().collect { ready ->
                val becameReady = ready && !wasReady
                wasReady = ready
                encoderReady = ready
                if (!ready) return@collect
                // Every rising edge is a fresh model load, not a reason to keep the old one-shot
                // guard. The guard still prevents a flapping encoder from looping.
                if (becameReady) retriedFor = null
                retryRecoveredQuery()
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            Log.w("LumaSearch", "encoder readiness watch stopped", t)
        }
    }

    private fun retryRecoveredQuery() {
        val q = shownQuery
        if (q.isBlank() || retriedFor == q) return
        val recovered =
            when (unavailable) {
                SearchUnavailable.Preparing,
                SearchUnavailable.Restarting,
                SearchUnavailable.ModelMissing,
                SearchUnavailable.RuntimeBusy,
                // A timeout is what a cold load looks like when the gateway's own budget expires
                // first. Once the encoder is ready, the same query deserves one fresh attempt.
                SearchUnavailable.TimedOut -> encoderReady
                SearchUnavailable.IndexNotStarted ->
                    coverage.space(IndexSpace.Visual).let { it.consented && it.indexed > 0 }
                else -> false
            }
        if (!recovered) return
        retriedFor = q
        retrying = true
        doctor.record("ui-readiness-recovered retry reason=$unavailable")
        reruns.value++
    }

    private suspend fun run(q: SearchQuery) {
        selection = persistentSetOf()
        touched = false
        pendingHits = null
        refinedPending = false
        reformulations = emptyList()
        reformulated = false
        primaryShown = emptyList()
        personOverlay.clear()
        personQueries.clear()
        presenceJob?.cancel()
        presenceByMedia = emptyMap()
        if (q.isBlank()) {
            doctor.record("ui-blank text=${q.text} image=${q.image?.mediaId?.value ?: "-"}")
            shownQuery = q
            rawHits = emptyList()
            hits = emptyList()
            phase = null
            running = false
            retrying = false
            partial = false
            hasVisualResults = false
            unavailable = null
            refreshPeople()
            return
        }
        doctor.record(
            "ui-start text=\"${q.text}\" image=${q.image?.mediaId?.value ?: "-"} " +
                "region=${q.image?.region != null} people=${q.scope.people.size} " +
                "mode=${q.scope.kinds.size}/${q.scope.favoritesOnly}/${q.scope.hasText}"
        )
        if (q != shownQuery) {
            retriedFor = null
            retrying = false
        }
        phase = null
        running = true
        val startedAt = System.nanoTime()
        var sawFinal = false
        var first = true
        var primaryPhase = SearchPhase.Coarse
        var primaryPartial = false
        var primaryUnavailable: SearchUnavailable? = null
        var primaryFinal = false

        // A name inside a longer query gets a real face-scoped companion query. An exact name is
        // already a filter-only query in the engine, so it contributes no second stream.
        val matches = nameIndex.matching(q.text.orEmpty())
        val extras = ArrayList<Pair<PersonMatch, SearchQuery>>(2)
        for (match in matches) {
            if (extras.size >= MAX_PERSON_QUERIES) break
            PeopleInSearch.personQuery(q, match)?.let { extras += match to it }
        }
        var extrasRunning = extras.size

        fun publishPhase() {
            phase =
                when {
                    extras.isEmpty() -> primaryPhase
                    !primaryFinal -> primaryPhase
                    extrasRunning > 0 -> SearchPhase.Refined
                    else -> SearchPhase.Final
                }
            partial = primaryPartial
            // Face streams are additive; only the primary query may say visual search is
            // unavailable.
            unavailable = primaryUnavailable
            hasVisualResults = rawHits.any { hit ->
                hit.evidence.any { it is SearchEvidence.Visual }
            }
        }

        Log.i("LumaSearch", "ui query start q=\"${q.text}\" people=${extras.size}")
        // Hard bound for one query. Everything downstream has its own (smaller) bound; this one is
        // the promise that the surface always reaches a terminal state, whatever the runtime does.
        val finished =
            try {
                withTimeoutOrNull(PREPARATION_BOUND_MS) {
                    coroutineScope {
                        val collection = async {
                            coroutineScope {
                                launch {
                                    repository.search(q).collect { r ->
                                        val frozen = touched && !first
                                        first = false
                                        primaryPhase = r.phase
                                        primaryPartial = r.partial
                                        primaryUnavailable = r.unavailableReason
                                        if (r.phase == SearchPhase.Final) {
                                            primaryFinal = true
                                            sawFinal = true
                                        }
                                        applyPhase(q, r, frozen)
                                        publishPhase()
                                    }
                                }
                                for ((match, personQuery) in extras) {
                                    launch {
                                        try {
                                            repository.search(personQuery).collect { r ->
                                                personOverlay[match.id] = r.hits
                                                for (hit in r.hits) {
                                                    personQueries[hit.mediaId.value] = personQuery
                                                }
                                                recomposeRawHits()
                                                publishPhase()
                                            }
                                        } catch (c: CancellationException) {
                                            throw c
                                        } catch (t: Throwable) {
                                            // A face stream is help, never a reason to lose the
                                            // primary
                                            // results or keep the surface running forever.
                                            Log.w(
                                                "LumaSearch",
                                                "person query failed person=${match.id.value}",
                                                t,
                                            )
                                        } finally {
                                            extrasRunning--
                                            publishPhase()
                                        }
                                    }
                                }
                            }
                        }
                        val quick =
                            withTimeoutOrNull(TOTAL_BOUND_MS) {
                                collection.await()
                                true
                            }
                        if (quick == true) true
                        else if (
                            primaryUnavailable == SearchUnavailable.Preparing ||
                                primaryUnavailable == SearchUnavailable.RuntimeBusy
                        ) {
                            collection.await()
                            true
                        } else {
                            collection.cancel()
                            false
                        }
                    }
                } ?: false
            } catch (c: CancellationException) {
                // Superseded by a newer keystroke (or the screen is going away): the new query owns
                // the visible state, and it is already running. Never mark this one terminal.
                Log.i("LumaSearch", "ui query superseded q=\"${q.text}\"")
                throw c
            } catch (t: Throwable) {
                Log.e("LumaSearch", "ui query failed q=\"${q.text}\"", t)
                false
            }
        if (!finished || !sawFinal) {
            // Terminal anyway: whatever arrived is on screen (lexical hits stay), and the line says
            // honestly that the visual part did not finish. No spinner survives this.
            finishQuietly(SearchUnavailable.TimedOut, "timeout")
        } else {
            publishPhase()
            finishWithResults(q)
        }
        if (hits.isNotEmpty()) loadPresence()
        running = false
        retrying = false
        // Readiness may have arrived before the final unavailable result. Reconcile both event
        // orders once; relying only on the readiness collector would strand this query.
        retryRecoveredQuery()
        if (hits.isEmpty()) {
            doctor.record(
                "ui-empty text=\"${q.text}\" image=${q.image?.mediaId?.value ?: "-"} " +
                    "raw=${rawHits.size} phase=$phase unavailable=$unavailable " +
                    "running=$running partial=$partial encoderReady=$encoderReady " +
                    "ms=${(System.nanoTime() - startedAt) / 1_000_000}"
            )
        }
        Log.i(
            "LumaSearch",
            "ui query done q=\"${q.text}\" hits=${hits.size} people=${peopleMatches.size} " +
                "phase=$phase mode=$mode unavailable=$unavailable " +
                "ms=${(System.nanoTime() - startedAt) / 1_000_000}",
        )
    }

    /**
     * The result-arrived tail: the glint plays once, and an empty list gets reformulation chips.
     * Bounded and after `running = false`, so a slow helper can never hold the ring up.
     */
    private suspend fun finishWithResults(q: SearchQuery) {
        if (hits.isNotEmpty()) {
            glint++
            return
        }
        // The delivered query matched people and the user hid them: that is a designed state with
        // its own way back, not an empty search to reformulate.
        if (rawHits.isNotEmpty()) return
        // While the encoder is loading or failed, reformulations would only queue more encoder work
        // for a list that already says why; wait for the next query instead.
        // Only a successful semantic phase can judge another wording. Every unavailable reason
        // (preparing, contention, error, missing/unsupported, rebuild, timeout) means more encoder
        // work would queue against a runtime that cannot answer it.
        if (unavailable != null) return
        withTimeoutOrNull(REFORMULATE_BOUND_MS) { reformulate(q) }
    }

    /**
     * One streamed primary phase into the visible state. The touched merge runs off the main
     * thread.
     */
    private suspend fun applyPhase(q: SearchQuery, r: SearchResult, frozen: Boolean) {
        val outcome =
            if (frozen) withContext(cpu) { ResultMerge.apply(primaryShown, r.hits, touched = true) }
            else MergeOutcome(r.hits, null)
        if (r.phase == SearchPhase.Coarse) epoch++
        shownQuery = q
        primaryShown = outcome.shown
        pendingHits = outcome.pending
        refinedPending = outcome.pending != null
        recomposeRawHits()
        doctor.record(
            "ui-phase=${r.phase} hits=${r.hits.size} shown=${primaryShown.size} " +
                "partial=${r.partial} unavailable=${r.unavailableReason}"
        )
        Log.i(
            "LumaSearch",
            "ui phase=${r.phase} hits=${r.hits.size} shown=${primaryShown.size} " +
                "partial=${r.partial} unavailable=${r.unavailableReason}",
        )
    }

    /**
     * Terminal state for a query that cannot finish: keep what is shown, say why, stop the ring.
     */
    private fun finishQuietly(reason: SearchUnavailable, why: String) {
        phase = SearchPhase.Final
        if (unavailable == null) unavailable = reason
        running = false
        retrying = false
        doctor.record(
            "ui-terminal why=$why reason=$reason hits=${hits.size} raw=${rawHits.size} " +
                "encoderReady=$encoderReady"
        )
        Log.i(
            "LumaSearch",
            "ui terminal=$why hits=${hits.size} reason=$unavailable",
        )
    }

    /** Runs the candidates in the background of this query; superseded with it. */
    private suspend fun reformulate(q: SearchQuery) {
        val candidates = reformulator.candidates(q)
        if (candidates.isEmpty()) {
            reformulated = true
            return
        }
        val results = coroutineScope {
            candidates
                .map { c ->
                    async {
                        val last = repository.search(c.query).lastOrNull()
                        val found = last?.hits.orEmpty()
                        ReformulationResult(c, found.size, found.take(CLOSEST))
                    }
                }
                .awaitAll()
        }
        reformulations = results.filter { it.count > 0 }
        reformulated = true
    }

    private class QueryState(
        val text: String,
        val scope: SearchScope,
        val image: ImageQuery?,
        val moreLike: List<MediaId>,
        val lessLike: List<MediaId>,
    )

    companion object {
        /**
         * Nothing to run. A scope-only query (a person chip, Favourites) is *not* blank: it is a
         * metadata query. TODO(contract): `SearchQuery.isEmpty` ignores the scope, so the
         * repository must treat scope-only queries as metadata searches (the fake does).
         */
        internal fun SearchQuery.isBlank(): Boolean = isEmpty && scope == SearchScope()

        /** Closest strip length (one row of the 3-column grid, twice). */
        const val CLOSEST = 6
        private const val MAX_HISTORY = 16

        /**
         * At most two named people turn into companion face queries; the rest stay in the strip.
         */
        private const val MAX_PERSON_QUERIES = 2

        /**
         * Hard bound for one query at the surface. The semantic phase has its own 2.5 s deadline
         * and the coarse phase its own bound, so this only ever fires when something is genuinely
         * stuck — and it fires into a calm terminal state, never into a longer spinner.
         */
        private const val TOTAL_BOUND_MS = 4_500L
        private const val PREPARATION_BOUND_MS = 65_000L

        /** Empty-state reformulations are help, never a blocker for the terminal state. */
        private const val REFORMULATE_BOUND_MS = 3_000L

        /** How long the query collector waits before resubscribing after a failed query. */
        private const val RESUBSCRIBE_DELAY_MS = 250L

        /** Result rows whose visible people are resolved for the strip (bounded work). */
        private const val PRESENCE_ROWS = 24

        /** Presence is annotation, never a blocker: it gives up silently. */
        private const val PRESENCE_BOUND_MS = 900L

        /** Suggestions add to the scope rather than replacing it (chips stay editable). */
        internal fun merge(current: SearchScope, add: SearchScope): SearchScope =
            current.copy(
                people = current.people + add.people,
                time = add.time ?: current.time,
                sources = current.sources + add.sources,
                folders = current.folders + add.folders,
                kinds = current.kinds + add.kinds,
                favoritesOnly = current.favoritesOnly || add.favoritesOnly,
                ai = add.ai ?: current.ai,
                includeAiEstimates = current.includeAiEstimates || add.includeAiEstimates,
                hasText = current.hasText || add.hasText,
            )
    }
}
