package app.luma.feature.folders

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.CatalogVersion
import app.luma.core.data.LibraryStatus
import app.luma.core.data.LibrarySync
import app.luma.core.data.MediaRepository
import app.luma.core.data.api.CollectionsRepository
import app.luma.core.data.api.DeviceStorage
import app.luma.core.data.api.DeviceStorageSource
import app.luma.core.data.api.FoldersRepository
import app.luma.core.data.api.IndexingControl
import app.luma.core.data.api.IndexingStatusSource
import app.luma.core.data.api.SearchRepository
import app.luma.core.data.api.TrashRepository
import app.luma.core.data.api.WriteAttempt
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.PrefetchHandle
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailPipeline
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.ThumbnailResult
import app.luma.core.model.Capabilities
import app.luma.core.model.CollectionId
import app.luma.core.model.CollectionKind
import app.luma.core.model.DateSource
import app.luma.core.model.Folder
import app.luma.core.model.FolderId
import app.luma.core.model.FolderSummary
import app.luma.core.model.IndexingStatus
import app.luma.core.model.MediaAccessLevel
import app.luma.core.model.MediaCollection
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.MediaSort
import app.luma.core.model.MoveEvent
import app.luma.core.model.MovePlan
import app.luma.core.model.Progress
import app.luma.core.model.SearchCoverage
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchResult
import app.luma.core.model.SearchSuggestion
import app.luma.core.model.SourceId
import app.luma.core.model.SourceKind
import app.luma.core.model.TimelineItem
import app.luma.core.model.TrashItem
import app.luma.core.model.UndoToken
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

// Test doubles for :feature:folders. In-memory, deterministic, and recording, so tests assert what
// the ViewModels asked the repositories to do without a database.

internal val ALL_CAPS: Capabilities =
    Capabilities.Read +
        Capabilities.Thumbnail +
        Capabilities.Export +
        Capabilities.Write +
        Capabilities.Rename +
        Capabilities.Move +
        Capabilities.Trash +
        Capabilities.Delete

internal fun folderSummary(
    id: Long,
    name: String,
    count: Int = 12,
    sourceId: Long = 1,
    sourceLabel: String = "Internal",
    parent: String? = "DCIM",
    pinned: Boolean = false,
    pinOrder: Int = 0,
    excluded: Boolean = false,
    noMedia: Boolean = false,
    available: Boolean = true,
    lastSeen: Long? = null,
    customLabel: String? = null,
    kind: SourceKind = SourceKind.MediaStore,
    caps: Capabilities = ALL_CAPS,
    cover: Long? = id * 1000,
): FolderSummary =
    FolderSummary(
        folder =
            Folder(
                id = FolderId(id),
                sourceId = SourceId(sourceId),
                relativePath = (parent?.let { "$it/" } ?: "") + name,
                displayName = name,
                itemCount = count,
                coverMediaId = cover?.let { MediaId(it) },
                latestSortTimeMillis = 1_000_000L - id,
            ),
        sourceKind = kind,
        sourceLabel = sourceLabel,
        parentLabel = parent,
        customLabel = customLabel,
        pinned = pinned,
        pinOrder = pinOrder,
        excluded = excluded,
        hiddenByNoMedia = noMedia,
        available = available,
        lastSeenMillis = lastSeen,
        capabilities = caps,
    )

internal fun timelineItem(id: Long, kind: MediaKind = MediaKind.Image): TimelineItem =
    TimelineItem(
        id = MediaId(id),
        uri = "content://media/external/images/media/$id",
        kind = kind,
        durationMillis = if (kind == MediaKind.Video) 12_000L else 0L,
        revision = 1L,
        orientationDegrees = 0,
        sortKey = 10_000_000L - id,
        day = 19_000,
    )

