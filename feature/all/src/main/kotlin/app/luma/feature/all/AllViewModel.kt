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
import app.luma.core.data.action.PhotoActionOutcome
import app.luma.core.data.action.PhotoActionRunner
import app.luma.core.data.action.PhotoConsentRequest
import app.luma.core.data.api.CollectionsRepository
import app.luma.core.data.api.ShareFacts
import app.luma.core.data.api.ShareFactsRepository
import app.luma.core.data.api.TrashRepository
import app.luma.core.data.api.VaultRepository
import app.luma.core.data.api.VaultSession
import app.luma.core.data.vault.VaultTimelineRepository
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.model.CollectionId
import app.luma.core.model.MediaCollection
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineItem
import app.luma.core.model.TimelineLayout
import app.luma.core.model.UndoToken
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import app.luma.core.vault.VaultSetupStore
import app.luma.core.vault.VaultUnlockMethod
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Which media set this one screen is showing. The grid and viewer do not branch on it. */
enum class GridSurface {
    Library,
    Locked,
}

/** Where the grid is: the anchored item plus its pixel offset from the viewport top. */
data class GridAnchor(val anchor: TimelineAnchor, val offsetPx: Int)

/** Collection chooser state. [failed] is separate from an honestly empty list. */
data class CollectionsUi(
    val items: List<MediaCollection> = emptyList(),
    val loaded: Boolean = false,
    val failed: Boolean = false,
)

/** Emitted once after the catalog really holds the new collection. */
data class CreatedCollection(
    val id: CollectionId,
    val name: String,
    val count: Int,
    /**
     * The selection generation the write started from; the screen clears only if it still matches.
     */
    val selectionToken: Long,
)

/**
 * What the ViewModel needs from the grid while it is on screen. Implemented by the screen over its
 * `LazyGridState`; registered only while composed, so the ViewModel never outlives a view.
 */
interface GridController {
    fun anchor(): GridAnchor?

    fun isAtTop(): Boolean

    /** Direct scrolling or pinch owns geometry until idle. */
    fun isInteracting(): Boolean = false

    /** Preserve a partially scrolled title/shelf when no media anchor is visible yet. */
    fun headerOffsetPx(): Int = 0

