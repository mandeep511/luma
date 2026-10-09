package app.luma.core.data.sync

import androidx.room3.withWriteTransaction
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.common.traceSection
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.ExistingRow
import app.luma.core.database.model.MediaEntity
import app.luma.core.media.MediaSourceAdapter
import app.luma.core.media.MediaStoreSourceAdapter
import app.luma.core.media.SourceBatch
import app.luma.core.media.SourceCursor
import app.luma.core.media.SyncToken
import app.luma.core.media.date.ExifDateSource
import app.luma.core.media.date.MediaDateResolver
import app.luma.core.model.DateSource
import app.luma.core.model.MediaItem
import app.luma.core.model.MediaKind
import java.time.ZoneId
import kotlinx.coroutines.yield

/** Counts from one sync pass, for diagnostics and tests. */
data class SyncStats(
    val inserted: Int = 0,
    val updated: Int = 0,
    val revived: Int = 0,
    val removed: Int = 0,
    val hidden: Int = 0,
) {
    operator fun plus(o: SyncStats) =
        SyncStats(
            inserted + o.inserted,
            updated + o.updated,
            revived + o.revived,
            removed + o.removed,
            hidden + o.hidden,
        )
}

/**
 * Moves one source's state into the catalog, batch by batch. Each batch is diffed against the
 * catalog by source key (only changed rows are written) and committed in its own transaction, so
 * the first viewport is usable while discovery continues and a killed process resumes from
 * committed work. Bucket counts follow automatically through the catalog triggers.
 *
 * [onCommit] is called after every committed write with `mutation = false` when the transaction
 * only inserted brand-new rows, `true` for anything that moves or removes existing rows.
 */
