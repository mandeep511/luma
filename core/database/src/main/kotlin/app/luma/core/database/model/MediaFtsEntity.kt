package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Fts5
import androidx.room3.PrimaryKey

/**
 * FTS5 index for exact/literal search: file name, folder path, place name and OCR text. `rowid`
 * equals `media.id`. [displayName] and [folderPath] are kept in step with `media` by triggers (see
 * [app.luma.core.database.CatalogTriggers]); [place] and [ocr] are written when the details pass or
 * OCR results land. Semantic vectors live in `media_vectors`, never here.
 */
@Fts5
@Entity(tableName = "media_fts")
data class MediaFtsEntity(
    @PrimaryKey @ColumnInfo(name = "rowid") val rowId: Long,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "folder_path") val folderPath: String,
    val place: String,
    val ocr: String,
)
