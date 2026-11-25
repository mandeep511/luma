package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * Cached folder summary. Rows are created by sync as new relative paths appear; [itemCount],
 * [coverMediaId] and [latestSortTimeMillis] are maintained by SQLite triggers on `media`
 * ([app.luma.core.database.CatalogTriggers]) in the same transaction as the row change, so opening
 * Folders never walks storage or counts rows.
 *
 * Counts cover items that are in scope and not in Trash; items of an excluded folder still count
 * (the folder itself is flagged excluded).
 */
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
    /** Without trailing slash: `DCIM/Camera`. */
    @ColumnInfo(name = "relative_path") val relativePath: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "item_count") val itemCount: Int,
    @ColumnInfo(name = "cover_media_id") val coverMediaId: Long?,
    @ColumnInfo(name = "latest_sort_time") val latestSortTimeMillis: Long?,
    /** Best effort: a `.nomedia` file was visible to Gallery in this folder at the last sync. */
    @ColumnInfo(name = "has_nomedia", defaultValue = "0") val hasNoMedia: Boolean = false,
)

/** User presentation preferences for a folder. Never moves or renames anything on disk. */
@Entity(tableName = "folder_prefs")
data class FolderPrefsEntity(
    @PrimaryKey @ColumnInfo(name = "folder_id") val folderId: Long,
    val pinned: Boolean,
    @ColumnInfo(name = "pin_order") val pinOrder: Int,
    val excluded: Boolean,
    @ColumnInfo(name = "custom_label") val customLabel: String?,
    /**
     * Whether photos here feed on-device AI indexing. Absent rows and new folders default on, so
     * the scope never shrinks silently when the library gains a folder.
     */
    @ColumnInfo(name = "ai_indexed", defaultValue = "1") val indexed: Boolean = true,
)
