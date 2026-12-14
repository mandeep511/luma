package app.luma.core.database.dao

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.RoomRawQuery
import androidx.room3.Update
import app.luma.core.database.IndexScope
import app.luma.core.database.model.DateBucketEntity
import app.luma.core.database.model.MediaEntity

/** Narrow projection for grid cells: no names, paths or sizes. */
data class TimelineRow(
    val id: Long,
    val uri: String,
    val kind: Int,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    val revision: Long,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    @ColumnInfo(name = "sort_key") val sortKey: Long,
    val day: Int,
)

/** What sync needs to diff an incoming batch against the catalog. */
data class ExistingRow(
    val id: Long,
    @ColumnInfo(name = "source_item_key") val sourceItemKey: String,
    val revision: Long,
    val accessible: Int,
    @ColumnInfo(name = "date_source") val dateSource: Int,
    @ColumnInfo(name = "sort_taken") val sortTakenMillis: Long,
    @ColumnInfo(name = "day_taken") val dayTaken: Int,
    @ColumnInfo(name = "exif_pending") val exifPending: Int,
    val hidden: Int,
    @ColumnInfo(name = "folder_id") val folderId: Long?,
    /** Kept so a restored row can re-apply the vault snapshot instead of the provider's dates. */
    @ColumnInfo(name = "date_taken") val dateTakenMillis: Long?,
    @ColumnInfo(name = "date_added") val dateAddedMillis: Long,
    @ColumnInfo(name = "date_modified") val dateModifiedMillis: Long,
    @ColumnInfo(name = "day_added") val dayAdded: Int,
    @ColumnInfo(name = "day_modified") val dayModified: Int,
)

data class KeyRow(val id: Long, @ColumnInfo(name = "source_item_key") val sourceItemKey: String)

data class ExifCandidate(
    val id: Long,
    val uri: String,
    @ColumnInfo(name = "mime_type") val mimeType: String,
)

data class DayStampRow(
    val id: Long,
    @ColumnInfo(name = "sort_taken") val sortTakenMillis: Long,
    @ColumnInfo(name = "date_added") val dateAddedMillis: Long,
    @ColumnInfo(name = "date_modified") val dateModifiedMillis: Long,
)

/**
 * Catalog access. Timeline reads go through [timeline] with SQL from [TimelineSql]: keyset (seek)
 * pagination over `(day, key, id)` row values, newest first, so cost does not grow with depth and
 * no OFFSET walks the library (the only OFFSET is inside one day, for far jumps).
 */
@Dao
interface MediaDao {
    @RawQuery suspend fun timeline(query: RoomRawQuery): List<TimelineRow>

    @RawQuery suspend fun count(query: RoomRawQuery): Int

    @Query("SELECT day, count FROM date_buckets WHERE sort = :sort ORDER BY day DESC")
    suspend fun buckets(sort: Int): List<DayCount>

    @Query("SELECT * FROM date_buckets ORDER BY sort, day DESC")
    suspend fun allBuckets(): List<DateBucketEntity>

    /** The ingest high-water mark (AUTOINCREMENT ids never decrease or get reused). */
    @Query("SELECT COALESCE(MAX(id), 0) FROM media") suspend fun maxId(): Long

    @Query("SELECT * FROM media WHERE id = :id") suspend fun byId(id: Long): MediaEntity?

    /**
     * The row for a content URI, if the catalog has ingested it yet. A file we just wrote exists in
     * MediaStore before the next catalog pass sees it, so callers poll this briefly instead of
     * guessing an id.
     */
    @Query("SELECT * FROM media WHERE uri = :uri LIMIT 1")
    suspend fun byUri(uri: String): MediaEntity?

    /**
     * The row whose URI ends with [suffix] (for example `/images/media/127`). MediaStore reports
     * the volume it inserted into (`external`) while the catalog stores the canonical volume
     * (`external_primary`) for the same file, so the full URI is not a reliable key.
     */
    @Query("SELECT * FROM media WHERE uri LIKE '%' || :suffix LIMIT 1")
    suspend fun byUriSuffix(suffix: String): MediaEntity?

    /** Photos in [ids] whose EXIF metadata has a recorded location. */
    @Query(
        """
        SELECT COUNT(*) FROM media_metadata md JOIN media m ON m.id = md.media_id
        WHERE m.id IN (:ids) AND md.latitude IS NOT NULL AND md.longitude IS NOT NULL
        """
    )
    suspend fun countWithLocation(ids: List<Long>): Int

    /**
     * Photos in [ids] whose metadata row does not exist yet, so location is unknown, not absent.
     */
    @Query(
        """
        SELECT COUNT(*) FROM media m WHERE m.id IN (:ids)
          AND NOT EXISTS (SELECT 1 FROM media_metadata md WHERE md.media_id = m.id)
        """
    )
    suspend fun countWithUnreadLocation(ids: List<Long>): Int

    @Query("SELECT uri FROM media WHERE id IN (:ids) AND accessible = 1 AND hidden = 0")
    suspend fun urisOf(ids: List<Long>): List<String>

