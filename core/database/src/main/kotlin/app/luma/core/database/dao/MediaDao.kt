package app.luma.core.database.dao

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.RoomRawQuery
import androidx.room3.Update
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

    @Query("SELECT uri FROM media WHERE id IN (:ids) AND accessible = 1")
    suspend fun urisOf(ids: List<Long>): List<String>

    @Query(
        """
        SELECT id, source_item_key, revision, accessible, date_source, sort_taken,
               day_taken, exif_pending
        FROM media WHERE source_id = :sourceId AND source_item_key IN (:keys)
        """
    )
    suspend fun existing(sourceId: Long, keys: List<String>): List<ExistingRow>

    @Insert suspend fun insert(items: List<MediaEntity>)

    @Update suspend fun update(items: List<MediaEntity>)

    @Query("UPDATE media SET accessible = 1 WHERE id IN (:ids) AND accessible = 0")
    suspend fun markAccessible(ids: List<Long>)

    @Query("UPDATE media SET accessible = 0 WHERE id IN (:ids) AND accessible = 1")
    suspend fun markInaccessible(ids: List<Long>)

    @Query("UPDATE media SET accessible = 0 WHERE source_id = :sourceId AND accessible = 1")
    suspend fun markSourceInaccessible(sourceId: Long): Int

    @Query("DELETE FROM media WHERE id IN (:ids)") suspend fun deleteByIds(ids: List<Long>)

    @Query("DELETE FROM media WHERE source_id = :sourceId") suspend fun deleteSource(sourceId: Long)

    @Query(
        """
        SELECT id, source_item_key FROM media
        WHERE source_id = :sourceId AND id > :afterId ORDER BY id LIMIT :limit
        """
    )
    suspend fun keysPage(sourceId: Long, afterId: Long, limit: Int): List<KeyRow>

    @Query("SELECT COUNT(*) FROM media WHERE source_id = :sourceId AND accessible = 1")
    suspend fun accessibleCount(sourceId: Long): Int

    @Query(
        """
        SELECT id, uri, mime_type FROM media
        WHERE exif_pending = 1 AND accessible = 1 AND id > :afterId ORDER BY id LIMIT :limit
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
}

data class DayCount(val day: Int, val count: Int)