internal fun mediaCollection(
    id: Long,
    name: String,
    count: Int = 5,
    pinned: Boolean = false,
): MediaCollection =
    MediaCollection(
        id = CollectionId(id),
        kind = CollectionKind.Manual,
        name = name,
        itemCount = count,
        coverMediaId = MediaId(id * 100),
        coverPinned = false,
        createdAtMillis = 1L,
        updatedAtMillis = 2L,
        query = null,
        pinned = pinned,
    )

internal fun trashItem(id: Long, daysLeft: Int, now: Long): TrashItem =
    TrashItem(
        mediaId = MediaId(id),
        sourceId = SourceId(1),
        uri = "content://media/external/images/media/$id",
        displayName = "IMG_$id.jpg",
        kind = MediaKind.Image,
        revision = 1L,
        orientationDegrees = 0,
        durationMillis = 0L,
        originalRelativePath = "DCIM/Camera",
        trashedAtMillis = now - (30 - daysLeft) * DAY_MILLIS,
        expiresAtMillis = now + daysLeft * DAY_MILLIS - 1_000L,
    )

internal fun movePlan(
    items: List<MediaId>,
    copy: Boolean = false,
    cross: Boolean = false,
    conflicts: Int = 0,
    blocked: String? = null,
    movable: Int = items.size,
): MovePlan =
    MovePlan(
        items = items,
        destinationSourceId = SourceId(1),
        destinationRelativePath = "Pictures/Goa",
        copy = copy,
        movableCount = movable,
        nameConflicts = conflicts,
        bytesRequired = 4_000_000L,
        bytesAvailable = 90_000_000_000L,
        crossProvider = cross,
        destinationSupportsTrash = true,
        blockedReason = blocked,
    )

internal class FakeFolders(
    initial: List<FolderSummary>,
    media: Map<Long, List<TimelineItem>> = emptyMap(),
) : FoldersRepository {
    private val media = media.toMutableMap()
    val all = MutableStateFlow(initial)

    fun setMedia(folderId: Long, count: Int) {
        media[folderId] = (1L..count).map { timelineItem(folderId * 10_000 + it) }
    }

    val planned = mutableListOf<MovePlan>()
    val executed = mutableListOf<MovePlan>()

    /** Ids the folder no longer contains (a fixture "write" removed them). */
    val removed = HashSet<Long>()

    /** Items that fail when executing (reported as `failed`). */
    var failIds: Set<MediaId> = emptySet()
    var planFailure: LumaError? = null
    var plan: (List<MediaId>, Boolean) -> MovePlan = { ids, copy -> movePlan(ids, copy) }

    override fun observeFolders(): Flow<List<FolderSummary>> = all

    override fun observeFolder(id: FolderId): Flow<FolderSummary?> = all.map { list ->
        list.firstOrNull { it.folder.id == id }
    }

    override suspend fun mediaPage(
        id: FolderId,
        sort: MediaSort,
        after: TimelineItem?,
        limit: Int,
    ): List<TimelineItem> {
        val list = media[id.value].orEmpty().filterNot { it.id.value in removed }
        val start = if (after == null) 0 else list.indexOfFirst { it.id == after.id } + 1
        return list.drop(start).take(limit)
    }

    private fun mutate(id: FolderId, change: (FolderSummary) -> FolderSummary): Outcome<Unit> {
        all.update { list -> list.map { if (it.folder.id == id) change(it) else it } }
        return Outcome.Success(Unit)
    }

    override suspend fun setPinned(id: FolderId, pinned: Boolean) =
        mutate(id) { it.copy(pinned = pinned) }

    override suspend fun reorderPinned(ordered: List<FolderId>): Outcome<Unit> =
        Outcome.Success(Unit)

    override suspend fun setExcluded(id: FolderId, excluded: Boolean) =
        mutate(id) { it.copy(excluded = excluded) }

    override suspend fun setIndexed(id: FolderId, indexed: Boolean) =
        mutate(id) { it.copy(indexed = indexed) }

    override suspend fun setCustomLabel(id: FolderId, label: String?) =
        mutate(id) { it.copy(customLabel = label) }

    override suspend fun planMove(
        items: List<MediaId>,
        destinationSourceId: SourceId,
        destinationRelativePath: String,
        copy: Boolean,
    ): Outcome<MovePlan> {
        planFailure?.let {
            return Outcome.Failure(it)
        }
        val p =
            plan(items, copy)
                .copy(
                    destinationSourceId = destinationSourceId,
                    destinationRelativePath = destinationRelativePath,
                )
        planned += p
        return Outcome.Success(p)
    }

    override fun executeMove(plan: MovePlan): Flow<MoveEvent> = flow {
        executed += plan
        emit(MoveEvent.Running(Progress(1, plan.items.size.toLong())))
        val failed = plan.items.filter { it in failIds }
        val moved = plan.items - failed.toSet()
        emit(MoveEvent.Done(moved, failed, UndoToken(77)))
    }
}

