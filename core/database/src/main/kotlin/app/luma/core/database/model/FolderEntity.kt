package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/** Cached folder summary, maintained incrementally during sync (never by walking storage). */
@Entity(
    tableName = "folders",
    indices =
        [
            Index("source_id", "relative_path", unique = true),
            Index("latest_sort_time", "id"),
        ],
)
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "source_id") val sourceId: Long,
    @ColumnInfo(name = "relative_path") val relativePath: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "item_count") val itemCount: Int,
    @ColumnInfo(name = "cover_media_id") val coverMediaId: Long?,
    @ColumnInfo(name = "latest_sort_time") val latestSortTimeMillis: Long?,
)