    /** Positions the grid before the next frame (same frame as the layout swap). */
    fun scrollTo(gridIndex: Int, offsetPx: Int)
}

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class AllViewModel(
    private val timeline: TimelineRepository,
    private val vaultTimeline: VaultTimelineRepository,
    private val media: MediaRepository,
    private val sync: LibrarySync,
    private val vault: VaultRepository,
    private val vaultSession: VaultSession,
    private val vaultSetup: VaultSetupStore,
    private val shareFactsRepository: ShareFactsRepository,
    private val collections: CollectionsRepository,
    private val trash: TrashRepository,
    val thumbnails: ThumbnailPipeline,
    private val settings: SettingsStore,
) : ViewModel() {
    /** One screen, two media sets. The window is chosen by the route's surface, never by data. */
    var surface: GridSurface = GridSurface.Library
        private set

    private val libraryWindow = TimelineWindow(timeline, viewModelScope)
    private val lockedWindow = TimelineWindow(vaultTimeline, viewModelScope)

    val window: TimelineWindow
        get() = if (surface == GridSurface.Locked) lockedWindow else libraryWindow

    fun windowFor(surface: GridSurface): TimelineWindow =
        if (surface == GridSurface.Locked) lockedWindow else libraryWindow

    private val timelineForSurface: TimelineRepository
        get() = if (surface == GridSurface.Locked) vaultTimeline else timeline

    val status: StateFlow<LibraryStatus> = sync.status
    val requestedPermissions: Array<String>
        get() = sync.requestedPermissions

    /**
     * The grid density, the one owner of `appearance.grid_columns` for the grid. Settings →
     * Appearance writes the same key, so the two surfaces cannot disagree.
     *
     * A pinch or View-sheet choice updates this flow in the same frame (the grid re-measures with
     * the gesture's anchor) and persists in the background; a change made in Settings arrives
     * through the same store flow and is adopted here.
     */
    private val columnState = MutableStateFlow(DEFAULT_COLUMNS)
    val columns: StateFlow<Int> = columnState.asStateFlow()

    /**
     * False until the settings file has been read. The grid stays in its loading state until then,
     * so it can never lay out at the default and reflow to the saved density.
     */
    var densityLoaded: Boolean by mutableStateOf(false)
        private set

    /**
     * The collection list, read only when the Create sheet is open. It is a cached catalog
     * observation, not a storage walk; a failure keeps the list usable and says so instead of
     * showing "no collections" as if the user had none.
     */
    private val collectionState = MutableStateFlow(CollectionsUi())
    val collectionOptions: StateFlow<CollectionsUi> = collectionState.asStateFlow()

    /** One collection write at a time; the sheet disables its actions instead of queueing taps. */
    var collectionBusy: Boolean by mutableStateOf(false)
        private set

    /** One-shot completion so the sheet can close only after the collection really exists. */
    val collectionCreated: MutableSharedFlow<CreatedCollection> =
        MutableSharedFlow(extraBufferCapacity = 1)

    private var collectionJob: Job? = null

    init {
        viewModelScope.launch {
            settings.awaitLoaded()
            val saved = settings.observe(SettingKeys.AppearanceGridColumns).value
            val normalized = gridColumns(saved)
            columnState.value = normalized
            densityLoaded = true
            // An older build offered 2 per row; the grid cannot name that stop, so make the stored
            // value one the sheet and the grid both agree on.
            if (normalized != saved) settings.set(SettingKeys.AppearanceGridColumns, normalized)
        }
        viewModelScope.launch {
            settings.observe(SettingKeys.AppearanceGridColumns).collect {
                columnState.value = gridColumns(it)
            }
        }
        loadCollections()
    }

    /**
     * Re-subscribes the cached collection observation after a failure. Safe to call while loaded.
     */
    fun retryCollections() {
        loadCollections()
    }

    private fun loadCollections() {
        collectionJob?.cancel()
        collectionState.value = CollectionsUi(loaded = false)
        collectionJob = viewModelScope.launch {
            collections
                .observeCollections()
                .catch { collectionState.value = CollectionsUi(loaded = true, failed = true) }
                .collect { collectionState.value = CollectionsUi(it, loaded = true) }
        }
    }

    /** Writes the user's density (pinch, View sheet) through the same key Settings edits. */
    fun setColumns(value: Int) {
        if (value !in DENSITIES) return
        columnState.value = value
        viewModelScope.launch { settings.set(SettingKeys.AppearanceGridColumns, value) }
    }

    var sort: MediaSort by mutableStateOf(MediaSort.Taken)
        private set

    /** A trash command is resolving or waiting for the catalog; blocks a second overlapping one. */
    var trashing: Boolean by mutableStateOf(false)
        private set

    private val trashRunner = PhotoActionRunner(trash, vault)
    private val outbox = Channel<AllMessage>(Channel.BUFFERED)
    internal val messages: Flow<AllMessage> = outbox.receiveAsFlow()

    /**
     * Every system consent dialog (system trash, permanent delete, a vault source delete) comes
     * through this one channel. The screen launches one at a time and reports the result with the
     * same ticket; the runner owns which operation it belonged to.
     */
    private val consentChannel = Channel<PhotoConsentRequest>(Channel.BUFFERED)
    internal val consentRequests: Flow<PhotoConsentRequest> = consentChannel.receiveAsFlow()

    var vaultBusy: Boolean by mutableStateOf(false)
        private set

    /** Committed Locked photos, from the catalog's own count (never a local tally). */
    val vaultCount: StateFlow<Int> =
        vault.observeCount().stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    /** The method chosen in the first-use setup; the door asks this way on every later open. */
    val unlockMethod: StateFlow<VaultUnlockMethod> =
        vaultSetup
            .observeMethodToken()
            .map(VaultUnlockMethod::fromToken)
            .stateIn(
                viewModelScope,
                SharingStarted.Eagerly,
                VaultUnlockMethod.fromToken(vaultSetup.observeMethodToken().value),
            )

    /**
     * How many items wait in Recently deleted, from the same flow that re-snapshots the timeline.
     * The View sheet shows it only when it is above zero, so it is never a fabricated badge.
     */
    private val trashCountState = MutableStateFlow(0)
    val trashCount: StateFlow<Int> = trashCountState.asStateFlow()

    /** Inserts waiting for the current gesture to settle or the covered grid to reattach. */
    var newItemsPending: Boolean by mutableStateOf(false)
        private set

    /** Retries staged inserts until they publish; see [stageNewItems]. */
    private var newItemsRetry: Job? = null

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
    fun onScreenStart(
        surface: GridSurface = GridSurface.Library,
        restoredSort: MediaSort?,
        anchor: GridAnchor?,
    ) {
        if (started) return
        started = true
        this.surface = surface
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
        // Inserts that arrived while another route covered the grid were deferred (below), so the
        // covered timeline does no database or composition work. Refresh once, now that it is
        // visible again, using the position captured at detach.
        if (newItemsPending) onGridIdle()
    }

    /**
     * Stage new items that could not be published now (covered grid, gesture in flight) and retry
     * until they land.
     *
     * The idle callback is not guaranteed: a retained root page does not re-attach, and a grid the
     * finger never touches again never reports another idle. Without the retry, a screenshot taken
     * while All was covered waits for an unrelated event - which is exactly the "new photo shows up
     * late" report. Publishing still defers while the grid is being manipulated, so this can never
     * move the timeline under a finger.
     */
    private fun stageNewItems() {
        newItemsPending = true
        if (newItemsRetry?.isActive == true) return
        newItemsRetry =
            viewModelScope.launch {
                // Back off while nothing changes: a grid that stays covered or in a gesture must
                // not pay a layout query every tick, but it must also never be forgotten.
                var wait = NEW_ITEMS_RETRY
                while (newItemsPending) {
                    delay(wait)
                    onGridIdle()
                    wait = (wait * 2).coerceAtMost(NEW_ITEMS_RETRY_MAX)
                }
            }
    }

    /** Publish deferred insertions once, preserving the current photo instead of jumping to top. */
    fun onGridIdle() {
        if (!newItemsPending) return
        viewModelScope.launch {
            relayoutMutex.withLock {
                val active = controller
                if (newItemsPending && active != null && !active.isInteracting()) {
                    keepAnchor(deferInsert = true)
                }
            }
        }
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
            val anchor = timelineForSurface.anchorOf(MediaId(mediaId), sort) ?: return@launch
            val ordinal = timelineForSurface.ordinalOf(layout, anchor) ?: return@launch
            val index = FIRST_TIMELINE_INDEX + layout.itemIndexOfOrdinal(ordinal)
            // Same reveal margin as the close: the tile is being positioned while the viewer covers
            // it, so the close flight can read a rect that is already its final resting rect.
            controller?.scrollTo(index, revealOffsetPx)
        }
    }

    /**
     * Continuity (viewer close) and the deliberate "Show in All" hand-off: position the grid on
     * [request]'s photo.
     *
     * Runs once per request. The id is resolved through the current layout - one indexed row read
     * for its day/sort key plus its rank inside that day - never by scanning the catalog. A photo
     * that left the catalog leaves the grid where it is; a photo whose day changed lands on its
     * nearest surviving neighbour through [TimelineRepository.ordinalOf] (the viewer-return rule).
     *
     * An explicit [ViewerReturnRequest.revealAlways] also verifies the resolved ordinal really is
     * the requested photo before moving: the grid may never have held it (a folder/search viewer),
     * and landing on a stranger under a "Show in All" tap would be worse than staying put. Returns
     * false only for that explicit path when there is no target to land on.
     *
     * Suspends on Room's own dispatcher only; callers are screen effects, never frames.
     */
    suspend fun revealOnReturn(request: ViewerReturnRequest, revealOffsetPx: Int = 0): Boolean {
        // The close owns the grid's position from here: a follow still resolving for an earlier
        // settle must not land after this scroll or after the close flight read its target.
        followJob?.cancel()
        followJob = null
        // With a flight target the grid is already at the follow's reveal position; moving it now
        // would break the shared-element landing. The cancellation above is the work.
        if (!request.moveGrid) return true
        val layout = window.layout
        if (layout.mediaCount == 0) return false
        val anchor = timelineForSurface.anchorOf(MediaId(request.settledId), sort) ?: return false
        val ordinal = timelineForSurface.ordinalOf(layout, anchor)
        val target =
            viewerReturnOrdinal(
                request.openedId,
                request.settledId,
                ordinal,
                request.revealAlways,
            ) ?: return true
        if (request.revealAlways) {
            // ordinalOf falls back to a neighbour when the row is missing or hidden. Only an exact
            // match is this photo; anything else is an honest "not in All" for the screen to say.
            val row = timelineForSurface.block(layout, target, 1, null).items.firstOrNull()
            if (row?.id?.value != request.settledId) return false
        }
        val index = FIRST_TIMELINE_INDEX + layout.itemIndexOfOrdinal(target)
        val c = controller
        if (c != null) c.scrollTo(index, revealOffsetPx)
        else pendingScroll = index to revealOffsetPx
        return true
    }

    /** Locked search is filename-only by contract; it never starts OCR, vectors or a model. */
    fun setVaultQuery(text: String) {
        vaultTimeline.setQuery(text)
        viewModelScope.launch { relayoutMutex.withLock { keepAnchor() } }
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

    suspend fun collagePhotos(ids: List<Long>): List<Long> {
        val images = media.items(ids.map(::MediaId))
            .filter { it.kind == app.luma.core.model.MediaKind.Image }
            .map { it.id.value }
        return ids.filter { it in images }
    }

    suspend fun shareUris(ids: LongArray): List<String> = media.uris(ids.map(::MediaId))

    suspend fun shareFacts(ids: LongArray): ShareFacts =
        shareFactsRepository.facts(ids.map(::MediaId))

    /** Private share copies; the screen wraps them in the app FileProvider with a read grant. */
    suspend fun prepareLockedShare(ids: LongArray): List<String> =
        when (val result = vault.prepareShare(ids.map(::MediaId))) {
            is Outcome.Success -> result.value
            is Outcome.Failure -> emptyList()
        }

    /** A move into Locked, with the same consent handshake as Trash. */
    fun moveToLocked(ids: LongArray) {
        if (vaultBusy || ids.isEmpty()) return
        vaultBusy = true
        viewModelScope.launch {
            try {
                handle(trashRunner.moveToLocked(ids.map(::MediaId)))
            } finally {
                vaultBusy = false
            }
        }
    }

    fun moveOutOfLocked(ids: LongArray) {
        if (vaultBusy || ids.isEmpty()) return
        vaultBusy = true
        viewModelScope.launch {
            try {
                handle(trashRunner.moveOutOfLocked(ids.map(::MediaId)))
            } finally {
                vaultBusy = false
            }
        }
    }

    fun deleteFromLocked(ids: LongArray) {
        if (vaultBusy || ids.isEmpty()) return
        vaultBusy = true
        viewModelScope.launch {
            try {
                handle(trashRunner.deleteFromLocked(ids.map(::MediaId)))
            } finally {
                vaultBusy = false
            }
        }
    }

    /** A real platform check succeeded. Finish any interrupted move, then open the same grid. */
    fun onVaultUnlocked() {
        vaultSession.unlock()
        viewModelScope.launch {
            vault.recover()
            relayoutMutex.withLock { keepAnchor() }
        }
    }

    fun lockVault() {
        vaultSession.lock()
        thumbnails.purgeSecure()
        viewModelScope.launch { vault.purgeShareCache() }
    }

    /** Undo for a move snackbar (Locked in or out). */
    internal fun undoVault(token: UndoToken) {
        viewModelScope.launch {
            when (val result = trashRunner.undoVault(token)) {
                is Outcome.Success -> relayoutMutex.withLock { keepAnchor() }
                is Outcome.Failure -> outbox.trySend(AllMessage.Failed(result.error))
            }
        }
    }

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
                handle(trashRunner.trash(ids))
            } finally {
                trashing = false
            }
        }
    }

    /**
     * Creates a manual collection from the pinned selection and reports it only after the catalog
     * has the row. Select-all is resolved off Main, exactly like trash, so a 12 000-photo result
     * cannot freeze the sheet. The media is never moved or copied.
     */
    fun createCollection(
        name: String,
        snapshot: SelectionSnapshot,
        layout: TimelineLayout,
        selectionToken: Long,
    ) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || collectionBusy) return
        collectionBusy = true
        viewModelScope.launch {
            try {
                val ids = resolve(snapshot, layout)
                if (ids.isEmpty()) {
                    outbox.trySend(AllMessage.Failed(LumaError.NotFound))
                    return@launch
                }
                when (val result = collections.createManual(trimmed, ids)) {
                    is Outcome.Success -> {
                        outbox.trySend(
                            AllMessage.CollectionCreated(result.value, trimmed, ids.size)
                        )
                        collectionCreated.tryEmit(
                            CreatedCollection(result.value, trimmed, ids.size, selectionToken)
                        )
                    }
                    is Outcome.Failure -> outbox.trySend(AllMessage.Failed(result.error))
                }
            } finally {
                collectionBusy = false
            }
        }
    }

    /** Adds [snapshot] to an existing collection; already-present photos are ignored. */
    fun addSelectionToCollection(
        collection: MediaCollection,
        snapshot: SelectionSnapshot,
        layout: TimelineLayout,
        selectionToken: Long,
    ) {
        if (collectionBusy) return
        collectionBusy = true
        viewModelScope.launch {
            try {
                val ids = resolve(snapshot, layout)
                if (ids.isEmpty()) {
                    outbox.trySend(AllMessage.Failed(LumaError.NotFound))
                    return@launch
                }
                when (val result = collections.add(collection.id, ids)) {
                    is Outcome.Success -> {
                        outbox.trySend(
                            AllMessage.AddedToCollection(ids.size, collection.name, result.value)
                        )
                        collectionCreated.tryEmit(
                            CreatedCollection(
                                collection.id,
                                collection.name,
                                ids.size,
                                selectionToken,
                            )
                        )
                    }
                    is Outcome.Failure -> outbox.trySend(AllMessage.Failed(result.error))
                }
            } finally {
                collectionBusy = false
            }
        }
    }

    /** Result of the system consent dialog for [ticket]. */
    fun onConsentResult(ticket: Long, granted: Boolean) {
        viewModelScope.launch { handle(trashRunner.onConsent(ticket, granted)) }
    }

    /** The user tapped Undo on a trash snackbar. */
    internal fun undo(message: AllMessage) {
        when (message) {
            is AllMessage.Trashed -> {
                val token = message.undo ?: return
                viewModelScope.launch {
                    when (val outcome = trashRunner.undoTrash(token)) {
                        is Outcome.Success -> refreshTimeline()
                        is Outcome.Failure -> outbox.trySend(AllMessage.Failed(outcome.error))
                    }
                }
            }
            is AllMessage.MovedToLocked -> message.undo?.let(::undoVault)
            is AllMessage.CollectionCreated ->
                viewModelScope.launch {
                    when (val outcome = collections.delete(message.id)) {
                        is Outcome.Success -> Unit
                        is Outcome.Failure -> outbox.trySend(AllMessage.Failed(outcome.error))
                    }
                }
            is AllMessage.AddedToCollection ->
                message.undo?.let { token ->
                    viewModelScope.launch {
                        when (val outcome = collections.undo(token)) {
                            is Outcome.Success -> Unit
                            is Outcome.Failure -> outbox.trySend(AllMessage.Failed(outcome.error))
                        }
                    }
                }
            else -> Unit
        }
    }

    private suspend fun handle(outcome: PhotoActionOutcome) {
        when (outcome) {
            is PhotoActionOutcome.NeedsConsent -> consentChannel.send(outcome.request)
            else -> {
                // The repository may have optimistically hidden rows (or rolled them back).
                // Re-snapshot after every terminal outcome so the grid matches the catalog.
                refreshTimeline()
                outcome.toMessage()?.let { outbox.trySend(it) }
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
                val block = timelineForSurface.block(layout, start, RESOLVE_PAGE, previous = null)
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
                        // A mutation (a photo left, a day changed) must settle even under a viewer:
                        // the covered grid has to be right when it comes back. These are rare.
                        v.hasMutationsSince(snapshotVersion) -> keepAnchor()
                        !v.hasInsertsSince(snapshotVersion) -> Unit
                        // Pure inserts while All is covered by the viewer or another route are
                        // deferred: reloading three blocks, swapping the layout and scrolling a
                        // grid nobody can see competes with the viewer's flight and decode. The
                        // pending flag publishes from attach(), from the next idle, or from the
                        // bounded retry - whichever comes first.
                        c == null || c.isInteracting() -> stageNewItems()
                        window.layout.mediaCount == 0 || c.isAtTop() ->
                            publish(null, 0, toTop = true, deferInsert = true)
                        else -> keepAnchor(deferInsert = true)
                    }
                }
                delay(COALESCE)
            }
        }
        viewModelScope.launch {
            // Locked photos move in and out without a MediaStore sync, so the vault's own count
            // is the relayout signal. Every surface's ViewModel collects it: the move changes the
            // library timeline (the row leaves All) and the locked timeline (it arrives) at once,
            // and the surface that is behind another route must already be right when it returns.
            // A move started in the viewer over All still has to take the photo out of the grid
            // underneath. The first value describes the layout we already read.
            var first = true
            vault.observeCount().collect {
                if (first) {
                    first = false
                    return@collect
                }
                relayoutMutex.withLock { keepAnchor() }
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
            trash.observeCount().collect { count ->
                trashCountState.value = count
                if (first) {
                    first = false
                    return@collect
                }
                relayoutMutex.withLock { keepAnchor() }
            }
        }
    }

    private suspend fun keepAnchor(deferInsert: Boolean = false) {
        val current = controller?.anchor() ?: detachedAnchor
        publish(
            current?.anchor,
            current?.offsetPx ?: controller?.headerOffsetPx() ?: 0,
            toTop = current == null,
            deferInsert = deferInsert,
        )
    }

    /** Snapshot the catalog, pre-load around the anchor, then swap and position in one frame. */
    private suspend fun publish(
        anchor: TimelineAnchor?,
        offsetPx: Int,
        toTop: Boolean,
        deferInsert: Boolean = false,
    ) {
        val active = controller
        val position = active?.anchor()
        val headerOffset = active?.headerOffsetPx()
        val version = sync.version.value.counter
        val next = timelineForSurface.layout(sort)
        val ordinal = if (anchor != null && !toTop) timeline.ordinalOf(next, anchor) else 0
        val published = window.replace(next, ordinal) {
            !deferInsert ||
                (active != null && controller === active && !active.isInteracting() &&
                    active.anchor() == position && active.headerOffsetPx() == headerOffset)
        }
        if (!published) {
            stageNewItems()
            // The gesture may already have ended during the read. In that case its idle event
            // preceded this pending flag; retry from the latest anchor rather than waiting again.
            onGridIdle()
            return
        }
        snapshotVersion = version
        newItemsPending = false
        traceSection("All.position") {
            val target =
                if (next.mediaCount == 0) 0 to 0
                else if (toTop) 0 to offsetPx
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
    private val NEW_ITEMS_RETRY = 350.milliseconds
    private val NEW_ITEMS_RETRY_MAX = 2.seconds
        private const val RESOLVE_PAGE = 1_000
    }
}
