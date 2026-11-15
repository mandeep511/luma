package app.luma.feature.search.state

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
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.PersonId
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchHit
import app.luma.core.model.SearchPhase
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.core.model.SearchSuggestion
import app.luma.core.model.SearchUnavailable
import app.luma.core.model.SuggestionKind
import app.luma.core.model.TimeRange
import app.luma.feature.search.data.SearchPeopleDirectory
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
) {
    constructor(
        repository: SearchRepository,
        people: SearchPeopleDirectory,
        coroutineScope: CoroutineScope,
        cpu: CoroutineContext,
    ) : this(repository, people, coroutineScope, cpu, Reformulator())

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
    /** Ordered hits on screen; a complete snapshot, keyed by media id in the grid. */
    var hits: List<SearchHit> by mutableStateOf(emptyList())
        private set

    var phase: SearchPhase? by mutableStateOf(null)
        private set

    /** True while a query is running (drives the petals and hairline; never longer than work). */
    var running: Boolean by mutableStateOf(false)
        private set

    var partial: Boolean by mutableStateOf(false)
        private set

    var unavailable: SearchUnavailable? by mutableStateOf(null)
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

    val mode: SearchMode by derivedStateOf {
        val blank = text.isBlank() && image == null && scope == SearchScope()
        when {
            blank -> SearchMode.Idle
            hits.isNotEmpty() -> SearchMode.Results
            phase != SearchPhase.Final -> SearchMode.Searching
            partial || unavailable != null -> SearchMode.NotReady
            else -> SearchMode.NoResults
        }
    }

    private val queries = MutableStateFlow(SearchQuery())
    private val history = ArrayDeque<QueryState>()
    private val localNames = HashMap<PersonId, String>()
    private var directoryNames: Map<PersonId, String> = emptyMap()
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
        coroutineScope.launch { queries.collectLatest { run(it) } }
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
            repository.observeCoverage().distinctUntilChanged().collect { coverage = it }
        }
        coroutineScope.launch {
            people.observePeople().collect { list ->
                val map = HashMap<PersonId, String>(list.size * 2)
                for (p in list) p.name?.let { map[p.id] = it }
                directoryNames = map
                personNames = map + localNames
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
        publish()
    }

    /** Image-to-image search from a result or the viewer. Back returns to the previous query. */
    fun findSimilar(id: MediaId) {
        pushHistory()
        evidence = null
        text = ""
        image = ImageQuery(id)
        moreLike = emptyList()
        lessLike = emptyList()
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

    /** Back: restores the query before the last reformulation or find-similar. */
    fun back(): Boolean {
        val previous = history.removeLastOrNull() ?: return false
        canGoBack = history.isNotEmpty()
        text = previous.text
        scope = previous.scope
        image = previous.image
        moreLike = previous.moreLike
        lessLike = previous.lessLike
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
        hits = pending
        refinedPending = false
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
        queries.value = currentQuery()
    }

    private suspend fun run(q: SearchQuery) {
        touched = false
        pendingHits = null
        refinedPending = false
        reformulations = emptyList()
        reformulated = false
        if (q.isBlank()) {
            shownQuery = q
            hits = emptyList()
            phase = null
            running = false
            partial = false
            hasVisualResults = false
            return
        }
        phase = null
        running = true
        var first = true
        repository.search(q).collect { r ->
            val frozen = touched && !first
            val outcome =
                if (frozen) {
                    val current = hits
                    withContext(cpu) { ResultMerge.apply(current, r.hits, touched = true) }
                } else MergeOutcome(r.hits, null)
            if (first) epoch++
            first = false
            shownQuery = q
            hits = outcome.shown
            pendingHits = outcome.pending
            refinedPending = outcome.pending != null
            phase = r.phase
            partial = r.partial
            unavailable = r.unavailableReason
            hasVisualResults =
                r.hits.any { hit -> hit.evidence.any { it is SearchEvidence.Visual } }
            if (r.phase == SearchPhase.Final) {
                running = false
                // While the encoder is loading, trying reformulations would queue more encoder
                // work for a list that already says "preparing"; wait for the next query instead.
                if (r.hits.isNotEmpty()) glint++
                else if (
                    r.unavailableReason != SearchUnavailable.Preparing &&
                        r.unavailableReason != SearchUnavailable.RuntimeError
                )
                    reformulate(q)
            }
        }
        running = false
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
