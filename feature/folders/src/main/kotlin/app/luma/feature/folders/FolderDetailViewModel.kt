package app.luma.feature.folders

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.luma.core.common.Outcome
import app.luma.core.data.MediaRepository
import app.luma.core.data.api.CollectionsRepository
import app.luma.core.data.api.FoldersRepository
import app.luma.core.data.api.TrashRepository
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.model.CollectionId
import app.luma.core.model.FolderId
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaCollection
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineItem
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.collections.immutable.PersistentList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the detail grid is showing. Ids only, so it is trivially saveable. */
public sealed interface GridSource {
    public data class OfFolder(val id: FolderId) : GridSource

    public data class OfCollection(val id: CollectionId) : GridSource
}

/** The header's subject, observed (name, count, availability, capabilities). */
public sealed interface DetailHeader {
    public data object Loading : DetailHeader

    /** The folder or collection no longer exists (removed by another app, or deleted). */
    public data object Missing : DetailHeader

    public data class OfFolder(val summary: FolderSummary) : DetailHeader

    public data class OfCollection(val collection: MediaCollection) : DetailHeader
}

/**
 * The loaded part of a folder, as one immutable value. [items] only ever grows at the end (or
 * shrinks when items leave), so keys (media ids) stay stable and the grid never re-anchors.
 */
@Immutable
public class GridItems(
    public val items: PersistentList<TimelineItem>,
    public val endReached: Boolean,
    public val loading: Boolean,
) {
    public companion object {
        public val Empty: GridItems =
            GridItems(persistentListOf(), endReached = false, loading = false)
    }
}

