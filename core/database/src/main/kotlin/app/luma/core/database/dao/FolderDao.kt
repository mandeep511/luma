package app.luma.core.database.dao

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert
import app.luma.core.database.model.FolderEntity
import app.luma.core.database.model.FolderPrefsEntity
import kotlinx.coroutines.flow.Flow

/** A folder with its preferences and source state: everything a Folders row needs, one query. */
data class FolderSummaryRow(
    val id: Long,
    @ColumnInfo(name = "source_id") val sourceId: Long,
    @ColumnInfo(name = "relative_path") val relativePath: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "item_count") val itemCount: Int,
    @ColumnInfo(name = "cover_media_id") val coverMediaId: Long?,
    @ColumnInfo(name = "latest_sort_time") val latestSortTimeMillis: Long?,
    @ColumnInfo(name = "has_nomedia") val hasNoMedia: Boolean,
    /** Cover coordinates from the same query the list runs, so a returning page can draw at once. */
    @ColumnInfo(name = "cover_uri") val coverUri: String?,
    @ColumnInfo(name = "cover_revision") val coverRevision: Long,
    @ColumnInfo(name = "cover_orientation") val coverOrientation: Int,
    val pinned: Boolean,
    @ColumnInfo(name = "pin_order") val pinOrder: Int,
    val excluded: Boolean,
    @ColumnInfo(name = "custom_label") val customLabel: String?,
    @ColumnInfo(name = "ai_indexed") val indexed: Boolean,
    @ColumnInfo(name = "source_kind") val sourceKind: Int,
    @ColumnInfo(name = "source_label") val sourceLabel: String,
    @ColumnInfo(name = "source_access") val sourceAccess: Int,
    @ColumnInfo(name = "source_last_sync") val sourceLastSyncMillis: Long,
)

data class FolderKeyRow(
    val id: Long,
    @ColumnInfo(name = "relative_path") val relativePath: String,
    val excluded: Boolean,
)

@Dao
interface FolderDao {
    @Query("SELECT * FROM folders ORDER BY latest_sort_time DESC, id DESC")
    fun observeAll(): Flow<List<FolderEntity>>

    @Upsert suspend fun upsert(folders: List<FolderEntity>)

    /**
     * Folders that have visible items, plus folders of unavailable sources (listed as unavailable,
     * never as deleted). Reads `folders`, `folder_prefs`, `sources` and the cover's `media` row (a
     * few hundred rows); media writes do not invalidate it unless a trigger changed a folder row or
     * the folder's cover changed. The cover join is what lets a card paint on its first frame
     * instead of resolving its cover in a second catalog trip.
     */
    @Query(
        """
        SELECT f.id, f.source_id, f.relative_path, f.display_name, f.item_count, f.cover_media_id,
               f.latest_sort_time, f.has_nomedia,
               IFNULL(p.pinned, 0) AS pinned, IFNULL(p.pin_order, 0) AS pin_order,
               IFNULL(p.excluded, 0) AS excluded, p.custom_label,
               IFNULL(p.ai_indexed, 1) AS ai_indexed,
               s.kind AS source_kind, s.display_name AS source_label, s.access AS source_access,
               s.last_sync_millis AS source_last_sync,
               cm.uri AS cover_uri, IFNULL(cm.revision, 0) AS cover_revision,
               IFNULL(cm.orientation_degrees, 0) AS cover_orientation
        FROM folders f
        JOIN sources s ON s.id = f.source_id
        LEFT JOIN folder_prefs p ON p.folder_id = f.id
        LEFT JOIN media cm ON cm.id = f.cover_media_id
        WHERE f.item_count > 0 OR s.access >= 2 OR IFNULL(p.excluded, 0) = 1
        ORDER BY pinned DESC, pin_order ASC, f.latest_sort_time DESC, f.id DESC
        """
    )
    fun observeSummaries(): Flow<List<FolderSummaryRow>>

    @Query(
        """
        SELECT f.id, f.source_id, f.relative_path, f.display_name, f.item_count, f.cover_media_id,
               f.latest_sort_time, f.has_nomedia,
               IFNULL(p.pinned, 0) AS pinned, IFNULL(p.pin_order, 0) AS pin_order,
               IFNULL(p.excluded, 0) AS excluded, p.custom_label,
               IFNULL(p.ai_indexed, 1) AS ai_indexed,
               s.kind AS source_kind, s.display_name AS source_label, s.access AS source_access,
               s.last_sync_millis AS source_last_sync,
               cm.uri AS cover_uri, IFNULL(cm.revision, 0) AS cover_revision,
               IFNULL(cm.orientation_degrees, 0) AS cover_orientation
        FROM folders f
        JOIN sources s ON s.id = f.source_id
        LEFT JOIN folder_prefs p ON p.folder_id = f.id
        LEFT JOIN media cm ON cm.id = f.cover_media_id
        WHERE f.id = :id
        """
    )
    fun observeSummary(id: Long): Flow<FolderSummaryRow?>

    @Query("SELECT * FROM folders WHERE id = :id") suspend fun byId(id: Long): FolderEntity?

    @Query(
        """
        SELECT f.id, f.relative_path, IFNULL(p.excluded, 0) AS excluded FROM folders f
        LEFT JOIN folder_prefs p ON p.folder_id = f.id
        WHERE f.source_id = :sourceId AND f.relative_path IN (:paths)
        """
    )
    suspend fun keys(sourceId: Long, paths: List<String>): List<FolderKeyRow>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(folders: List<FolderEntity>): List<Long>

    @Query("SELECT * FROM folder_prefs WHERE folder_id = :id")
    suspend fun prefs(id: Long): FolderPrefsEntity?

    @Upsert suspend fun upsertPrefs(prefs: FolderPrefsEntity)

    @Upsert suspend fun upsertPrefs(prefs: List<FolderPrefsEntity>)

    @Query("SELECT IFNULL(MAX(pin_order), 0) FROM folder_prefs WHERE pinned = 1")
    suspend fun maxPinOrder(): Int

    @Query("SELECT * FROM folder_prefs WHERE pinned = 1 ORDER BY pin_order")
    suspend fun pinned(): List<FolderPrefsEntity>

    @Query("SELECT folder_id FROM folder_prefs WHERE excluded = 1")
    suspend fun excludedIds(): List<Long>

    @Query("SELECT folder_id FROM folder_prefs WHERE excluded = 1")
    fun observeExcludedIds(): Flow<List<Long>>

    @Query(
        "UPDATE folders SET has_nomedia = :flag WHERE source_id = :sourceId AND relative_path IN (:paths)"
    )
    suspend fun setNoMedia(sourceId: Long, paths: List<String>, flag: Boolean)

    @Query("UPDATE folders SET has_nomedia = 0 WHERE source_id = :sourceId AND has_nomedia = 1")
    suspend fun clearNoMedia(sourceId: Long)
}
