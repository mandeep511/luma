package app.luma.core.data

import androidx.room3.withReadTransaction
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.traceSection
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.FolderDao
import app.luma.core.database.dao.MediaDao
import app.luma.core.database.dao.TimelineRow
import app.luma.core.database.dao.TimelineSql
import app.luma.core.database.model.FolderEntity
import app.luma.core.data.api.VaultSession
import app.luma.core.database.model.MediaEntity
import app.luma.core.model.DateSource
import app.luma.core.model.Folder
import app.luma.core.model.FolderId
import app.luma.core.model.MediaId
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import app.luma.core.model.MediaSort
import app.luma.core.model.SourceId
import app.luma.core.model.TimelineItem
import app.luma.core.model.TimelineLayout
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

@Inject
@ContributesBinding(AppScope::class)
class CatalogTimelineRepository(
    private val db: LumaDatabase,
    @Dispatcher(LumaDispatcher.Default) private val compute: CoroutineDispatcher,
) : TimelineRepository {
    private val dao: MediaDao = db.mediaDao()

    override suspend fun layout(sort: MediaSort): TimelineLayout = db.withReadTransaction {
        // One read transaction: the bucket counts and the id high-water mark describe the
        // same committed state, so the layout and every later block query agree.
        val buckets = dao.buckets(sort.ordinal)
        val maxId = dao.maxId()
        traceSection("Timeline.buildLayout") {
            val days = IntArray(buckets.size)
            val counts = IntArray(buckets.size)
            for (i in buckets.indices) {
                days[i] = buckets[i].day
                counts[i] = buckets[i].count
            }
            TimelineLayout(sort, days, counts, snapshotSeq = maxId)
        }
    }

    override suspend fun block(
        layout: TimelineLayout,
        start: Int,
        count: Int,
        previous: TimelineItem?,
    ): TimelineBlock = withContext(compute) { loadBlock(layout, start, count, previous) }

    /** Runs off the caller (often Main while scrolling): query on IO, mapping on [compute]. */
    private suspend fun loadBlock(
        layout: TimelineLayout,
        start: Int,
        count: Int,
        previous: TimelineItem?,
    ): TimelineBlock {
        val n = minOf(count, layout.mediaCount - start)
        if (n <= 0 || start < 0) return TimelineBlock(start, emptyList(), consistent = true)
        val sort = layout.sort.ordinal
        val query =
            if (previous != null) {
                TimelineSql.after(
                    sort,
                    layout.snapshotSeq,
                    previous.day,
                    previous.sortKey,
                    previous.id.value,
                    n,
                )
            } else {
                val d = layout.dayIndexOfOrdinal(start)
                TimelineSql.seek(
                    sort,
                    layout.snapshotSeq,
                    layout.day(d),
                    start - layout.mediaStart(d),
                    n,
                )
            }
        val rows = dao.timeline(query)
        return traceSection("Timeline.mapBlock") {
            val items = ArrayList<TimelineItem>(rows.size)
            var consistent = rows.size == n
            var d = layout.dayIndexOfOrdinal(start)
            var dayEnd = layout.mediaStart(d) + layout.count(d)
            for (i in rows.indices) {
                val ordinal = start + i
                while (ordinal >= dayEnd && d + 1 < layout.dayCount) {
                    d++
                    dayEnd = layout.mediaStart(d) + layout.count(d)
                }
                val row = rows[i]
                if (row.day != layout.day(d)) consistent = false
                items += row.toItem()
            }
            TimelineBlock(start, items, consistent)
        }
    }

    override suspend fun ordinalOf(layout: TimelineLayout, anchor: TimelineAnchor): Int {
        if (layout.mediaCount == 0) return 0
        val d = layout.dayIndexForDay(anchor.day)
        if (layout.day(d) != anchor.day) {
            // The anchored day is gone: land on the start of the next older day, or on the very
            // last item when nothing older exists.
            return if (layout.day(d) < anchor.day) layout.mediaStart(d) else layout.mediaCount - 1
        }
        val rank =
            dao.count(
                TimelineSql.rankInDay(
                    layout.sort.ordinal,
                    layout.snapshotSeq,
                    anchor.day,
                    anchor.sortKey,
                    anchor.mediaId,
                )
            )
        return layout.mediaStart(d) + rank.coerceIn(0, layout.count(d) - 1)
    }

    override suspend fun anchorOf(id: MediaId, sort: MediaSort): TimelineAnchor? {
        val e = dao.byId(id.value) ?: return null
        return when (sort) {
            MediaSort.Taken -> TimelineAnchor(e.id, e.dayTaken, e.sortTakenMillis)
            MediaSort.Added -> TimelineAnchor(e.id, e.dayAdded, e.dateAddedMillis)
            MediaSort.Modified -> TimelineAnchor(e.id, e.dayModified, e.dateModifiedMillis)
        }
    }
}

