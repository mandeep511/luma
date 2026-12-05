package app.luma.core.data.library

import androidx.room3.withWriteTransaction
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.CollectionsRepository
import app.luma.core.data.json.SearchQueryCodec
import app.luma.core.data.search.SearchEngine
import app.luma.core.data.toItem
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.util.bindChunks
import app.luma.core.data.util.guarded
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.CollectionRow
import app.luma.core.database.dao.TimelineRow
import app.luma.core.database.model.CollectionEntity
import app.luma.core.database.model.CollectionMemberEntity
import app.luma.core.model.CollectionId
import app.luma.core.model.CollectionKind
import app.luma.core.model.CoverImage
import app.luma.core.model.MediaCollection
import app.luma.core.model.MediaId
import app.luma.core.model.MediaSort
import app.luma.core.model.SearchQuery
import app.luma.core.model.TimelineItem
import app.luma.core.model.UndoToken
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Albums (manual) and live collections (saved queries) on the catalog. Membership never moves or
 * copies files. Counts of manual collections are trigger-maintained and count visible members only;
 * live collections store the count and cover of their last evaluation.
 *
 * Live membership is evaluated by the search engine's catalog + semantic path, sorted newest first,
 * and cached per (collection, query) until the catalog changes; pages are cut from the cache.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class CatalogCollectionsRepository(
    private val db: LumaDatabase,
    private val engine: SearchEngine,
    private val undo: UndoRegistry,
    private val clock: Clock,
    @Dispatcher(LumaDispatcher.IO) private val io: CoroutineDispatcher,
    @Dispatcher(LumaDispatcher.Default) private val compute: CoroutineDispatcher,
) : CollectionsRepository {
    private val dao = db.libraryDao()
    private val mediaDao = db.mediaDao()

    private class LiveCache(
        val queryJson: String,
        val stamp: Long,
        val sort: MediaSort,
        val rows: List<TimelineRow>,
    )

    private val liveLock = Mutex()
    private val live = HashMap<Long, LiveCache>()

    override fun observeCollections(): Flow<List<MediaCollection>> =
        dao.observeCollections()
            .map { rows -> rows.map { it.toModel() } }
            .distinctUntilChanged()
            .flowOn(compute)

    override fun observeCollection(id: CollectionId): Flow<MediaCollection?> =
        dao.observeCollection(id.value).map { it?.toModel() }.distinctUntilChanged().flowOn(compute)

    override fun observeCollectionsOf(mediaId: MediaId): Flow<List<CollectionId>> =
        dao.observeCollectionsOf(mediaId.value)
            .map { ids -> ids.map(::CollectionId) }
            .distinctUntilChanged()

    override suspend fun mediaPage(
        id: CollectionId,
        sort: MediaSort,
        after: TimelineItem?,
        limit: Int,
    ): List<TimelineItem> =
        withContext(io) {
            val c = dao.collection(id.value) ?: return@withContext emptyList()
            if (c.kind == CollectionKind.Live.ordinal) {
                livePage(c, sort, after, limit)
            } else {
                dao.page(PageSql.members(id.value, sort, after, limit)).map(TimelineRow::toItem)
            }
        }

    private suspend fun livePage(
        c: CollectionEntity,
        sort: MediaSort,
        after: TimelineItem?,
        limit: Int,
    ): List<TimelineItem> {
        val json = c.queryJson ?: return emptyList()
        val rows = liveRows(c.id, json, sort)
        var start = 0
        if (after != null) {
            // Rows are sorted (sort_key desc, id desc): binary search the first row after `after`.
            var lo = 0
            var hi = rows.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                val r = rows[mid]
                val before =
                    r.sortKey > after.sortKey ||
                        (r.sortKey == after.sortKey && r.id >= after.id.value)
                if (before) lo = mid + 1 else hi = mid
            }
            start = lo
        }
        val end = minOf(rows.size, start + limit)
        return if (start >= end) emptyList() else rows.subList(start, end).map(TimelineRow::toItem)
    }

    private suspend fun liveRows(
        collectionId: Long,
        json: String,
        sort: MediaSort,
    ): List<TimelineRow> {
        val stamp = mediaDao.maxId() xor engine.catalogStamp()
        liveLock.withLock {
            live[collectionId]?.let {
                if (it.queryJson == json && it.stamp == stamp && it.sort == sort) return it.rows
            }
        }
        val query = SearchQueryCodec.decode(json) ?: return emptyList()
        val ids = engine.evaluateIds(query)
        val rows =
            ids.bindChunks().flatMap { chunk ->
                when (sort) {
                    MediaSort.Taken -> mediaDao.visibleRows(chunk)
                    MediaSort.Added -> mediaDao.visibleRowsByAdded(chunk)
                    MediaSort.Modified -> mediaDao.visibleRowsByModified(chunk)
                }
            }
        val sorted =
            withContext(compute) {
                rows.sortedWith(
                    compareByDescending<TimelineRow> { it.sortKey }.thenByDescending { it.id }
                )
            }
        dao.setLiveSummary(collectionId, sorted.size, sorted.firstOrNull()?.id)
        liveLock.withLock { live[collectionId] = LiveCache(json, stamp, sort, sorted) }
        return sorted
    }

    override suspend fun createManual(name: String, initial: List<MediaId>): Outcome<CollectionId> =
        withContext(io) {
            guarded {
                val now = clock.now()
                db.withWriteTransaction {
                    val id =
                        dao.insertCollection(
                            newEntity(CollectionKind.Manual, name.trim(), null, now)
                        )
                    insertMembers(id, initial.map { it.value }, now)
                    CollectionId(id)
                }
            }
        }

    override suspend fun createLive(name: String, query: SearchQuery): Outcome<CollectionId> =
        withContext(io) {
            guarded {
                val now = clock.now()
                val json = SearchQueryCodec.encode(query)
                CollectionId(
                    dao.insertCollection(newEntity(CollectionKind.Live, name.trim(), json, now))
                )
            }
        }

    override suspend fun rename(id: CollectionId, name: String): Outcome<Unit> =
        edit(id) { it.copy(name = name.trim(), updatedAtMillis = clock.now()) }

    override suspend fun updateQuery(id: CollectionId, query: SearchQuery): Outcome<Unit> =
        edit(id) {
            if (it.kind != CollectionKind.Live.ordinal) it
            else it.copy(queryJson = SearchQueryCodec.encode(query), updatedAtMillis = clock.now())
        }

    override suspend fun setCover(id: CollectionId, cover: MediaId?): Outcome<Unit> =
        edit(id) {
            it.copy(
                coverMediaId = cover?.value,
                coverPinned = cover != null,
                updatedAtMillis = clock.now(),
            )
        }

    override suspend fun setPinned(id: CollectionId, pinned: Boolean): Outcome<Unit> =
        edit(id) { it.copy(pinned = pinned) }

    private suspend fun edit(
        id: CollectionId,
        change: (CollectionEntity) -> CollectionEntity,
    ): Outcome<Unit> =
        withContext(io) {
            val c =
                dao.collection(id.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val next = change(c)
                if (next != c) dao.updateCollection(next)
            }
        }

    override suspend fun add(id: CollectionId, items: List<MediaId>): Outcome<UndoToken> =
        withContext(io) {
            if (dao.collection(id.value)?.kind != CollectionKind.Manual.ordinal) {
                return@withContext Outcome.Failure(LumaError.NotFound)
            }
            guarded {
                val now = clock.now()
                val added = db.withWriteTransaction {
                    val added = insertMembers(id.value, items.map { it.value }, now)
                    if (added.isNotEmpty()) dao.touch(id.value, now)
                    added
                }
                undo.register(OWNER) {
                    db.withWriteTransaction {
                        for (chunk in added.bindChunks()) dao.deleteMembers(id.value, chunk)
                    }
                }
            }
        }

    override suspend fun remove(id: CollectionId, items: List<MediaId>): Outcome<UndoToken> =
        withContext(io) {
            guarded {
                val raw = items.map { it.value }
                val removed = db.withWriteTransaction {
                    val snapshot = raw.bindChunks().flatMap { dao.members(id.value, it) }
                    for (chunk in raw.bindChunks()) dao.deleteMembers(id.value, chunk)
                    if (snapshot.isNotEmpty()) dao.touch(id.value, clock.now())
                    snapshot
                }
                undo.register(OWNER) { db.withWriteTransaction { dao.insertMembers(removed) } }
            }
        }

    override suspend fun delete(id: CollectionId): Outcome<UndoToken> =
        withContext(io) {
            val c =
                dao.collection(id.value) ?: return@withContext Outcome.Failure(LumaError.NotFound)
            guarded {
                val members = db.withWriteTransaction {
                    val members = dao.allMembers(id.value)
                    dao.deleteAllMembers(id.value)
                    dao.deleteCollection(id.value)
                    members
                }
                liveLock.withLock { live.remove(id.value) }
                undo.register(OWNER) {
                    db.withWriteTransaction {
                        // Count starts at zero; the member triggers count visible members again.
                        dao.insertCollection(
                            c.copy(
                                itemCount =
                                    if (c.kind == CollectionKind.Live.ordinal) c.itemCount else 0
                            )
                        )
                        dao.insertMembers(members)
                    }
                }
            }
        }

    override suspend fun undo(token: UndoToken): Outcome<Unit> =
        withContext(io) { undo.undo(OWNER, token) }

    /** Inserts members with their mirrored sort key; returns the ids actually added. */
    private suspend fun insertMembers(
        collectionId: Long,
        mediaIds: List<Long>,
        now: Long,
    ): List<Long> {
        if (mediaIds.isEmpty()) return emptyList()
        val added = ArrayList<Long>()
        for (chunk in mediaIds.distinct().bindChunks()) {
            val rows = mediaDao.byIds(chunk)
            val members = rows.map {
                CollectionMemberEntity(collectionId, it.id, now, it.sortTakenMillis)
            }
            val result = dao.insertMembers(members)
            for (i in result.indices) if (result[i] != -1L) added += members[i].mediaId
        }
        return added
    }

    private fun newEntity(kind: CollectionKind, name: String, queryJson: String?, now: Long) =
        CollectionEntity(
            kind = kind.ordinal,
            name = name,
            itemCount = 0,
            coverMediaId = null,
            coverPinned = false,
            createdAtMillis = now,
            updatedAtMillis = now,
            queryJson = queryJson,
            pinned = false,
        )

    private fun CollectionRow.toModel(): MediaCollection {
        val liveKind = kind == CollectionKind.Live.ordinal
        val cover =
            when {
                coverPinned && coverVisible ->
                    coverMediaId?.let { id ->
                        coverUri?.let { uri -> CoverImage(MediaId(id), uri, coverRevision, coverOrientation) }
                    }
                liveKind ->
                    coverMediaId?.takeIf { coverVisible }?.let { id ->
                        coverUri?.let { uri -> CoverImage(MediaId(id), uri, coverRevision, coverOrientation) }
                    }
                else ->
                    autoCover?.let { id ->
                        autoUri?.let { uri -> CoverImage(MediaId(id), uri, autoRevision, autoOrientation) }
                    }
            }
        return MediaCollection(
            id = CollectionId(id),
            kind = if (liveKind) CollectionKind.Live else CollectionKind.Manual,
            name = name,
            itemCount = itemCount,
            coverMediaId = cover?.mediaId,
            cover = cover,
            coverPinned = coverPinned,
            createdAtMillis = createdAtMillis,
            updatedAtMillis = updatedAtMillis,
            query = if (liveKind) queryJson?.let(SearchQueryCodec::decode) else null,
            pinned = pinned,
        )
    }

    private companion object {
        const val OWNER = "collections"
    }
}
