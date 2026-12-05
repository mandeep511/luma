package app.luma.core.database.dao

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.RoomRawQuery
import androidx.room3.Update
import androidx.room3.Upsert
import app.luma.core.database.model.CollectionEntity
import app.luma.core.database.model.CollectionMemberEntity
import app.luma.core.database.model.FavoriteEntity
import app.luma.core.database.model.MoveItemEntity
import app.luma.core.database.model.MoveOpEntity
import app.luma.core.database.model.TrashEntity
import kotlinx.coroutines.flow.Flow

/** A collection plus its resolved cover (pinned cover if still visible, else newest member). */
data class CollectionRow(
    val id: Long,
    val kind: Int,
    val name: String,
    @ColumnInfo(name = "item_count") val itemCount: Int,
    @ColumnInfo(name = "cover_media_id") val coverMediaId: Long?,
    @ColumnInfo(name = "cover_pinned") val coverPinned: Boolean,
    @ColumnInfo(name = "created_at") val createdAtMillis: Long,
    @ColumnInfo(name = "updated_at") val updatedAtMillis: Long,
    @ColumnInfo(name = "query_json") val queryJson: String?,
    val pinned: Boolean,
    @ColumnInfo(name = "cover_visible") val coverVisible: Boolean,
    @ColumnInfo(name = "auto_cover") val autoCover: Long?,
    /** Coordinates of the effective cover, resolved here so the card draws on its first frame. */
    @ColumnInfo(name = "cover_uri") val coverUri: String?,
    @ColumnInfo(name = "cover_revision") val coverRevision: Long,
    @ColumnInfo(name = "cover_orientation") val coverOrientation: Int,
    @ColumnInfo(name = "auto_uri") val autoUri: String?,
    @ColumnInfo(name = "auto_revision") val autoRevision: Long,
    @ColumnInfo(name = "auto_orientation") val autoOrientation: Int,
)

data class TrashRow(
    @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "source_id") val sourceId: Long,
    val uri: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    val kind: Int,
    val revision: Long,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    @ColumnInfo(name = "original_relative_path") val originalRelativePath: String?,
    @ColumnInfo(name = "trashed_at") val trashedAtMillis: Long,
    @ColumnInfo(name = "expires_at") val expiresAtMillis: Long,
    val system: Boolean,
)

private const val COLLECTION_SELECT =
    """
    SELECT cc.id, cc.kind, cc.name, cc.item_count, cc.cover_media_id, cc.cover_pinned,
           cc.created_at, cc.updated_at, cc.query_json, cc.pinned, cc.cover_visible, cc.auto_cover,
           cm.uri AS cover_uri, IFNULL(cm.revision, 0) AS cover_revision,
           IFNULL(cm.orientation_degrees, 0) AS cover_orientation,
           am.uri AS auto_uri, IFNULL(am.revision, 0) AS auto_revision,
           IFNULL(am.orientation_degrees, 0) AS auto_orientation
    FROM (
        SELECT c.id, c.kind, c.name, c.item_count, c.cover_media_id, c.cover_pinned, c.created_at,
               c.updated_at, c.query_json, c.pinned,
               EXISTS (SELECT 1 FROM media cm0 WHERE cm0.id = c.cover_media_id
                       AND cm0.accessible = 1 AND cm0.hidden = 0) AS cover_visible,
               (SELECT mm.media_id FROM collection_members mm
                  JOIN media m ON m.id = mm.media_id
                 WHERE mm.collection_id = c.id AND m.accessible = 1 AND m.hidden = 0
                 ORDER BY mm.sort_key DESC, mm.media_id DESC LIMIT 1) AS auto_cover
        FROM collections c
    ) cc
    LEFT JOIN media cm ON cm.id = cc.cover_media_id
    LEFT JOIN media am ON am.id = cc.auto_cover
    """

@Dao
interface LibraryDao {
    // ---- collections ----

    /** Pinned first (by name), then most recently updated. */
    @Query(
        "$COLLECTION_SELECT ORDER BY cc.pinned DESC, " +
            "CASE WHEN cc.pinned = 1 THEN cc.name END COLLATE NOCASE ASC, cc.updated_at DESC, " +
            "cc.id DESC"
    )
    fun observeCollections(): Flow<List<CollectionRow>>

    @Query("$COLLECTION_SELECT WHERE cc.id = :id")
    fun observeCollection(id: Long): Flow<CollectionRow?>

    @Query("SELECT * FROM collections WHERE id = :id")
    suspend fun collection(id: Long): CollectionEntity?

    @Insert suspend fun insertCollection(collection: CollectionEntity): Long

    @Update suspend fun updateCollection(collection: CollectionEntity)

    @Query("DELETE FROM collections WHERE id = :id") suspend fun deleteCollection(id: Long)

    @Query("UPDATE collections SET updated_at = :now WHERE id = :id")
    suspend fun touch(id: Long, now: Long)