    @Query(
        """
        SELECT id, source_item_key, revision, accessible, date_source, sort_taken,
               day_taken, exif_pending, hidden, folder_id, date_taken, date_added,
               date_modified, day_added, day_modified
        FROM media WHERE source_id = :sourceId AND source_item_key IN (:keys)
        """
    )
    suspend fun existing(sourceId: Long, keys: List<String>): List<ExistingRow>

    @Insert suspend fun insert(items: List<MediaEntity>): List<Long>

    @Update suspend fun update(items: List<MediaEntity>)

    @Query("UPDATE media SET accessible = 1 WHERE id IN (:ids) AND accessible = 0")
    suspend fun markAccessible(ids: List<Long>)

    /**
     * The file's content identity changed. The `media_analysis_revision` trigger drops derived rows
     * (text, objects, documents, the cutout hint) in the same transaction.
     */
    @Query("UPDATE media SET revision = :revision WHERE id = :id")
    suspend fun setRevision(id: Long, revision: Long)

    @Query("UPDATE media SET accessible = 0 WHERE id IN (:ids) AND accessible = 1")
    suspend fun markInaccessible(ids: List<Long>)

    @Query("UPDATE media SET accessible = 0 WHERE source_id = :sourceId AND accessible = 1")
    suspend fun markSourceInaccessible(sourceId: Long): Int

    @Query("DELETE FROM media WHERE id IN (:ids)") suspend fun deleteByIds(ids: List<Long>)

    /**
     * Removes a second catalog row for a source key that a restore is about to adopt. The vaulted
     * identity wins; the re-scanned duplicate is the copy. Delete triggers clean its side tables.
     */
    @Query(
        "DELETE FROM media WHERE source_id = :sourceId AND source_item_key = :key AND id != :exceptId"
    )
    suspend fun deleteOtherWithKey(sourceId: Long, key: String, exceptId: Long): Int

    @Query("DELETE FROM media WHERE source_id = :sourceId") suspend fun deleteSource(sourceId: Long)

    /** All owners for a detached/deleted source, including rows already hidden or trashed. */
    @Query(
        "SELECT id FROM media WHERE source_id = :sourceId AND id > :afterId ORDER BY id LIMIT :limit"
    )
    suspend fun sourceIdsPage(sourceId: Long, afterId: Long, limit: Int): List<Long>

    /**
     * Reconcile page. Rows in the *system* trash are skipped: MediaStore no longer reports them,
     * and that is Trash, not deletion (the trash mirror purges them at expiry).
     */
    @Query(
        """
        SELECT id, source_item_key FROM media
        WHERE source_id = :sourceId AND id > :afterId
          AND (hidden & 4) = 0
          AND id NOT IN (SELECT media_id FROM trash WHERE system = 1)
        ORDER BY id LIMIT :limit
        """
    )
    suspend fun keysPage(sourceId: Long, afterId: Long, limit: Int): List<KeyRow>

    /** What the source should report as present: accessible rows minus the system trash. */
    @Query(
        """
        SELECT COUNT(*) FROM media WHERE source_id = :sourceId AND accessible = 1
          AND (hidden & 4) = 0
          AND id NOT IN (SELECT media_id FROM trash WHERE system = 1)
        """
    )
    suspend fun accessibleCount(sourceId: Long): Int

    @Query(
        """
        SELECT id, uri, mime_type FROM media
        WHERE exif_pending = 1 AND accessible = 1 AND hidden = 0 AND id > :afterId
        ORDER BY id LIMIT :limit
        """
    )
    suspend fun exifCandidates(afterId: Long, limit: Int): List<ExifCandidate>

    @Query(
        """
        UPDATE media SET sort_taken = :sortTaken, day_taken = :dayTaken, date_source = :dateSource,
               exif_pending = 0
        WHERE id = :id
        """
    )
    suspend fun applyExifDate(id: Long, sortTaken: Long, dayTaken: Int, dateSource: Int)

    @Query("SELECT EXISTS(SELECT 1 FROM media WHERE exif_pending = 1 AND accessible = 1)")
    suspend fun hasExifPending(): Boolean

    @Query("UPDATE media SET exif_pending = 0 WHERE id IN (:ids)")
    suspend fun clearExifPending(ids: List<Long>)

    @Query(
        """
        SELECT id, sort_taken, date_added, date_modified FROM media
        WHERE source_id = :sourceId AND id > :afterId ORDER BY id LIMIT :limit
        """
    )
    suspend fun dayStampPage(sourceId: Long, afterId: Long, limit: Int): List<DayStampRow>

    @Query(
        """
        UPDATE media SET day_taken = :dayTaken, day_added = :dayAdded, day_modified = :dayModified
        WHERE id = :id
        """
    )
    suspend fun restampDays(id: Long, dayTaken: Int, dayAdded: Int, dayModified: Int)