internal class FakeCollections(initial: List<MediaCollection> = emptyList()) :
    CollectionsRepository {
    val all = MutableStateFlow(initial)
    val added = mutableListOf<Pair<CollectionId, List<MediaId>>>()
    val undone = mutableListOf<UndoToken>()
    val created = mutableListOf<Pair<String, List<MediaId>>>()
    var members: Map<Long, List<TimelineItem>> = emptyMap()
    var lastSort: MediaSort? = null

    override fun observeCollections(): Flow<List<MediaCollection>> = all

    override fun observeCollection(id: CollectionId): Flow<MediaCollection?> = all.map { list ->
        list.firstOrNull { it.id == id }
    }

    override fun observeCollectionsOf(mediaId: MediaId): Flow<List<CollectionId>> =
        MutableStateFlow(emptyList())

    override suspend fun mediaPage(
        id: CollectionId,
        sort: MediaSort,
        after: TimelineItem?,
        limit: Int,
    ): List<TimelineItem> {
        lastSort = sort
        val list = members[id.value].orEmpty()
        val start = if (after == null) 0 else list.indexOfFirst { it.id == after.id } + 1
        return list.drop(start).take(limit)
    }

    override suspend fun createManual(name: String, initial: List<MediaId>): Outcome<CollectionId> {
        created += name to initial
        val id = CollectionId(100L + created.size)
        all.update { it + mediaCollection(id.value, name, initial.size) }
        return Outcome.Success(id)
    }

    override suspend fun createLive(name: String, query: SearchQuery): Outcome<CollectionId> =
        Outcome.Failure(LumaError.NotFound)

    override suspend fun rename(id: CollectionId, name: String): Outcome<Unit> {
        all.update { list -> list.map { if (it.id == id) it.copy(name = name) else it } }
        return Outcome.Success(Unit)
    }

    override suspend fun updateQuery(id: CollectionId, query: SearchQuery): Outcome<Unit> =
        Outcome.Success(Unit)

    override suspend fun setCover(id: CollectionId, cover: MediaId?): Outcome<Unit> =
        Outcome.Success(Unit)

    override suspend fun setPinned(id: CollectionId, pinned: Boolean): Outcome<Unit> {
        all.update { list -> list.map { if (it.id == id) it.copy(pinned = pinned) else it } }
        return Outcome.Success(Unit)
    }

    override suspend fun add(id: CollectionId, items: List<MediaId>): Outcome<UndoToken> {
        added += id to items
        return Outcome.Success(UndoToken(5))
    }

    override suspend fun remove(id: CollectionId, items: List<MediaId>): Outcome<UndoToken> =
        Outcome.Success(UndoToken(6))

    override suspend fun delete(id: CollectionId): Outcome<UndoToken> {
        all.update { list -> list.filterNot { it.id == id } }
        return Outcome.Success(UndoToken(7))
    }

    override suspend fun undo(token: UndoToken): Outcome<Unit> {
        undone += token
        return Outcome.Success(Unit)
    }
}