    @Query(
        "UPDATE collections SET item_count = :count, cover_media_id = :cover WHERE id = :id AND kind = 1"
    )
    suspend fun setLiveSummary(id: Long, count: Int, cover: Long?)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMembers(members: List<CollectionMemberEntity>): List<Long>

    @Query("DELETE FROM collection_members WHERE collection_id = :id AND media_id IN (:mediaIds)")
    suspend fun deleteMembers(id: Long, mediaIds: List<Long>)

    @Query("SELECT * FROM collection_members WHERE collection_id = :id AND media_id IN (:mediaIds)")
    suspend fun members(id: Long, mediaIds: List<Long>): List<CollectionMemberEntity>

    @Query("SELECT * FROM collection_members WHERE collection_id = :id")
    suspend fun allMembers(id: Long): List<CollectionMemberEntity>

    @Query("DELETE FROM collection_members WHERE collection_id = :id")
    suspend fun deleteAllMembers(id: Long)

    @Query(
        "SELECT collection_id FROM collection_members WHERE media_id = :mediaId ORDER BY collection_id"
    )
    fun observeCollectionsOf(mediaId: Long): Flow<List<Long>>

    @Query(
        "SELECT collection_id FROM collection_members WHERE media_id = :mediaId ORDER BY collection_id"
    )
    suspend fun collectionsOf(mediaId: Long): List<Long>

    /** Member page; built by the data layer with row-value keyset SQL. */
    @RawQuery suspend fun page(query: RoomRawQuery): List<TimelineRow>

    // ---- favorites ----

    @Query("SELECT media_id FROM favorites") fun observeFavoriteIds(): Flow<List<Long>>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE media_id = :id)")
    fun observeIsFavorite(id: Long): Flow<Boolean>

    @Query("SELECT EXISTS(SELECT 1 FROM favorites WHERE media_id = :id)")
    suspend fun isFavorite(id: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertFavorites(favorites: List<FavoriteEntity>)

    @Query("DELETE FROM favorites WHERE media_id IN (:ids)")
    suspend fun deleteFavorites(ids: List<Long>)

    @RawQuery suspend fun favoritesPage(query: RoomRawQuery): List<FavoriteEntity>

    // ---- trash ----

    @Query(
        """
        SELECT t.media_id, t.source_id, m.uri, m.display_name, m.kind, m.revision,
               m.orientation_degrees, m.duration_ms, t.original_relative_path, t.trashed_at,
               t.expires_at, t.system
        FROM trash t JOIN media m ON m.id = t.media_id
        WHERE m.accessible = 1
        ORDER BY t.trashed_at DESC, t.media_id DESC
        """
    )
    fun observeTrash(): Flow<List<TrashRow>>

    @Query("SELECT COUNT(*) FROM trash t JOIN media m ON m.id = t.media_id WHERE m.accessible = 1")
    fun observeTrashCount(): Flow<Int>

    @Upsert suspend fun upsertTrash(rows: List<TrashEntity>)

    @Query("SELECT * FROM trash WHERE media_id IN (:ids)")
    suspend fun trashRows(ids: List<Long>): List<TrashEntity>

    @Query("SELECT media_id FROM trash") suspend fun allTrashIds(): List<Long>

    @Query("DELETE FROM trash WHERE media_id IN (:ids)") suspend fun deleteTrash(ids: List<Long>)

    @Query("UPDATE trash SET confirmed = 1 WHERE media_id IN (:ids)")
    suspend fun confirmTrash(ids: List<Long>)

    @Query("SELECT * FROM trash WHERE expires_at <= :now ORDER BY expires_at LIMIT :limit")
    suspend fun expiredTrash(now: Long, limit: Int): List<TrashEntity>

    // ---- move journal ----

    @Insert suspend fun insertMoveOp(op: MoveOpEntity): Long

    @Insert suspend fun insertMoveItems(items: List<MoveItemEntity>)

    @Update suspend fun updateMoveItem(item: MoveItemEntity)

    @Query("SELECT * FROM move_items WHERE op_id = :opId ORDER BY media_id")
    suspend fun moveItems(opId: Long): List<MoveItemEntity>

    @Query("SELECT * FROM move_ops WHERE state = 0 ORDER BY id")
    suspend fun runningMoveOps(): List<MoveOpEntity>

    @Query("SELECT * FROM move_ops WHERE id = :id") suspend fun moveOp(id: Long): MoveOpEntity?

    @Query("UPDATE move_ops SET state = 1, finished_at = :now WHERE id = :id")
    suspend fun finishMoveOp(id: Long, now: Long)

    /** History is kept, bounded: finished ops older than [before] are dropped. */
    @Query(
        "DELETE FROM move_items WHERE op_id IN (SELECT id FROM move_ops WHERE state = 1 AND finished_at < :before)"
    )
    suspend fun pruneMoveItems(before: Long)

    @Query("DELETE FROM move_ops WHERE state = 1 AND finished_at < :before")
    suspend fun pruneMoveOps(before: Long)
}
