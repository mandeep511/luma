package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * One catalog row per media item. Sort keys are indexed together with the stable id so keyset
 * paging (`sort_key < ? OR (sort_key = ? AND id < ?)`) is an index range scan at any depth, with a
 * deterministic order for identical timestamps (burst shots, bulk imports).
 */
@Entity(
    tableName = "media",
    indices =
        [
            Index("sort_taken", "id"),
            Index("date_added", "id"),
            Index("date_modified", "id"),
            Index("folder_id", "sort_taken", "id"),
            Index("source_id", "source_item_key", unique = true),
        ],
)
data class MediaEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "source_id") val sourceId: Long,
    @ColumnInfo(name = "source_item_key") val sourceItemKey: String,
    val uri: String,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    /** 0 = image, 1 = video. */
    val kind: Int,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "width_px") val widthPx: Int,
    @ColumnInfo(name = "height_px") val heightPx: Int,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    @ColumnInfo(name = "date_taken") val dateTakenMillis: Long?,
    @ColumnInfo(name = "date_added") val dateAddedMillis: Long,
    @ColumnInfo(name = "date_modified") val dateModifiedMillis: Long,
    /** Normalized chronological key: date_taken when valid, else date_modified. Never null. */
    @ColumnInfo(name = "sort_taken") val sortTakenMillis: Long,
    @ColumnInfo(name = "folder_id") val folderId: Long?,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    val revision: Long,
)