@Inject
@ContributesBinding(AppScope::class)
class CatalogMediaRepository(
    private val dao: MediaDao,
    private val vaultSession: VaultSession,
) : MediaRepository {
    /** A Locked row may only be read through an unlocked session (never a restored route). */
    private fun MediaEntity.visibleToViewer(): Boolean =
        hidden and MediaEntity.HIDDEN_LOCKED == 0 || vaultSession.isUnlocked

    override suspend fun item(id: MediaId): MediaItem? =
        dao.byId(id.value)?.takeIf { it.visibleToViewer() }?.toModel()

    override suspend fun items(ids: List<MediaId>): List<MediaItem> {
        if (ids.isEmpty()) return emptyList()
        val rows = dao.byIds(ids.map { it.value }).associateBy { it.id }
        return ids.mapNotNull { rows[it.value]?.takeIf { row -> row.visibleToViewer() }?.toModel() }
    }

    override suspend fun uris(ids: Collection<MediaId>): List<String> =
        ids.map { it.value }.chunked(900).flatMap { dao.urisOf(it) }

    override suspend fun findByUri(uri: String): MediaId? {
        dao.byUri(uri)?.takeIf { it.visibleToViewer() }?.let { return MediaId(it.id) }
        // MediaStore hands back the volume it inserted into (`external`), while the catalog stores
        // the canonical one (`external_primary`). The path after the volume identifies the file in
        // both, so fall back to it before giving up.
        val afterAuthority = uri.substringAfter("://media/", missingDelimiterValue = "")
        val path = afterAuthority.substringAfter('/', "")
        if (path.isEmpty()) return null
        return dao.byUriSuffix("/$path")?.takeIf { it.visibleToViewer() }?.let { MediaId(it.id) }
    }
}

@Inject
@ContributesBinding(AppScope::class)
class CatalogFolderRepository(private val folderDao: FolderDao) : FolderRepository {
    override fun observeFolders(): Flow<List<Folder>> =
        folderDao.observeAll().map { rows -> rows.map(FolderEntity::toModel) }
}

internal fun TimelineRow.toItem(): TimelineItem =
    TimelineItem(
        id = MediaId(id),
        uri = uri,
        kind = if (kind == 1) MediaKind.Video else MediaKind.Image,
        durationMillis = durationMillis ?: 0L,
        revision = revision,
        orientationDegrees = orientationDegrees,
        sortKey = sortKey,
        day = day,
    )

internal fun MediaEntity.toModel(): MediaItem =
    MediaItem(
        id = MediaId(id),
        sourceId = SourceId(sourceId),
        sourceItemKey = sourceItemKey,
        uri = uri,
        displayName = displayName,
        relativePath = relativePath,
        mimeType = mimeType,
        kind = if (kind == 1) MediaKind.Video else MediaKind.Image,
        sizeBytes = sizeBytes,
        widthPx = widthPx,
        heightPx = heightPx,
        orientationDegrees = orientationDegrees,
        dateTakenMillis = dateTakenMillis,
        dateAddedMillis = dateAddedMillis,
        dateModifiedMillis = dateModifiedMillis,
        sortTimeMillis = sortTakenMillis,
        dateSource = DateSource.entries.getOrElse(dateSource) { DateSource.Unknown },
        folderId = folderId?.let(::FolderId),
        durationMillis = durationMillis,
        revision = revision,
    )

internal fun FolderEntity.toModel(): Folder =
    Folder(
        id = FolderId(id),
        sourceId = SourceId(sourceId),
        relativePath = relativePath,
        displayName = displayName,
        itemCount = itemCount,
        coverMediaId = coverMediaId?.let(::MediaId),
        latestSortTimeMillis = latestSortTimeMillis,
    )