internal class SourceSyncer(
    private val db: LumaDatabase,
    private val exif: ExifDateSource,
    private val clock: () -> Long,
    private val onCommit: (mutation: Boolean) -> Unit,
) {
    private val dao = db.mediaDao()

    /**
     * Full pass: every item the adapter can see is upserted; afterwards items the catalog has but
     * the source no longer reports are deleted when [deleteMissing] (full access), or only hidden
     * when the grant is partial (scope, not truth).
     */
    suspend fun fullScan(
        adapter: MediaSourceAdapter,
        sourceId: Long,
        zone: ZoneId,
        deleteMissing: Boolean,
        exifEligible: Boolean,
        batchSize: Int = DEFAULT_BATCH,
    ): Outcome<SyncStats> {
        var stats = SyncStats()
        var cursor: SourceCursor? = null
        do {
            val batch =
                when (val r = adapter.scan(cursor, batchSize)) {
                    is Outcome.Failure -> return r
                    is Outcome.Success -> r.value
                }
            stats += applyBatch(sourceId, batch.items, zone, exifEligible)
            cursor = batch.next
            yield()
        } while (cursor != null)
        val present =
            when (val keys = adapter.presentKeys()) {
                is Outcome.Failure -> return keys
                is Outcome.Success -> keys.value
            }
        return Outcome.Success(stats + reconcile(sourceId, present, deleteMissing))
    }

    /**
     * Incremental pass from [since] (MediaStore generation), then a deletion check: MediaStore
     * keeps no deletion log, so the present-key set is compared by size and reconciled only when it
     * differs. Returns null when the adapter cannot do incremental reads (run [fullScan]).
     */
    suspend fun incremental(
        adapter: MediaStoreSourceAdapter,
        since: SyncToken,
        sourceId: Long,
        zone: ZoneId,
        deleteMissing: Boolean,
        exifEligible: Boolean,
        batchSize: Int = DEFAULT_BATCH,
    ): Outcome<SyncStats>? {
        var stats = SyncStats()
        var cursor: SourceCursor? = null
        do {
            val result: Outcome<SourceBatch> =
                adapter.changedSince(since, cursor, batchSize) ?: return null
            val batch =
                when (result) {
                    is Outcome.Failure -> return result
                    is Outcome.Success -> result.value
                }
            stats += applyBatch(sourceId, batch.items, zone, exifEligible)
            cursor = batch.next
            yield()
        } while (cursor != null)
        // Count first (no ids over IPC); fetch the key set only when something disappeared.
        val count =
            when (val n = adapter.presentCount()) {
                is Outcome.Failure -> return n
                is Outcome.Success -> n.value
            }
        if (count != dao.accessibleCount(sourceId)) {
            val present =
                when (val keys = adapter.presentKeys()) {
                    is Outcome.Failure -> return keys
                    is Outcome.Success -> keys.value
                }
            stats += reconcile(sourceId, present, deleteMissing)
        }
        return Outcome.Success(stats)
    }

    /** Diffs and writes one batch in one transaction. Unchanged rows cost a read, not a write. */
    suspend fun applyBatch(
        sourceId: Long,
        items: List<MediaItem>,
        zone: ZoneId,
        exifEligible: Boolean,
    ): SyncStats {
        if (items.isEmpty()) return SyncStats()
        val now = clock()
        val stats = db.withWriteTransaction {
            val existing = HashMap<String, ExistingRow>(items.size * 2)
            for (chunk in items.chunked(MAX_BIND)) {
                for (row in dao.existing(sourceId, chunk.map { it.sourceItemKey })) {
                    existing[row.sourceItemKey] = row
                }
            }
            val inserts = ArrayList<MediaEntity>()
            val updates = ArrayList<MediaEntity>()
            val revive = ArrayList<Long>()
            traceSection("Sync.diffBatch") {
                for (item in items) {
                    val e = existing[item.sourceItemKey]
                    when {
                        e == null -> inserts += item.toEntity(0L, sourceId, zone, now, exifEligible)
                        e.revision != item.revision ->
                            updates += item.toEntity(e.id, sourceId, zone, now, exifEligible)
                        e.accessible == 0 -> revive += e.id
                    }
                }
            }
            if (inserts.isNotEmpty()) dao.insert(inserts)
            if (updates.isNotEmpty()) dao.update(updates)
            for (chunk in revive.chunked(MAX_BIND)) dao.markAccessible(chunk)
            SyncStats(inserted = inserts.size, updated = updates.size, revived = revive.size)
        }
        if (stats.inserted + stats.updated + stats.revived > 0) {
            onCommit(stats.updated + stats.revived > 0)
        }
        return stats
    }

    /**
     * Rows of [sourceId] whose key is not in [present] (sorted ascending) are deleted, or hidden
     * when [deleteMissing] is false. Pages through the catalog by id; nothing is materialized
     * beyond one page plus the ids to change.
     */
    suspend fun reconcile(sourceId: Long, present: LongArray, deleteMissing: Boolean): SyncStats {
        val missing = ArrayList<Long>()
        var after = 0L
        while (true) {
            val page = dao.keysPage(sourceId, after, RECONCILE_PAGE)
            if (page.isEmpty()) break
            for (row in page) {
                val key = row.sourceItemKey.toLongOrNull()
                if (key == null || present.binarySearch(key) < 0) missing += row.id
            }
            after = page.last().id
        }
        if (missing.isEmpty()) return SyncStats()
        db.withWriteTransaction {
            for (chunk in missing.chunked(MAX_BIND)) {
                if (deleteMissing) dao.deleteByIds(chunk) else dao.markInaccessible(chunk)
            }
        }
        onCommit(true)
        return if (deleteMissing) SyncStats(removed = missing.size)
        else SyncStats(hidden = missing.size)
    }

    /** Hides every row of a source (grant revoked, volume detached). Nothing is deleted. */
    suspend fun hideSource(sourceId: Long): Int {
        val n = db.withWriteTransaction { dao.markSourceInaccessible(sourceId) }
        if (n > 0) onCommit(true)
        return n
    }

    suspend fun deleteSource(sourceId: Long) {
        db.withWriteTransaction { dao.deleteSource(sourceId) }
        onCommit(true)
    }

    /** Recomputes the local-day columns after a zone change (rare; e.g. after travel). */
    suspend fun restampDays(sourceId: Long, zone: ZoneId) {
        val now = clock()
        var after = 0L
        while (true) {
            val page = dao.dayStampPage(sourceId, after, RESTAMP_PAGE)
            if (page.isEmpty()) break
            db.withWriteTransaction {
                for (row in page) {
                    dao.restampDays(
                        row.id,
                        MediaDateResolver.dayOf(row.sortTakenMillis, zone, now),
                        MediaDateResolver.dayOf(row.dateAddedMillis, zone, now),
                        MediaDateResolver.dayOf(row.dateModifiedMillis, zone, now),
                    )
                }
            }
            after = page.last().id
            onCommit(true)
            yield()
        }
    }

    /**
     * EXIF backfill for items whose source reported no capture time. Reads files, so it runs after
     * discovery, in small committed batches, and is cancellable between files.
     */
    suspend fun backfillExif(zone: ZoneId, batchSize: Int = EXIF_BATCH): Int {
        if (!dao.hasExifPending()) return 0
        var upgraded = 0
        var after = 0L
        while (true) {
            val candidates = dao.exifCandidates(after, batchSize)
            if (candidates.isEmpty()) break
            val now = clock()
            val found = ArrayList<Pair<Long, Long>>()
            val none = ArrayList<Long>()
            for (c in candidates) {
                yield()
                val millis = exif.read(c.uri, c.mimeType)
                if (MediaDateResolver.isPlausible(millis, now)) found += c.id to millis!!
                else none += c.id
            }
            db.withWriteTransaction {
                for ((id, millis) in found) {
                    dao.applyExifDate(
                        id,
                        millis,
                        MediaDateResolver.dayOf(millis, zone, now),
                        DateSource.Exif.ordinal,
                    )
                }
                for (chunk in none.chunked(MAX_BIND)) dao.clearExifPending(chunk)
            }
            if (found.isNotEmpty()) onCommit(true)
            upgraded += found.size
            after = candidates.last().id
        }
        return upgraded
    }

    companion object {
        const val DEFAULT_BATCH = 500
        private const val MAX_BIND = 900
        private const val RECONCILE_PAGE = 2_000
        private const val RESTAMP_PAGE = 1_000
        private const val EXIF_BATCH = 50

        /** Failures that mean "this source is out of reach right now", not "it is empty". */
        fun isScopeLoss(error: LumaError): Boolean =
            error == LumaError.AccessRevoked || error == LumaError.SourceUnavailable
    }
}