    @Query("SELECT * FROM media WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<MediaEntity>

    /** Folder backfill (after the v2 migration): rows with a path but no folder yet. */
    @Query(
        """
        SELECT id, source_id, relative_path FROM media
        WHERE folder_id IS NULL AND relative_path IS NOT NULL AND id > :afterId
        ORDER BY id LIMIT :limit
        """
    )
    suspend fun folderlessPage(afterId: Long, limit: Int): List<FolderlessRow>

    /** Folder/exclusion bits are replaced; the Locked bit is never cleared by a folder pass. */
    @Query("UPDATE media SET folder_id = :folderId, hidden = (hidden & 4) | :hidden WHERE id = :id")
    suspend fun assignFolder(id: Long, folderId: Long, hidden: Int)

    @Query("UPDATE media SET hidden = hidden | :bit WHERE id IN (:ids) AND (hidden & :bit) = 0")
    suspend fun setHiddenBit(ids: List<Long>, bit: Int)

    @Query("UPDATE media SET hidden = hidden - :bit WHERE id IN (:ids) AND (hidden & :bit) = :bit")
    suspend fun clearHiddenBit(ids: List<Long>, bit: Int)

    @Query("UPDATE media SET hidden = hidden | 2 WHERE folder_id = :folderId AND (hidden & 2) = 0")
    suspend fun excludeFolder(folderId: Long): Int

    @Query("UPDATE media SET hidden = hidden - 2 WHERE folder_id = :folderId AND (hidden & 2) = 2")
    suspend fun includeFolder(folderId: Long): Int

    /**
     * Ids of timeline-visible rows above [afterId], ascending: pages for the semantic index's
     * visibility bitmap. A covering scan of the leading `(accessible, hidden, ...)` index range.
     */
    @Query(
        "SELECT id FROM media WHERE accessible = 1 AND hidden = 0 AND id > :afterId ORDER BY id LIMIT :limit"
    )
    suspend fun visibleIdsPage(afterId: Long, limit: Int): List<Long>

    // ---- AI index scope ---------------------------------------------------------------------
    //
    // These are the only paging/validation queries that add `folder_prefs.ai_indexed`. The library
    // keeps using the visible queries above: turning a folder out of AI scope must not remove one
    // photo from All, Folders or the viewer.

    /** Timeline-visible ids inside the AI scope, ascending: the indexing plan's corpus. */
    @Query(
        """
        SELECT m.id FROM media m
        WHERE m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA} AND m.id > :afterId
        ORDER BY m.id LIMIT :limit
        """
    )
    suspend fun indexableIdsPage(afterId: Long, limit: Int): List<Long>

    /** Which of [ids] are visible **and** in the AI scope; used before queueing changed media. */
    @Query(
        """
        SELECT m.id FROM media m
        WHERE m.id IN (:ids) AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}
        """
    )
    suspend fun indexableIds(ids: List<Long>): List<Long>

    /** Visible ids in one folder that are in the AI scope, for a targeted re-add. */
    @Query(
        """
        SELECT m.id FROM media m
        WHERE m.folder_id = :folderId AND m.accessible = 1 AND m.hidden = 0
          AND ${IndexScope.MEDIA} AND m.id > :afterId
        ORDER BY m.id LIMIT :limit
        """
    )
    suspend fun indexableFolderIdsPage(folderId: Long, afterId: Long, limit: Int): List<Long>

    /** The denominator every AI progress percentage uses. */
    @Query(
        """
        SELECT COUNT(*) FROM media m
        WHERE m.kind = 0 AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}
        """
    )
    suspend fun indexableCount(): Int

    @Query(
        """
        SELECT COUNT(*) FROM media m
        WHERE m.kind = 0 AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}
        """
    )
    fun observeIndexableCount(): kotlinx.coroutines.flow.Flow<Int>

    /** Visible count (the sum of the Taken buckets equals it; this reads the small table). */
    @Query("SELECT IFNULL(SUM(count), 0) FROM date_buckets WHERE sort = 0")
    suspend fun visibleCount(): Int

    @Query("SELECT IFNULL(SUM(count), 0) FROM date_buckets WHERE sort = 0")
    fun observeVisibleCount(): kotlinx.coroutines.flow.Flow<Int>

    @Query(
        """
        SELECT id, uri, kind, duration_ms, revision, orientation_degrees, sort_taken AS sort_key,
               day_taken AS day
        FROM media WHERE id IN (:ids) AND accessible = 1 AND hidden = 0
        """
    )
    suspend fun visibleRows(ids: List<Long>): List<TimelineRow>

    @Query(
        """
        SELECT id, uri, kind, duration_ms, revision, orientation_degrees, date_added AS sort_key,
               day_added AS day
        FROM media WHERE id IN (:ids) AND accessible = 1 AND hidden = 0
        """
    )
    suspend fun visibleRowsByAdded(ids: List<Long>): List<TimelineRow>

    @Query(
        """
        SELECT id, uri, kind, duration_ms, revision, orientation_degrees, date_modified AS sort_key,
               day_modified AS day
        FROM media WHERE id IN (:ids) AND accessible = 1 AND hidden = 0
        """
    )
    suspend fun visibleRowsByModified(ids: List<Long>): List<TimelineRow>
}

data class FolderlessRow(
    val id: Long,
    @ColumnInfo(name = "source_id") val sourceId: Long,
    @ColumnInfo(name = "relative_path") val relativePath: String,
)

data class DayCount(val day: Int, val count: Int)
