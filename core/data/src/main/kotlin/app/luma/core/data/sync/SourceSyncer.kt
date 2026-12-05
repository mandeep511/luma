package app.luma.core.data.sync

import androidx.room3.withWriteTransaction
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.common.traceSection
import app.luma.core.database.LumaDatabase
import app.luma.core.database.dao.ExistingRow
import app.luma.core.database.dao.FolderKeyRow
import app.luma.core.database.model.FolderEntity
import app.luma.core.database.model.MediaEntity
import app.luma.core.media.MediaPaths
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
 * committed work. Bucket and folder counts follow automatically through the catalog triggers.
 *
 * Folders: each batch resolves its distinct relative paths to `folders` rows (creating new ones),
 * stamps `folder_id`, and marks rows of excluded folders hidden. Gallery-side `hidden` bits (Trash,
 * excluded) survive every update. With `systemTrash` (MediaStore on Android 11+), an item the
 * source reports again while Gallery has it in Trash was restored elsewhere, and leaves Gallery's
 * Trash too.
 *
 * [onCommit] is called after every committed write with `mutation = false` when the transaction
 * only inserted brand-new rows, `true` for anything that moves or removes existing rows.
 */
internal class SourceSyncer(
    private val db: LumaDatabase,
    private val exif: ExifDateSource,
    private val clock: () -> Long,
    private val onAnalysisChanged: (List<Long>) -> Unit = {},
    private val onCommit: (mutation: Boolean) -> Unit,
) {
    private val dao = db.mediaDao()
    private val folderDao = db.folderDao()
    private val libraryDao = db.libraryDao()

    /**
     * Full pass: every item the adapter can see is upserted; afterwards items the catalog has but
     * the source no longer reports are deleted when [deleteMissing] (full access), or only hidden
     * when the grant is partial (scope, not truth). Items in the system trash are never treated as
     * missing.
     */
    suspend fun fullScan(
        adapter: MediaSourceAdapter,
        sourceId: Long,
        zone: ZoneId,
        deleteMissing: Boolean,
        exifEligible: Boolean,
        batchSize: Int = DEFAULT_BATCH,
        systemTrash: Boolean = false,
    ): Outcome<SyncStats> {
        var stats = SyncStats()
        var cursor: SourceCursor? = null
        do {
            val batch =
                when (val r = adapter.scan(cursor, batchSize)) {
                    is Outcome.Failure -> return r
                    is Outcome.Success -> r.value
                }
            stats += applyBatch(sourceId, batch.items, zone, exifEligible, systemTrash)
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
        systemTrash: Boolean = false,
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
            stats += applyBatch(sourceId, batch.items, zone, exifEligible, systemTrash)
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
        systemTrash: Boolean = false,
    ): SyncStats {
        if (items.isEmpty()) return SyncStats()
        val now = clock()
        val changedForAnalysis = ArrayList<Long>()
        val stats = db.withWriteTransaction {
            val existing = HashMap<String, ExistingRow>(items.size * 2)
            for (chunk in items.chunked(MAX_BIND)) {
                for (row in dao.existing(sourceId, chunk.map { it.sourceItemKey })) {
                    existing[row.sourceItemKey] = row
                }
            }
            val folders =
                resolveFolders(
                    sourceId,
                    items.mapNotNullTo(HashSet()) { MediaPaths.normalize(it.relativePath) },
                )
            val inserts = ArrayList<MediaEntity>()
            val updates = ArrayList<MediaEntity>()
            val revive = ArrayList<Long>()
            val refolderIds = ArrayList<Long>()
            val refolderFolders = ArrayList<Long>()
            val refolderHidden = ArrayList<Int>()
            val restoreCandidates = ArrayList<Long>()
            traceSection("Sync.diffBatch") {
                for (item in items) {
                    val e = existing[item.sourceItemKey]
                    val folder = MediaPaths.normalize(item.relativePath)?.let(folders::get)
                    val excludedBit =
                        if (folder?.excluded == true) MediaEntity.HIDDEN_EXCLUDED else 0
                    when {
                        e == null ->
                            inserts +=
                                item.toEntity(
                                    0L,
                                    sourceId,
                                    zone,
                                    now,
                                    exifEligible,
                                    folder?.id,
                                    excludedBit,
                                )
                        e.revision != item.revision -> {
                            // Locked is Gallery-side visibility, not source truth: a source update
                            // must never resurrect a locked photo into the library.
                            val hidden =
                                (e.hidden and
                                    (MediaEntity.HIDDEN_TRASHED or MediaEntity.HIDDEN_LOCKED)) or
                                    excludedBit
                            val update =
                                item.toEntity(
                                    e.id,
                                    sourceId,
                                    zone,
                                    now,
                                    exifEligible,
                                    folder?.id,
                                    hidden,
                                )
                            // A restored photo keeps the vault snapshot's date. MediaProvider
                            // re-dates the new source row; the catalog is the authority here.
                            updates +=
                                if (e.dateSource == DateSource.VaultRestore.ordinal)
                                    update.pinnedToVaultSnapshot(e)
                                else update
                        }
                        else -> {
                            if (e.accessible == 0) revive += e.id
                            if (folder != null && e.folderId != folder.id) {
                                refolderIds += e.id
                                refolderFolders += folder.id
                                refolderHidden +=
                                    (e.hidden and
                                        (MediaEntity.HIDDEN_TRASHED or
                                            MediaEntity.HIDDEN_LOCKED)) or excludedBit
                            }
                        }
                    }
                    if (
                        systemTrash && e != null && (e.hidden and MediaEntity.HIDDEN_TRASHED) != 0
                    ) {
                        restoreCandidates += e.id
                    }
                }
            }
            if (inserts.isNotEmpty()) {
                val inserted = dao.insert(inserts)
                inserts.forEachIndexed { index, row ->
                    if (row.hidden == 0 && row.accessible == 1)
                        changedForAnalysis.add(inserted[index])
                }
            }
            // Hidden/revoked updates also need delivery: the queue must forget their old work.
            // The gateway, not the sync diff, decides whether to enqueue or remove the latest row.
            changedForAnalysis.addAll(updates.map { it.id })
            changedForAnalysis.addAll(revive)
            changedForAnalysis.addAll(refolderIds)
            if (updates.isNotEmpty()) dao.update(updates)
            for (chunk in revive.chunked(MAX_BIND)) dao.markAccessible(chunk)
            for (i in refolderIds.indices) dao.assignFolder(
                refolderIds[i],
                refolderFolders[i],
                refolderHidden[i],
            )
            val restored = externalRestores(restoreCandidates, now)
            SyncStats(
                inserted = inserts.size,
                updated = updates.size + refolderIds.size + restored,
                revived = revive.size,
            )
        }
        if (changedForAnalysis.isNotEmpty()) onAnalysisChanged(changedForAnalysis)
        if (stats.inserted + stats.updated + stats.revived > 0) {
            onCommit(stats.updated + stats.revived > 0)
        }
        return stats
    }

    /**
     * Maps folder [paths] of one source to their `folders` rows, creating missing rows. Runs inside
     * the caller's transaction; a batch touches a handful of folders.
     */
    private suspend fun resolveFolders(
        sourceId: Long,
        paths: Set<String>,
    ): Map<String, FolderKeyRow> {
        if (paths.isEmpty()) return emptyMap()
        val out = HashMap<String, FolderKeyRow>(paths.size * 2)
        val wanted = paths.toList()
        for (chunk in wanted.chunked(MAX_BIND)) {
            folderDao.keys(sourceId, chunk).forEach { out[it.relativePath] = it }
        }
        val missing = wanted.filter { it !in out }
        if (missing.isNotEmpty()) {
            folderDao.insertIgnore(
                missing.map {
                    FolderEntity(
                        sourceId = sourceId,
                        relativePath = it,
                        displayName = MediaPaths.displayName(it),
                        itemCount = 0,
                        coverMediaId = null,
                        latestSortTimeMillis = null,
                    )
                }
            )
            for (chunk in missing.chunked(MAX_BIND)) {
                folderDao.keys(sourceId, chunk).forEach { out[it.relativePath] = it }
            }
        }
        return out
    }

    /**
     * Items in Gallery's mirror of the system trash that the source reports again were restored by
     * another app. Unconfirmed rows (consent dialog still open) are left alone for a grace period
     * so a sync during the dialog cannot undo the user's action.
     */
    private suspend fun externalRestores(candidates: List<Long>, now: Long): Int {
        if (candidates.isEmpty()) return 0
        val restored = ArrayList<Long>()
        for (chunk in candidates.chunked(MAX_BIND)) {
            for (row in libraryDao.trashRows(chunk)) {
                if (
                    row.system &&
                        (row.confirmed || now - row.trashedAtMillis > UNCONFIRMED_GRACE_MS)
                ) {
                    restored += row.mediaId
                }
            }
        }
        for (chunk in restored.chunked(MAX_BIND)) {
            dao.clearHiddenBit(chunk, MediaEntity.HIDDEN_TRASHED)
            libraryDao.deleteTrash(chunk)
        }
        return restored.size
    }

    /**
     * Folder backfill for rows written before folders were tracked (catalog v1, or a row whose path
     * appeared without a batch pass). Pages by id and commits per page; a no-op probe when nothing
     * is pending. Rows without a relative path never get a folder (they stay at the root).
     */
    suspend fun backfillFolders(): Int {
        var after = 0L
        var done = 0
        while (true) {
            val page = dao.folderlessPage(after, FOLDER_BACKFILL_PAGE)
            if (page.isEmpty()) break
            db.withWriteTransaction {
                for ((sourceId, rows) in page.groupBy { it.sourceId }) {
                    val paths =
                        rows.mapNotNullTo(HashSet()) { MediaPaths.normalize(it.relativePath) }
                    val folders = resolveFolders(sourceId, paths)
                    for (r in rows) {
                        val f = MediaPaths.normalize(r.relativePath)?.let(folders::get) ?: continue
                        dao.assignFolder(
                            r.id,
                            f.id,
                            if (f.excluded) MediaEntity.HIDDEN_EXCLUDED else 0,
                        )
                        done++
                    }
                }
            }
            after = page.last().id
            yield()
        }
        if (done > 0) onCommit(true)
        return done
    }

    /**
     * Rows of [sourceId] whose key is not in [present] (sorted ascending) are deleted, or hidden
     * when [deleteMissing] is false. Pages through the catalog by id; nothing is materialized
     * beyond one page plus the ids to change. System-trash rows are skipped by the page query.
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
        onAnalysisChanged(missing)
        return if (deleteMissing) SyncStats(removed = missing.size)
        else SyncStats(hidden = missing.size)
    }

    /** Hides every row of a source (grant revoked, volume detached). Nothing is deleted. */
    suspend fun hideSource(sourceId: Long): Int {
        val affected = ArrayList<Long>()
        val n = db.withWriteTransaction {
            collectSourceIds(sourceId, affected)
            dao.markSourceInaccessible(sourceId)
        }
        if (n > 0) {
            onCommit(true)
            onAnalysisChanged(affected)
        }
        return n
    }

    suspend fun deleteSource(sourceId: Long) {
        val affected = ArrayList<Long>()
        db.withWriteTransaction {
            collectSourceIds(sourceId, affected)
            dao.deleteSource(sourceId)
        }
        onCommit(true)
        if (affected.isNotEmpty()) onAnalysisChanged(affected)
    }

    private suspend fun collectSourceIds(sourceId: Long, into: MutableList<Long>) {
        var after = 0L
        while (true) {
            val page = dao.sourceIdsPage(sourceId, after, RECONCILE_PAGE)
            if (page.isEmpty()) return
            into.addAll(page)
            after = page.last()
        }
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
    suspend fun backfillExif(
        zone: ZoneId,
        batchSize: Int = EXIF_BATCH,
        shouldContinue: () -> Boolean = { true },
    ): Int {
        if (!dao.hasExifPending()) return 0
        var upgraded = 0
        var after = 0L
        while (true) {
            if (!shouldContinue()) break
            val candidates = dao.exifCandidates(after, batchSize)
            if (candidates.isEmpty()) break
            val now = clock()
            val found = ArrayList<Pair<Long, Long>>()
            val none = ArrayList<Long>()
            var interrupted = false
            for (c in candidates) {
                yield()
                if (!shouldContinue()) {
                    interrupted = true
                    break
                }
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
            // Commit the files already read, leaving the rest pending for the next pass.
            if (interrupted) break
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
        private const val FOLDER_BACKFILL_PAGE = 1_000
        private const val UNCONFIRMED_GRACE_MS = 10 * 60_000L

        /** Failures that mean "this source is out of reach right now", not "it is empty". */
        fun isScopeLoss(error: LumaError): Boolean =
            error == LumaError.AccessRevoked || error == LumaError.SourceUnavailable
    }
}

/**
 * A restored row's dates came back from the Locked folder's snapshot. MediaProvider may re-date the
 * new source row, so a sync update must not re-derive them; the pin is durable until the user
 * changes the date explicitly.
 */
private fun MediaEntity.pinnedToVaultSnapshot(existing: ExistingRow): MediaEntity =
    copy(
        dateTakenMillis = existing.dateTakenMillis,
        dateAddedMillis = existing.dateAddedMillis,
        dateModifiedMillis = existing.dateModifiedMillis,
        sortTakenMillis = existing.sortTakenMillis,
        dateSource = existing.dateSource,
        dayTaken = existing.dayTaken,
        dayAdded = existing.dayAdded,
        dayModified = existing.dayModified,
        exifPending = 0,
    )

internal fun MediaItem.toEntity(
    id: Long,
    sourceId: Long,
    zone: ZoneId,
    now: Long,
    exifEligible: Boolean,
    folderId: Long? = null,
    hidden: Int = 0,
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
        folderId = folderId,
        durationMillis = durationMillis,
        revision = revision,
        accessible = 1,
        exifPending =
            if (exifEligible && kind == MediaKind.Image && MediaDateResolver.wantsExif(dateSource))
                1
            else 0,
        hidden = hidden,
    )
