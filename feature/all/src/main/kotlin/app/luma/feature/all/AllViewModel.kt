package app.luma.feature.all

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.common.traceSection
import app.luma.core.data.LibraryStatus
import app.luma.core.data.LibrarySync
import app.luma.core.data.MediaRepository
import app.luma.core.data.TimelineAnchor
import app.luma.core.data.TimelineRepository
import app.luma.core.data.api.TrashRepository
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineItem
import app.luma.core.model.TimelineLayout
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Where the grid is: the anchored item plus its pixel offset from the viewport top. */
data class GridAnchor(val anchor: TimelineAnchor, val offsetPx: Int)

/**
 * What the ViewModel needs from the grid while it is on screen. Implemented by the screen over its
 * `LazyGridState`; registered only while composed, so the ViewModel never outlives a view.
 */
interface GridController {
    fun anchor(): GridAnchor?

    fun isAtTop(): Boolean

    /** Positions the grid before the next frame (same frame as the layout swap). */
    fun scrollTo(gridIndex: Int, offsetPx: Int)
}

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class AllViewModel(
    private val timeline: TimelineRepository,
    private val media: MediaRepository,
    private val sync: LibrarySync,
    trash: TrashRepository,
    val thumbnails: ThumbnailPipeline,
) : ViewModel() {
    val window = TimelineWindow(timeline, viewModelScope)
    val status: StateFlow<LibraryStatus> = sync.status
    val requestedPermissions: Array<String>
        get() = sync.requestedPermissions

    var sort: MediaSort by mutableStateOf(MediaSort.Taken)
        private set

    /** A trash command is resolving or waiting for the catalog; blocks a second overlapping one. */
    var trashing: Boolean by mutableStateOf(false)
        private set

    private val trashController = AllTrashController(trash)
    private val outbox = Channel<AllMessage>(Channel.BUFFERED)
    internal val messages: Flow<AllMessage> = outbox.receiveAsFlow()
    private val consentChannel = Channel<PendingConsent>(Channel.BUFFERED)
    internal val consentRequests: Flow<PendingConsent> = consentChannel.receiveAsFlow()

    /**
     * How many items wait in Recently deleted, from the same flow that re-snapshots the timeline.
     * The View sheet shows it only when it is above zero, so it is never a fabricated badge.
     */
    private val trashCountState = MutableStateFlow(0)
    val trashCount: StateFlow<Int> = trashCountState.asStateFlow()

    /** Inserts arrived after the current snapshot; shown behind a quiet "New items" action. */
    var newItemsPending: Boolean by mutableStateOf(false)
        private set

    /** First layout has been published (even if empty). */
    var ready: Boolean by mutableStateOf(false)
        private set

    private var controller: GridController? = null
    private var restoreAnchor: TimelineAnchor? = null
    private var restoreOffset = 0
    private var pendingScroll: Pair<Int, Int>? = null

    /** The one in-flight viewer follow (settle-only). The close cancels it. */
    private var followJob: Job? = null

    /**
     * Last visible anchor captured when the screen went away, so a background relayout keeps it.
     */
    private var detachedAnchor: GridAnchor? = null
    private var snapshotVersion = 0L
    private val relayoutMutex = Mutex()

    private var started = false

    init {
        sync.start()
    }

    /**
     * Called by the screen on its first composition with what it restored after process death (sort
     * and anchor), or nulls. Idempotent: later calls (returning from the viewer, rotation) are
     * no-ops because the ViewModel and its window survived.
     */
    fun onScreenStart(restoredSort: MediaSort?, anchor: GridAnchor?) {
        if (started) return
        started = true
        if (restoredSort != null) sort = restoredSort
        restoreAnchor = anchor?.anchor
        restoreOffset = anchor?.offsetPx ?: 0
        observeCatalog()
    }

    fun attach(controller: GridController) {
        this.controller = controller
        pendingScroll?.let { (index, offset) -> controller.scrollTo(index, offset) }
        pendingScroll = null
        detachedAnchor = null
    }

    fun detach(controller: GridController) {
        if (this.controller !== controller) return
        // Keep the position across a relayout that happens while All is not on screen (for example
        // an Empty or restore from Recently deleted). The live grid is gone by the next frame.
        detachedAnchor = controller.anchor()
        this.controller = null
    }

    fun refreshAccess() = sync.refreshAccess()

    fun requestSync() = sync.requestSync()

    /**
     * Continuity (viewer open): keep the settled photo's tile inside the laid-out window while the
     * viewer covers the grid.
     *
     * The viewer reports a page once, after it settles (never a drag frame), and this resolves the
     * id through the current layout - one indexed row read for its day/sort key plus its rank
     * inside that day - then issues one `requestScrollToItem`. That is exactly the pinch and return
     * machinery, and it happens behind an opaque viewer, so the cost is invisible; it exists so
     * [AllFirstGrid.boundsOf] has a rect to hand the close flight. A photo that left the catalog
     * scrolls nowhere, and the close cancels whatever is still resolving so a late follow can never
     * move the grid out from under the landing.
     */
    fun followSettled(mediaId: Long, revealOffsetPx: Int = 0) {
        followJob?.cancel()
        followJob = viewModelScope.launch {
            val layout = window.layout
            if (layout.mediaCount == 0) return@launch
            val anchor = timeline.anchorOf(MediaId(mediaId), sort) ?: return@launch
            val ordinal = timeline.ordinalOf(layout, anchor) ?: return@launch
            val index = FIRST_TIMELINE_INDEX + layout.itemIndexOfOrdinal(ordinal)
            // Same reveal margin as the close: the tile is being positioned while the viewer covers
            // it, so the close flight can read a rect that is already its final resting rect.
            controller?.scrollTo(index, revealOffsetPx)
        }
    }

    /**
     * Continuity (viewer close): position the grid on the photo the viewer last showed.
     *
     * Runs once per close, while the viewer's fade still covers the grid, so the grid is already
     * right when it becomes visible. The id is resolved through the current layout - one indexed
     * row read for its day/sort key plus its rank inside that day - never by scanning the catalog.
     * A photo that left the catalog leaves the grid where it is; a photo whose day changed lands on
     * its nearest surviving neighbour through [TimelineRepository.ordinalOf].
     */
    fun revealOnReturn(request: ViewerReturnRequest, revealOffsetPx: Int = 0) {
        // The close owns the grid's position from here: a follow still resolving for an earlier
        // settle must not land after this scroll or after the close flight read its target.
        followJob?.cancel()
        followJob = null
        // With a flight target the grid is already at the follow's reveal position; moving it now
        // would break the shared-element landing. The cancellation above is the work.
        if (!request.moveGrid) return
        viewModelScope.launch {
            val layout = window.layout
            if (layout.mediaCount == 0) return@launch
            val anchor = timeline.anchorOf(MediaId(request.settledId), sort) ?: return@launch
            val ordinal = timeline.ordinalOf(layout, anchor)
            val target =
                viewerReturnOrdinal(request.openedId, request.settledId, ordinal) ?: return@launch
            val index = FIRST_TIMELINE_INDEX + layout.itemIndexOfOrdinal(target)
            val c = controller
            if (c != null) c.scrollTo(index, revealOffsetPx)
            else pendingScroll = index to revealOffsetPx
        }
    }

    fun selectSort(next: MediaSort) {
        if (next == sort) return
        viewModelScope.launch {
            relayoutMutex.withLock {
                val current = controller?.anchor()
                sort = next
                val anchor = current?.let { timeline.anchorOf(MediaId(it.anchor.mediaId), next) }
                publish(anchor, current?.offsetPx ?: 0, toTop = anchor == null)
            }
        }
    }

    /** Applies staged new items and shows them (the user asked to). */
    fun showNewItems() {
        viewModelScope.launch { relayoutMutex.withLock { publish(null, 0, toTop = true) } }
    }

    suspend fun shareUris(ids: LongArray): List<String> = media.uris(ids.map(::MediaId))

    /**
     * The ids of one day, in timeline order, when every block that day spans is already resident
     * (the ordinary case: the header is on screen because its photos are). Null otherwise, so the
     * caller can fall back to [dayIds] instead of showing a placeholder day.
     */
    fun dayIdsNow(layout: TimelineLayout, dayIndex: Int): LongArray? {
        if (dayIndex !in 0 until layout.dayCount) return null
        val start = layout.mediaStart(dayIndex)
        val n = layout.count(dayIndex)
        val out = LongArray(n)
        for (i in 0 until n) {
            val item = window.peek(start + i) ?: return null
            out[i] = item.id.value
        }
        return out
    }

    /**
     * The ids of one day resolved against the exact [layout] the header was under, in bounded
     * pages, off Main. The layout is pinned by its snapshot sequence, so the day cannot change
     * under the tap; a page that disagrees simply ends the day early (a shorter array) rather than
     * claiming ids the catalog no longer has.
     */
    suspend fun dayIds(layout: TimelineLayout, dayIndex: Int): LongArray {
        if (dayIndex !in 0 until layout.dayCount) return LongArray(0)
        val start = layout.mediaStart(dayIndex)
        val n = layout.count(dayIndex)
        val out = LongArray(n)
        var filled = 0
        // The row before the day, when it is resident: the load is then a keyset continuation
        // instead of a day seek, which keeps a very long day to one forward walk.
        var previous: TimelineItem? = if (start > 0) window.peek(start - 1) else null
        while (filled < n) {
            val page = minOf(RESOLVE_PAGE, n - filled)
            val block = timeline.block(layout, start + filled, page, previous)
            if (block.items.isEmpty()) break
            for (item in block.items) {
                if (filled == n) break
                out[filled++] = item.id.value
            }
            previous = block.items.last()
        }
        return if (filled == n) out else out.copyOf(filled)
    }

    /**
     * Moves [snapshot] to the reversible trash. Select-all is resolved against the exact layout the
     * user was looking at, in bounded pages, so inverted counts stay truthful without materializing
     * the library on the main thread. Never deletes permanently: the result carries the Undo token.
     */
    fun trashSelection(snapshot: SelectionSnapshot, layout: TimelineLayout) {
        if (trashing) return
        trashing = true
        viewModelScope.launch {
            try {
                val ids = resolve(snapshot, layout)
                if (ids.isEmpty()) {
                    // Everything the user had selected left while the dialog was up.
                    outbox.trySend(AllMessage.Failed(LumaError.NotFound))
                    return@launch
                }
                handle(trashController.trash(ids))
            } finally {
                trashing = false
            }
        }
    }

    /** Result of the system consent dialog for [ticket]. */
    fun onConsentResult(ticket: Long, granted: Boolean) {
        viewModelScope.launch { handle(trashController.onConsent(ticket, granted)) }
    }

    /** The user tapped Undo on a trash snackbar. */
    internal fun undo(message: AllMessage) {
        val token = (message as? AllMessage.Trashed)?.undo ?: return
        viewModelScope.launch {
            when (val outcome = trashController.undo(token)) {
                is Outcome.Success -> refreshTimeline()
                is Outcome.Failure -> outbox.trySend(AllMessage.Failed(outcome.error))
            }
        }
    }

    private suspend fun handle(result: AllTrashResult) {
        when (result) {
            is AllTrashResult.NeedsConsent -> consentChannel.send(result.request)
            else -> {
                // The repository may have optimistically hidden rows (or rolled them back).
                // Re-snapshot after every terminal outcome so the grid matches the catalog.
                refreshTimeline()
                result.toMessage()?.let { outbox.trySend(it) }
            }
        }
    }

    private suspend fun resolve(
        snapshot: SelectionSnapshot,
        layout: TimelineLayout,
    ): List<MediaId> {
        if (!snapshot.allSelected) return snapshot.ids.map(::MediaId)
        val excluded = HashSet<Long>(snapshot.ids.size * 2)
        for (id in snapshot.ids) excluded.add(id)
        return withContext(Dispatchers.Default) {
            val out = ArrayList<MediaId>(snapshot.count.coerceAtLeast(16))
            var start = 0
            while (start < layout.mediaCount) {
                val block = timeline.block(layout, start, RESOLVE_PAGE, previous = null)
                for (item in block.items) {
                    if (item.id.value !in excluded) out.add(item.id)
                }
                if (block.items.size < RESOLVE_PAGE) break
                start += block.items.size
            }
            out
        }
    }

    private suspend fun refreshTimeline() = relayoutMutex.withLock { keepAnchor() }

    fun seedSynthetic(count: Int) {
        viewModelScope.launch { sync.seedSynthetic(count) }
    }

    fun clearSynthetic() {
        viewModelScope.launch { sync.clearSynthetic() }
    }

    @OptIn(FlowPreview::class)
    private fun observeCatalog() {
        viewModelScope.launch {
            relayoutMutex.withLock {
                val anchor = restoreAnchor
                restoreAnchor = null
                publish(anchor, restoreOffset, toTop = anchor == null)
                ready = true
            }
            // Catalog commits arrive per batch during discovery: throttle-latest, at most ~4 Hz,
            // so the grid fills in while scanning (a debounce would wait for the scan to end).
            // StateFlow is conflated: a slow collector always sees the latest version.
            sync.version.collect { v ->
                relayoutMutex.withLock {
                    val c = controller
                    when {
                        v.hasMutationsSince(snapshotVersion) -> keepAnchor()
                        !v.hasInsertsSince(snapshotVersion) -> Unit
                        window.layout.mediaCount == 0 || c == null || c.isAtTop() ->
                            publish(null, 0, toTop = true)
                        else -> newItemsPending = true
                    }
                }
                delay(COALESCE)
            }
        }
        viewModelScope.launch {
            // A block disagreed with its layout: the catalog moved under the snapshot.
            snapshotFlow { window.stale }
                .filter { it }
                .collect { relayoutMutex.withLock { keepAnchor() } }
        }
        viewModelScope.launch {
            // Restore, Delete forever or Empty from Recently deleted also changes what All shows.
            // The first value only describes the state the first layout already read.
            var first = true
            trashController.trashCount.collect { count ->
                trashCountState.value = count
                if (first) {
                    first = false
                    return@collect
                }
                relayoutMutex.withLock { keepAnchor() }
            }
        }
    }

    private suspend fun keepAnchor() {
        val current = controller?.anchor() ?: detachedAnchor
        publish(current?.anchor, current?.offsetPx ?: 0, toTop = current == null)
    }

    /** Snapshot the catalog, pre-load around the anchor, then swap and position in one frame. */
    private suspend fun publish(anchor: TimelineAnchor?, offsetPx: Int, toTop: Boolean) {
        val version = sync.version.value.counter
        val next = timeline.layout(sort)
        val ordinal = if (anchor != null && !toTop) timeline.ordinalOf(next, anchor) else 0
        window.replace(next, ordinal)
        snapshotVersion = version
        newItemsPending = false
        traceSection("All.position") {
            val target =
                if (toTop || next.mediaCount == 0) 0 to 0
                else (FIRST_TIMELINE_INDEX + next.itemIndexOfOrdinal(ordinal)) to offsetPx
            val c = controller
            if (c != null) c.scrollTo(target.first, target.second) else pendingScroll = target
        }
    }

    override fun onCleared() {
        controller = null
    }

    companion object {
        /** Grid index of the first timeline item (index 0 is the title block). */
        const val FIRST_TIMELINE_INDEX = 1
        private val COALESCE = 250.milliseconds
        private const val RESOLVE_PAGE = 1_000
    }
}