/**
 * Trash with a scripted consent flow: when [needsConsent] is set, the next write returns
 * `NeedsConsent` for ticket 9; `onConsentResult` then completes it (or reports the denial).
 */
internal class FakeTrash(private val context: Context) : TrashRepository {
    val items = MutableStateFlow<List<TrashItem>>(emptyList())

    /** Blocks the optional count only; folder and collection flows stay independent. */
    var countGate: CompletableDeferred<Unit>? = null
    var needsConsent = false
    val restored = mutableListOf<List<MediaId>>()
    val deleted = mutableListOf<List<MediaId>>()
    val trashed = mutableListOf<List<MediaId>>()
    var consentResults = mutableListOf<Pair<Long, Boolean>>()
    var emptied = false

    private fun consent(): WriteAttempt.NeedsConsent {
        val pending = PendingIntent.getActivity(context, 0, Intent(), PendingIntent.FLAG_IMMUTABLE)
        return WriteAttempt.NeedsConsent(pending.intentSender, ticket = 9L)
    }

    override fun observeTrash(): Flow<List<TrashItem>> = items

    override fun observeCount(): Flow<Int> = flow {
        countGate?.await()
        items.collect { emit(it.size) }
    }

    override suspend fun trash(ids: List<MediaId>): WriteAttempt<UndoToken> {
        if (needsConsent) {
            trashed += ids
            return consent()
        }
        trashed += ids
        return WriteAttempt.Completed(UndoToken(3))
    }

    override suspend fun restore(ids: List<MediaId>): WriteAttempt<Unit> {
        if (needsConsent) return consent().also { restored += ids }
        restored += ids
        items.update { list -> list.filterNot { it.mediaId in ids } }
        return WriteAttempt.Completed(Unit)
    }

    override suspend fun deleteForever(ids: List<MediaId>): WriteAttempt<Unit> {
        deleted += ids
        items.update { list -> list.filterNot { it.mediaId in ids } }
        return WriteAttempt.Completed(Unit)
    }

    override suspend fun empty(): WriteAttempt<Unit> {
        emptied = true
        items.value = emptyList()
        return WriteAttempt.Completed(Unit)
    }

    override suspend fun onConsentResult(ticket: Long, granted: Boolean): WriteAttempt<UndoToken?> {
        consentResults += ticket to granted
        needsConsent = false
        return if (granted) WriteAttempt.Completed(UndoToken(3))
        else WriteAttempt.Failed(LumaError.AccessRevoked)
    }

    override suspend fun undo(token: UndoToken): Outcome<Unit> = Outcome.Success(Unit)
}

internal class FakeMedia : MediaRepository {
    override suspend fun item(id: MediaId): MediaItem =
        MediaItem(
            id = id,
            sourceId = SourceId(1),
            sourceItemKey = id.value.toString(),
            uri = "content://media/external/images/media/${id.value}",
            displayName = "IMG_${id.value}.jpg",
            relativePath = "DCIM/Camera/",
            mimeType = "image/jpeg",
            kind = MediaKind.Image,
            sizeBytes = 1_000_000L,
            widthPx = 4000,
            heightPx = 3000,
            orientationDegrees = 0,
            dateTakenMillis = 1L,
            dateAddedMillis = 1L,
            dateModifiedMillis = 1L,
            sortTimeMillis = 1L,
            dateSource = DateSource.Taken,
            folderId = null,
            durationMillis = null,
            revision = 1L,
        )

    override suspend fun uris(ids: Collection<MediaId>): List<String> = ids.map {
        "content://media/external/images/media/${it.value}"
    }
}

