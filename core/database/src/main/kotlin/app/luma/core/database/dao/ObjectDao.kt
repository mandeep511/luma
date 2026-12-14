package app.luma.core.database.dao

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.RoomRawQuery
import androidx.room3.Upsert
import app.luma.core.database.IndexScope
import app.luma.core.database.model.MediaObjectEntity
import kotlinx.coroutines.flow.Flow

/** One label on one photo, for the viewer's "In this photo" row. */
data class MediaObjectRow(
    val label: String,
    @ColumnInfo(name = "class_id") val classId: Int,
    val count: Int,
    @ColumnInfo(name = "best_score") val bestScore: Float,
)

/** A literal object hit: the media cell plus the matched label and its best confidence. */
data class ObjectHitRow(
    val id: Long,
    val uri: String,
    val kind: Int,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    val revision: Long,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    val label: String,
    @ColumnInfo(name = "best_score") val bestScore: Float,
)

/** A label with how many photos have it and (for Things) a couple of preview media ids. */
data class ThingRow(
    val label: String,
    @ColumnInfo(name = "class_id") val classId: Int,
    @ColumnInfo(name = "photo_count") val photoCount: Int,
    /** Comma-separated media ids, best match first; null when the caller does not need previews. */
    val previews: String?,
)

/**
 * Object-label catalog (`media_objects`). Every read joins `media` and requires the row's revision
 * to still be the file's current revision, so a re-detected or changed photo never answers with a
 * label the photo no longer has.
 */
@Dao
interface ObjectDao {
    @Upsert suspend fun upsert(rows: List<MediaObjectEntity>)

    @Query("DELETE FROM media_objects WHERE media_id = :mediaId")
    suspend fun deleteForMedia(mediaId: Long)

    @Query("DELETE FROM media_objects WHERE media_id IN (:mediaIds)")
    suspend fun deleteForMediaIds(mediaIds: List<Long>)

    /** Photos with at least one current object label; real results only. */
    @Query(
        """
        SELECT COUNT(DISTINCT o.media_id) FROM media_objects o
        JOIN media m ON m.id = o.media_id AND m.revision = o.revision
        WHERE m.kind = 0 AND m.accessible = 1 AND m.hidden = 0 AND ${IndexScope.MEDIA}
        """
    )
    fun observeMediaCount(): Flow<Int>

    @Query(
        """
        SELECT o.label, o.class_id, o.count, o.best_score FROM media_objects o
        JOIN media m ON m.id = o.media_id AND m.revision = o.revision
        WHERE o.media_id = :mediaId AND m.accessible = 1 AND m.hidden = 0
        ORDER BY o.best_score DESC, o.count DESC, o.label ASC
        """
    )
    fun observeLabelsFor(mediaId: Long): Flow<List<MediaObjectRow>>

    /** Label suggestions for the search field, most common first. */
    @Query(
        """
        SELECT o.label AS label, COUNT(DISTINCT o.media_id) AS n FROM media_objects o
        JOIN media m ON m.id = o.media_id AND m.revision = o.revision
        WHERE m.accessible = 1 AND m.hidden = 0
          AND o.label LIKE :prefix || '%' ESCAPE '\'
        GROUP BY o.label ORDER BY n DESC, o.label ASC LIMIT :limit
        """
    )
    suspend fun labelsLike(prefix: String, limit: Int): List<LabelRow>

    /** Top labels with their photo counts and two preview ids each, for the Things space. */
    @Query(
        """
        SELECT g.label AS label, g.class_id AS class_id, g.photo_count AS photo_count,
          (SELECT group_concat(media_id) FROM (
             SELECT o2.media_id AS media_id FROM media_objects o2
             JOIN media m2 ON m2.id = o2.media_id AND m2.revision = o2.revision
             WHERE o2.label = g.label AND m2.accessible = 1 AND m2.hidden = 0
             ORDER BY o2.best_score DESC, m2.sort_taken DESC, m2.id DESC LIMIT 2)) AS previews
        FROM (
          SELECT o.label AS label, o.class_id AS class_id,
                 COUNT(DISTINCT o.media_id) AS photo_count
          FROM media_objects o JOIN media m ON m.id = o.media_id AND m.revision = o.revision
          WHERE m.accessible = 1 AND m.hidden = 0
          GROUP BY o.label, o.class_id
        ) g
        ORDER BY g.photo_count DESC, g.label ASC LIMIT :limit
        """
    )
    fun observeTopLabels(limit: Int): Flow<List<ThingRow>>

    /**
     * Literal label hits. The caller supplies the `WHERE ... IN` labels and scope SQL; rows always
     * join the current revision and visible media.
     */
    @RawQuery suspend fun hits(query: RoomRawQuery): List<ObjectHitRow>

    /**
     * Deletes rows whose media is gone or has a newer revision. Visibility is a read filter, not a
     * reason to throw away a committed result: a photo restored from Trash keeps its labels.
     */
    @Query(
        """
        DELETE FROM media_objects WHERE rowid IN (
          SELECT o.rowid FROM media_objects o
          LEFT JOIN media m ON m.id = o.media_id
          WHERE m.id IS NULL OR m.revision != o.revision
          LIMIT :limit
        )
        """
    )
    suspend fun pruneStale(limit: Int): Int
}
