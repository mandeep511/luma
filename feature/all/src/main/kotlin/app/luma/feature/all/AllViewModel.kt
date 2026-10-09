package app.luma.feature.all

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.common.traceSection
import app.luma.core.data.LibraryStatus
import app.luma.core.data.LibrarySync
import app.luma.core.data.MediaRepository
import app.luma.core.data.TimelineAnchor
import app.luma.core.data.TimelineRepository
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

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
    val thumbnails: ThumbnailPipeline,
) : ViewModel() {
    val window = TimelineWindow(timeline, viewModelScope)
    val status: StateFlow<LibraryStatus> = sync.status
    val requestedPermissions: Array<String>
        get() = sync.requestedPermissions

    var sort: MediaSort by mutableStateOf(MediaSort.Taken)
        private set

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
    }

    fun detach(controller: GridController) {
        if (this.controller === controller) this.controller = null
    }

    fun refreshAccess() = sync.refreshAccess()

    fun requestSync() = sync.requestSync()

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
    }

    private suspend fun keepAnchor() {
        val current = controller?.anchor()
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
    }
}