internal class FakeSync(
    access: MediaAccessLevel = MediaAccessLevel.Full,
    unavailable: Int = 0,
    syncing: Boolean = false,
    discoveryComplete: Boolean = true,
) : LibrarySync {
    private val state =
        MutableStateFlow(LibraryStatus(access, syncing, discoveryComplete, unavailable))
    override val status: StateFlow<LibraryStatus> = state.asStateFlow()
    override val version: StateFlow<CatalogVersion> = MutableStateFlow(CatalogVersion.Initial)
    override val requestedPermissions: Array<String> = emptyArray()
    var refreshed = 0

    override fun start() = Unit

    override fun requestSync() = Unit

    override fun refreshAccess() {
        refreshed++
    }

    override suspend fun seedSynthetic(count: Int) = Unit

    override suspend fun clearSynthetic() = Unit
}

internal class FakeIndexing(status: IndexingStatus = IndexingStatus.Idle) :
    IndexingStatusSource, IndexingControl {
    private val state = MutableStateFlow(status)
    override val status: StateFlow<IndexingStatus> = state
    var resumed = 0

    /** The control outcome the screen's resume event reports. */
    var resumeOutcome: Outcome<Unit> = Outcome.Success(Unit)

    fun set(value: IndexingStatus) {
        state.value = value
    }

    override suspend fun finishNow(): Outcome<Unit> = Outcome.Success(Unit)

    override suspend fun pause(): Outcome<Unit> = Outcome.Success(Unit)

    override suspend fun resume(): Outcome<Unit> {
        resumed++
        return resumeOutcome
    }
}

internal class FakeSearchCoverage(private val coverageFlow: Flow<SearchCoverage>) :
    SearchRepository {
    override fun search(query: SearchQuery): Flow<SearchResult> = emptyFlow()

    override fun suggestions(prefix: String): Flow<List<SearchSuggestion>> = flowOf(emptyList())

    override fun observeCoverage(): Flow<SearchCoverage> = coverageFlow

    override fun observeRecent(): Flow<List<SearchQuery>> = flowOf(emptyList())

    override suspend fun recordRecent(query: SearchQuery): Outcome<Unit> = Outcome.Success(Unit)

    override suspend fun clearRecent(): Outcome<Unit> = Outcome.Success(Unit)

    override fun prewarm() = Unit
}

/** A storage fact the test owns; [refresh] counts calls so resume can be asserted. */
internal class FakeStorage(initial: DeviceStorage? = null) : DeviceStorageSource {
    val state = MutableStateFlow(initial)
    override val storage: StateFlow<DeviceStorage?> = state
    var refreshed = 0

    override suspend fun refresh() {
        refreshed++
    }
}

internal class FakeActivity(initial: List<FileActivity> = emptyList()) : FileActivitySource {
    val list = MutableStateFlow(initial)
    val finished = mutableListOf<Long>()

    override fun observeRecent(limit: Int): Flow<List<FileActivity>> = list

    override suspend fun finish(id: Long): Outcome<Unit> {
        finished += id
        return Outcome.Success(Unit)
    }
}

/** Solid-colour thumbnails, available immediately (no gating), so snapshots are deterministic. */
internal class FakePipeline : ThumbnailPipeline {
    private val colors =
        intArrayOf(0xFFF2A97E.toInt(), 0xFFB9CBD6.toInt(), 0xFF8C6D52.toInt(), 0xFFE7CBA9.toInt())

    override fun peek(key: ThumbnailKey, widthPx: Int, heightPx: Int): Bitmap? = null

    override suspend fun load(request: ThumbnailRequest): ThumbnailResult {
        val b = Bitmap.createBitmap(request.widthPx, request.heightPx, Bitmap.Config.ARGB_8888)
        b.eraseColor(colors[(request.key.mediaId.value % colors.size).toInt()])
        return ThumbnailResult.Ready(b, false)
    }

    override fun prefetch(requests: List<ThumbnailRequest>) = PrefetchHandle {}

    override fun reprioritize(
        key: ThumbnailKey,
        widthPx: Int,
        heightPx: Int,
        priority: LoadPriority,
    ) = Unit

    override fun setInteracting(active: Boolean) = Unit

    override fun onTrimMemory(level: Int) = Unit

    override fun purgeSecure() = Unit
}