internal fun MediaItem.toEntity(
    id: Long,
    sourceId: Long,
    zone: ZoneId,
    now: Long,
    exifEligible: Boolean,
): MediaEntity =
    MediaEntity(
        id = id,
        sourceId = sourceId,
        sourceItemKey = sourceItemKey,
        uri = uri,
        displayName = displayName,
        relativePath = relativePath,
        mimeType = mimeType,
        kind = if (kind == MediaKind.Video) 1 else 0,
        sizeBytes = sizeBytes,
        widthPx = widthPx,
        heightPx = heightPx,
        orientationDegrees = orientationDegrees,
        dateTakenMillis = dateTakenMillis,
        dateAddedMillis = dateAddedMillis,
        dateModifiedMillis = dateModifiedMillis,
        sortTakenMillis = sortTimeMillis,
        dateSource = dateSource.ordinal,
        dayTaken = MediaDateResolver.dayOf(sortTimeMillis, zone, now),
        dayAdded = MediaDateResolver.dayOf(dateAddedMillis, zone, now),
        dayModified = MediaDateResolver.dayOf(dateModifiedMillis, zone, now),
        folderId = null,
        durationMillis = durationMillis,
        revision = revision,
        accessible = 1,
        exifPending =
            if (exifEligible && kind == MediaKind.Image && MediaDateResolver.wantsExif(dateSource))
                1
            else 0,
    )
