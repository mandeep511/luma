package app.luma.core.data.library

import androidx.room3.withWriteTransaction
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.FoldersRepository
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.search.FlatVectorIndex
import app.luma.core.data.toItem
import app.luma.core.data.util.bindChunks
import app.luma.core.data.util.guarded
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.FolderSummaryRow
import app.luma.core.database.dao.TimelineRow
import app.luma.core.database.model.FolderPrefsEntity
import app.luma.core.database.model.MediaEntity
import app.luma.core.media.MediaPaths
import app.luma.core.media.mediastore.MediaStoreWriter
import app.luma.core.model.Capabilities
import app.luma.core.model.CoverImage
import app.luma.core.model.Folder
import app.luma.core.model.FolderId
import app.luma.core.model.FolderSummary
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.MoveEvent
import app.luma.core.model.MovePlan
import app.luma.core.model.SourceAccess
import app.luma.core.model.SourceId
import app.luma.core.model.SourceKind
import app.luma.core.model.TimelineItem
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * Physical folders from the catalog's trigger-maintained `folders` rows plus `folder_prefs`.
 * Observing never walks storage and never counts rows. Excluding a folder flips the Excluded bit on
 * its rows (one index range), which removes them from All, Search and the semantic index's
 * visibility bitmap in the same transaction.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogFoldersRepository(
    private val db: LumaDatabase,
    private val writer: MediaStoreWriter,
    private val moves: MoveEngine,
    private val ml: MlGateway,
    private val index: FlatVectorIndex,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
    @Dispatcher(LumaDispatcher.Default) private val compute: CoroutineDispatcher,
) : FoldersRepository {
    private val folderDao = db.folderDao()
    private val mediaDao = db.mediaDao()
    private val sourceDao = db.sourceDao()
    private val peopleDao = db.peopleDao()

    override fun observeFolders(): Flow<List<FolderSummary>> =
        folderDao
            .observeSummaries()
            .map { rows -> rows.map { it.toModel() } }
            .distinctUntilChanged()
            .flowOn(compute)

    override fun observeFolder(id: FolderId): Flow<FolderSummary?> =
        folderDao
            .observeSummary(id.value)
            .map { it?.toModel() }
            .distinctUntilChanged()
            .flowOn(compute)

    override suspend fun mediaPage(
        id: FolderId,
        sort: MediaSort,
        after: TimelineItem?,
        limit: Int,
    ): List<TimelineItem> =
        withContext(io) {
            mediaDao.timeline(PageSql.folder(id.value, sort, after, limit)).map(TimelineRow::toItem)
        }

    override suspend fun setPinned(id: FolderId, pinned: Boolean): Outcome<Unit> =
        withContext(io) {
            guarded {
                db.withWriteTransaction {
                    val current = folderDao.prefs(id.value) ?: defaults(id.value)
                    if (current.pinned != pinned) {
                        val order = if (pinned) folderDao.maxPinOrder() + 1 else 0
                        folderDao.upsertPrefs(current.copy(pinned = pinned, pinOrder = order))
                    }
                }
            }
        }

    override suspend fun reorderPinned(ordered: List<FolderId>): Outcome<Unit> =
        withContext(io) {
            guarded {
                db.withWriteTransaction {
                    val wanted = ordered.map { it.value }
                    val wantedSet = wanted.toHashSet()
                    val updates = ArrayList<FolderPrefsEntity>()
                    for (p in folderDao.pinned()) {
                        if (p.folderId !in wantedSet)
                            updates += p.copy(pinned = false, pinOrder = 0)
                    }
                    wanted.forEachIndexed { i, folderId ->
                        val p = folderDao.prefs(folderId) ?: defaults(folderId)
                        updates += p.copy(pinned = true, pinOrder = i + 1)
                    }
                    folderDao.upsertPrefs(updates)
                }
            }
        }

    override suspend fun setExcluded(id: FolderId, excluded: Boolean): Outcome<Unit> =
        withContext(io) {
            if (folderDao.byId(id.value) == null)
                return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                db.withWriteTransaction {
                    val current = folderDao.prefs(id.value) ?: defaults(id.value)
                    if (current.excluded != excluded) {
                        folderDao.upsertPrefs(current.copy(excluded = excluded))
                        if (excluded) mediaDao.excludeFolder(id.value)
                        else mediaDao.includeFolder(id.value)
                    }
                }
            }
        }

    override suspend fun setCustomLabel(id: FolderId, label: String?): Outcome<Unit> =
        withContext(io) {
            guarded {
                db.withWriteTransaction {
                    val current = folderDao.prefs(id.value) ?: defaults(id.value)
                    folderDao.upsertPrefs(
                        current.copy(customLabel = label?.trim()?.takeIf { it.isNotEmpty() })
                    )
                }
            }
        }

    override suspend fun setIndexed(id: FolderId, indexed: Boolean): Outcome<Unit> =
        withContext(io) {
            if (folderDao.byId(id.value) == null)
                return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                var changed = false
                db.withWriteTransaction {
                    val current = folderDao.prefs(id.value) ?: defaults(id.value)
                    if (current.indexed != indexed) {
                        changed = true
                        folderDao.upsertPrefs(current.copy(indexed = indexed))
                        // One transaction with the preference: a process death cannot leave the
                        // switch moved while People still shows the old counts/covers.
                        val affected = peopleDao.personIdsInFolder(id.value)
                        val now = System.currentTimeMillis()
                        for (chunk in affected.chunked(256)) peopleDao.refreshPersons(chunk, now)
                        peopleDao.pruneEmptyUnnamedPersons()
                    }
                }
                if (changed) {
                    // The in-memory vector bitmap is rebuilt from folder_prefs; invalidate now so
                    // the next query cannot use the previous scope.
                    index.invalidateVisibility()
                    if (indexed) {
                        // Only media without vectors costs anything: the runtime's ledger skips
                        // work already done. Page so a large folder never becomes one huge list.
                        var after = 0L
                        while (true) {
                            val page = mediaDao.indexableFolderIdsPage(id.value, after, INDEX_PAGE)
                            if (page.isEmpty()) break
                            ml.enqueueChangedMedia(page.map(::MediaId))
                            after = page.last()
                        }
                    }
                }
            }
        }

    override suspend fun planMove(
        items: List<MediaId>,
        destinationSourceId: SourceId,
        destinationRelativePath: String,
        copy: Boolean,
    ): Outcome<MovePlan> =
        withContext(io) {
            val dest =
                sourceDao.all().firstOrNull { it.id == destinationSourceId.value }
                    ?: return@withContext Outcome.Failure(LumaError.NotFound)
            val destPath = MediaPaths.normalize(destinationRelativePath).orEmpty()
            val sources = sourceDao.all().associateBy { it.id }
            val rows = items.map { it.value }.bindChunks().flatMap { mediaDao.byIds(it) }
            val movable = rows.filter { r ->
                val src = sources[r.sourceId]
                r.accessible == 1 &&
                    (r.hidden and MediaEntity.HIDDEN_TRASHED) == 0 &&
                    src != null &&
                    src.access < SourceAccess.Revoked.ordinal &&
                    src.kind == SourceKind.MediaStore.ordinal &&
                    // A move into the folder it is already in is a no-op.
                    (copy ||
                        r.sourceId != dest.id ||
                        MediaPaths.normalize(r.relativePath).orEmpty() != destPath)
            }
            val destUsable =
                dest.kind == SourceKind.MediaStore.ordinal &&
                    dest.access < SourceAccess.Revoked.ordinal
            val crossProvider = movable.any { it.sourceId != dest.id }
            val bytesRequired =
                movable.filter { copy || it.sourceId != dest.id }.sumOf { it.sizeBytes }
            val names = movable.map { it.displayName }
            val conflicts =
                if (!destUsable) 0
                else {
                    val taken = writer.existingNames(dest.locator, destPath, names)
                    val seen = HashSet<String>()
                    names.count { n ->
                        val k = n.lowercase()
                        k in taken || !seen.add(k)
                    }
                }
            val free = if (destUsable) writer.freeBytes(dest.locator) else null
            val blocked =
                when {
                    !destUsable -> "This place can't receive files right now."
                    movable.isEmpty() ->
                        "Nothing selected can be ${if (copy) "copied" else "moved"} here."
                    free != null && bytesRequired > free ->
                        "Not enough space on ${dest.displayName}."
                    else -> null
                }
            Outcome.Success(
                MovePlan(
                    items = movable.map { MediaId(it.id) },
                    destinationSourceId = destinationSourceId,
                    destinationRelativePath = destPath,
                    copy = copy,
                    movableCount = movable.size,
                    nameConflicts = conflicts,
                    bytesRequired = bytesRequired,
                    bytesAvailable = free,
                    crossProvider = crossProvider,
                    destinationSupportsTrash = writer.supportsSystemTrash,
                    blockedReason = blocked,
                )
            )
        }

    override fun executeMove(plan: MovePlan): Flow<MoveEvent> = moves.execute(plan)

    private fun defaults(folderId: Long) =
        FolderPrefsEntity(
            folderId = folderId,
            pinned = false,
            pinOrder = 0,
            excluded = false,
            customLabel = null,
            indexed = true,
        )

    private fun FolderSummaryRow.toModel(): FolderSummary {
        val kind = SourceKind.entries.getOrElse(sourceKind) { SourceKind.MediaStore }
        val available = sourceAccess < SourceAccess.Revoked.ordinal
        val cover =
            coverMediaId?.let { id ->
                coverUri?.let { uri ->
                    CoverImage(MediaId(id), uri, coverRevision, coverOrientation)
                }
            }
        return FolderSummary(
            folder =
                Folder(
                    id = FolderId(id),
                    sourceId = SourceId(sourceId),
                    relativePath = relativePath,
                    displayName = displayName,
                    itemCount = itemCount,
                    coverMediaId = coverMediaId?.let(::MediaId),
                    cover = cover,
                    latestSortTimeMillis = latestSortTimeMillis?.takeIf { it != Long.MIN_VALUE },
                ),
            sourceKind = kind,
            sourceLabel = sourceLabel,
            parentLabel = MediaPaths.parent(relativePath),
            customLabel = customLabel,
            pinned = pinned,
            pinOrder = if (pinned) pinOrder else 0,
            excluded = excluded,
            hiddenByNoMedia = hasNoMedia,
            available = available,
            lastSeenMillis = if (available) null else sourceLastSyncMillis.takeIf { it > 0 },
            capabilities = capabilitiesOf(kind),
            indexed = indexed,
        )
    }

    private fun capabilitiesOf(kind: SourceKind): Capabilities =
        when (kind) {
            SourceKind.MediaStore -> {
                var c =
                    Capabilities.Read +
                        Capabilities.Thumbnail +
                        Capabilities.Export +
                        Capabilities.Write +
                        Capabilities.Rename +
                        Capabilities.Move +
                        Capabilities.Delete
                if (writer.supportsSystemTrash) c += Capabilities.Trash
                c
            }
            SourceKind.SafTree -> Capabilities.Read + Capabilities.Thumbnail + Capabilities.Export
            SourceKind.Picked -> Capabilities.Read + Capabilities.Thumbnail + Capabilities.Export
            SourceKind.Synthetic -> Capabilities.Read + Capabilities.Thumbnail + Capabilities.Trash
        }

    private companion object {
        const val INDEX_PAGE = 256
    }
}