/**
 * Folder detail and collection detail share one ViewModel: a keyset-paged grid of media, the
 * selection actions (trash with consent, remove from collection, organize) and the header.
 *
 * Threading: every repository call is main-safe (see the contracts); this class only schedules.
 * Paging is incremental and `loadMore` is idempotent while a page is in flight.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
public class FolderDetailViewModel(
    private val folders: FoldersRepository,
    private val collections: CollectionsRepository,
    trash: TrashRepository,
    private val media: MediaRepository,
    public val thumbnails: ThumbnailPipeline,
) : ViewModel(), FolderMessageSource {
    private val source = MutableStateFlow<GridSource?>(null)
    private val headerState = MutableStateFlow<DetailHeader>(DetailHeader.Loading)
    public val header: StateFlow<DetailHeader> = headerState

    public var items: GridItems by mutableStateOf(GridItems.Empty)
        private set

    public var sort: MediaSort by mutableStateOf(MediaSort.Taken)
        private set

    private val coordinator = TrashCoordinator(trash)
    private var loadJob: Job? = null
    private var reloadJob: Job? = null
    private val pageMutex = Mutex()
    private var refreshPending = false

    private val outbox = Channel<FolderMessage>(Channel.BUFFERED)
    override val messages: Flow<FolderMessage> = outbox.receiveAsFlow()

    private val consentChannel = Channel<PendingConsent>(Channel.BUFFERED)

    /** System consent dialogs to launch. Collected by the screen; one at a time. */
    public val consentRequests: Flow<PendingConsent> = consentChannel.receiveAsFlow()

    /**
     * Set when a retry or an interrupted undo wants a subset kept selected. Consumed by the screen.
     */
    public var restoreSelection: LongArray? by mutableStateOf(null)
        private set

    internal val organize: OrganizeController =
        OrganizeController(
            folders = folders,
            collections = collections,
            scope = viewModelScope,
            resolve = this::resolve,
            origin = this::moveOrigin,
            emit = { outbox.trySend(it) },
            onMoved = this::removeLocally,
            onKeepSelection = { restoreSelection = it },
        )

    /** Collections for the chooser; observed only while the chooser is collected. */
    public val collectionList: StateFlow<List<MediaCollection>> =
        collections
            .observeCollections()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Move/copy destinations; observed only while the destination sheet is collected. */
    public val destinationList: StateFlow<List<FolderSummary>> =
        folders
            .observeFolders()
            .map { all -> all.filter { it.available && !it.excluded } }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * True while a screen shows this page. Starts true so a detached ViewModel (a test, or the
     * frame before the screen's first effect) still resolves its header; the screen clears it on
     * dispose. A page kept warm by the entry cache is then silent: it must not keep observing
     * catalog counts and reloading its grid behind the page the user is on.
     */
    private val visible = MutableStateFlow(true)
    private var lastHeaderForReload: DetailHeader? = null

    init {
        viewModelScope.launch {
            visible
                .flatMapLatest { on ->
                    if (!on) {
                        emptyFlow()
                    } else {
                        source
                            .flatMapLatest { src ->
                                when (src) {
                                    null -> flowOf(DetailHeader.Loading)
                                    is GridSource.OfFolder ->
                                        folders.observeFolder(src.id).map { s ->
                                            if (s == null) DetailHeader.Missing
                                            else DetailHeader.OfFolder(s)
                                        }
                                    is GridSource.OfCollection ->
                                        collections.observeCollection(src.id).map { c ->
                                            if (c == null) DetailHeader.Missing
                                            else DetailHeader.OfCollection(c)
                                        }
                                }
                            }
                            .distinctUntilChanged()
                    }
                }
                .collect { next ->
                    val prev = lastHeaderForReload ?: headerState.value
                    lastHeaderForReload = next
                    headerState.value = next
                    // Discovery commits arrive in batches. A growing folder re-reads its whole
                    // loaded extent; coalesce the burst instead of doing that at every tick.
                    if (changedUnderUs(prev, next)) scheduleReload()
                }
        }
    }

    public fun onScreenVisible() {
        visible.value = true
        if (refreshPending) startRefresh(coalesce = false)
    }

    public fun onScreenHidden() {
        visible.value = false
        if (reloadJob?.isActive == true) refreshPending = true
        reloadJob?.cancel()
        reloadJob = null
    }

    /** Points the screen at [next]. Idempotent; switching resets paging and pending retries. */
    public fun load(next: GridSource) {
        if (source.value == next) return
        loadJob?.cancel()
        reloadJob?.cancel()
        reloadJob = null
        refreshPending = false
        lastHeaderForReload = null
        headerState.value = DetailHeader.Loading
        items = GridItems.Empty
        // A kept selection from a failed move belongs to the previous folder; restoring those ids
        // in a different folder would select unrelated photos.
        restoreSelection = null
        source.value = next
        loadMore()
    }

    public fun updateSort(next: MediaSort) {
        if (next == sort) return
        sort = next
        loadJob?.cancel()
        reloadJob?.cancel()
        reloadJob = null
        refreshPending = false
        items = GridItems.Empty
        loadMore()
    }

    /** Appends the next page. Called by the grid when the last visible index nears the end. */
    public fun loadMore() {
        val src = source.value ?: return
        if (items.endReached || loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            pageMutex.withLock {
                val current = items
                if (current.endReached) return@withLock
                items = GridItems(current.items, current.endReached, loading = true)
                val limit = if (current.items.isEmpty()) FIRST_PAGE else PAGE
                val page = fetch(src, current.items.lastOrNull(), limit)
                val latest = items
                items = GridItems(latest.items.addAll(page), page.size < limit, loading = false)
            }
        }
    }

    /** Re-reads what is loaded after the catalog changed, swapping once so nothing flickers. */
    private fun reload() {
        // A user mutation supersedes stale reads immediately. Catalog notifications use the
        // non-cancelling worker below so a busy catalog can never starve a first page or refresh.
        loadJob?.cancel()
        reloadJob?.cancel()
        reloadJob = null
        refreshPending = true
        startRefresh(coalesce = false)
    }

    /** One fixed admission window, one running read and at most one trailing refresh. */
    private fun scheduleReload() {
        refreshPending = true
        startRefresh(coalesce = true)
    }

    private fun startRefresh(coalesce: Boolean) {
        if (!visible.value || reloadJob?.isActive == true) return
        reloadJob = viewModelScope.launch {
            if (coalesce) delay(RELOAD_COALESCE_MS)
            while (visible.value && refreshPending) {
                refreshPending = false
                reReadLoaded()
                if (refreshPending) delay(RELOAD_COALESCE_MS)
            }
        }
    }

    private suspend fun reReadLoaded() = pageMutex.withLock {
        val src = source.value ?: return@withLock
        val want = maxOf(items.items.size, FIRST_PAGE)
        val out = persistentListOf<TimelineItem>().builder()
        var after: TimelineItem? = null
        var end = false
        while (out.size < want && !end) {
            val limit = minOf(PAGE, want - out.size)
            val page = fetch(src, after, limit)
            out.addAll(page)
            after = page.lastOrNull()
            end = page.size < limit
        }
        items = GridItems(out.build(), end, loading = false)
    }

    private suspend fun fetch(
        src: GridSource,
        after: TimelineItem?,
        limit: Int,
    ): List<TimelineItem> =
        when (src) {
            is GridSource.OfFolder -> folders.mediaPage(src.id, sort, after, limit)
            is GridSource.OfCollection -> collections.mediaPage(src.id, sort, after, limit)
        }

    private fun removeLocally(ids: List<MediaId>) {
        if (ids.isEmpty()) return
        val gone = HashSet<Long>(ids.size * 2)
        for (id in ids) gone.add(id.value)
        val current = items
        items =
            GridItems(
                current.items.removeAll { it.id.value in gone },
                current.endReached,
                current.loading,
            )
        // A read admitted before this mutation must not put removed photos back into the grid.
        // Trashing the last loaded item leaves an empty grid with a page still believed to
        // exist; without a grid there is no paging effect to fetch it, so the screen would sit on
        // a skeleton forever. Re-read the (now empty) extent so endReached becomes true.
        if (reloadJob?.isActive == true || (items.items.isEmpty() && !items.endReached)) reload()
    }

    /** Concrete ids for a selection. An inverted "select all" pages the whole folder once. */
    internal suspend fun resolve(snapshot: SelectionSnapshot): List<MediaId> {
        if (!snapshot.allSelected) return snapshot.ids.map { MediaId(it) }
        val src = source.value ?: return emptyList()
        val excluded = HashSet<Long>(snapshot.ids.size * 2)
        for (id in snapshot.ids) excluded.add(id)
        val out = ArrayList<MediaId>(snapshot.count.coerceAtLeast(16))
        var after: TimelineItem? = null
        while (true) {
            val page = fetch(src, after, RESOLVE_PAGE)
            for (item in page) if (item.id.value !in excluded) out.add(item.id)
            if (page.size < RESOLVE_PAGE) break
            after = page.last()
        }
        return out
    }

    private fun moveOrigin(): MoveOrigin? =
        (headerState.value as? DetailHeader.OfFolder)?.summary?.let {
            MoveOrigin(it.folder.sourceId, it.folder.relativePath)
        }

    public fun consumeRestoredSelection() {
        restoreSelection = null
    }

    // Selection actions -----------------------------------------------------------------------

    internal fun trash(snapshot: SelectionSnapshot) {
        viewModelScope.launch {
            val ids = resolve(snapshot)
            if (ids.isEmpty()) return@launch
            handle(coordinator.trash(ids), ids)
        }
    }

    /** Result of the system consent dialog for [ticket]. */
    public fun onConsentResult(ticket: Long, granted: Boolean) {
        viewModelScope.launch { handle(coordinator.onConsent(ticket, granted), null) }
    }

    private suspend fun handle(result: TrashResult, ids: List<MediaId>?) {
        when (result) {
            is TrashResult.NeedsConsent -> consentChannel.send(result.request)
            is TrashResult.Done -> {
                // Trashed items leave the grid at once (optimistic); the catalog confirms later.
                if (result.op == TrashOp.Trash) {
                    if (ids != null) removeLocally(ids) else reload()
                }
                result.toMessage()?.let { outbox.trySend(it) }
            }
            else -> result.toMessage()?.let { outbox.trySend(it) }
        }
    }

    internal fun removeFromCollection(snapshot: SelectionSnapshot) {
        val src = source.value as? GridSource.OfCollection ?: return
        val name = (headerState.value as? DetailHeader.OfCollection)?.collection?.name.orEmpty()
        viewModelScope.launch {
            val ids = resolve(snapshot)
            when (val out = collections.remove(src.id, ids)) {
                is Outcome.Success -> {
                    removeLocally(ids)
                    outbox.trySend(FolderMessage.RemovedFromCollection(ids.size, name, out.value))
                }
                is Outcome.Failure -> outbox.trySend(FolderMessage.Failed(out.error))
            }
        }
    }

    /** Content URIs for the share sheet. Hidden or unknown ids are skipped by the repository. */
    internal suspend fun shareUris(snapshot: SelectionSnapshot): List<String> =
        media.uris(resolve(snapshot))

    // Folder and collection actions ---------------------------------------------------------

    public fun setPinned(pinned: Boolean) {
        when (val src = source.value) {
            is GridSource.OfFolder ->
                viewModelScope.launch { report(folders.setPinned(src.id, pinned)) }
            is GridSource.OfCollection ->
                viewModelScope.launch { report(collections.setPinned(src.id, pinned)) }
            null -> Unit
        }
    }

    public fun excludeFolder() {
        val src = source.value as? GridSource.OfFolder ?: return
        val name = (headerState.value as? DetailHeader.OfFolder)?.summary?.label.orEmpty()
        viewModelScope.launch {
            if (report(folders.setExcluded(src.id, true))) {
                outbox.trySend(FolderMessage.Excluded(src.id.value, name))
            }
        }
    }

    public fun showFolderAgain() {
        val src = source.value as? GridSource.OfFolder ?: return
        viewModelScope.launch { report(folders.setExcluded(src.id, false)) }
    }

    public fun renameCollection(name: String) {
        val src = source.value as? GridSource.OfCollection ?: return
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch { report(collections.rename(src.id, trimmed)) }
    }

    public fun deleteCollection(onDeleted: () -> Unit) {
        val src = source.value as? GridSource.OfCollection ?: return
        val name = (headerState.value as? DetailHeader.OfCollection)?.collection?.name.orEmpty()
        viewModelScope.launch {
            when (val out = collections.delete(src.id)) {
                is Outcome.Success -> {
                    outbox.trySend(FolderMessage.CollectionDeleted(name, out.value))
                    onDeleted()
                }
                is Outcome.Failure -> outbox.trySend(FolderMessage.Failed(out.error))
            }
        }
    }

    override fun undo(message: FolderMessage) {
        viewModelScope.launch {
            when (message) {
                is FolderMessage.Trashed -> message.undo?.let { report(coordinator.undo(it)) }
                is FolderMessage.AddedToCollection -> report(collections.undo(message.undo))
                is FolderMessage.RemovedFromCollection -> {
                    if (report(collections.undo(message.undo))) reload()
                }
                is FolderMessage.CollectionDeleted -> report(collections.undo(message.undo))
                is FolderMessage.Excluded -> showFolderAgain()
                is FolderMessage.Moved -> organize.undoLastMove()
                else -> Unit
            }
        }
    }

    private fun report(outcome: Outcome<*>): Boolean =
        when (outcome) {
            is Outcome.Success -> true
            is Outcome.Failure -> {
                outbox.trySend(FolderMessage.Failed(outcome.error))
                false
            }
        }

    private companion object {
        const val FIRST_PAGE = 120
        const val PAGE = 256
        const val RESOLVE_PAGE = 1000

        /** Fixed coalescing window; continuing writes never restart it or cancel an admitted read. */
        const val RELOAD_COALESCE_MS = 500L

        /** Reload only when the folder's contents changed, not for every preference toggle. */
        fun changedUnderUs(prev: DetailHeader, next: DetailHeader): Boolean =
            when {
                prev is DetailHeader.OfFolder && next is DetailHeader.OfFolder ->
                    prev.summary.folder.itemCount != next.summary.folder.itemCount ||
                        prev.summary.folder.latestSortTimeMillis !=
                            next.summary.folder.latestSortTimeMillis
                prev is DetailHeader.OfCollection && next is DetailHeader.OfCollection ->
                    prev.collection.itemCount != next.collection.itemCount ||
                        prev.collection.updatedAtMillis != next.collection.updatedAtMillis
                else -> false
            }
    }
}
