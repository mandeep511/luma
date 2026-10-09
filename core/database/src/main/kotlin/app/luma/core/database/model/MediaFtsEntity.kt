package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Fts5
import androidx.room3.PrimaryKey

/**
 * Placeholder FTS5 index for exact/literal search (file name, folder, later OCR text). `rowid`
 * equals `media.id`. Semantic vectors are a separate store and never live in this table.
 */
@Fts5
@Entity(tableName = "media_fts")
data class MediaFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "folder_path") val folderPath: String,
)
