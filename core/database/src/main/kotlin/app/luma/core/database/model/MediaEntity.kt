package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * One catalog row per media item.
 *
 * Every sort mode has a key column and a precomputed local-day column (epoch day in the zone that
 * was current at ingest, DST-correct). Timeline queries order by `(day, key, id)`, not by the key
 * alone, so the order of rows is by construction identical to the order of the `date_buckets`
 * counts the grid is laid out from, even across zone changes. Each mode has one composite index
 * `(accessible, day, key, id)`: keyset paging is an index range scan at any depth, with a
 * deterministic order for identical timestamps (bursts, bulk imports).
 *
 * `id` is AUTOINCREMENT, so it doubles as the ingest sequence: a timeline snapshot taken at max id
 * `S` hides rows with `id > S`, and new imports wait behind the "New items" action instead of
 * shifting the grid under the user's finger.
 *
 * `accessible = 0` hides a row that the current grant (partial access, detached SD card) cannot
 * reach. Reduced scope is never treated as deletion; rows come back when access does.
 *
 * `hidden` is a Gallery-side visibility bit set ([HIDDEN_TRASHED], [HIDDEN_EXCLUDED]), separate
 * from scope so sync never clobbers it. A row is on the timeline only when `accessible = 1 AND
 * hidden = 0`; both columns lead every timeline index, so the filter stays an index range.
 */
@Entity(
    tableName = "media",
    indices =
        [
            Index("accessible", "hidden", "day_taken", "sort_taken", "id"),
            Index("accessible", "hidden", "day_added", "date_added", "id"),
            Index("accessible", "hidden", "day_modified", "date_modified", "id"),
            // Folder pages and the trigger-maintained folder cover probe.
            Index("folder_id", "accessible", "sort_taken", "id"),
            Index("source_id", "source_item_key", unique = true),
            // (source_id, rowid): per-source keyset pages (reconcile, re-stamp) without sorting.
            Index("source_id"),
            // EXIF backfill finds pending rows without scanning the library.
            Index("exif_pending", "id"),
        ],
)
data class MediaEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "source_id") val sourceId: Long,
    @ColumnInfo(name = "source_item_key") val sourceItemKey: String,
    val uri: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "relative_path") val relativePath: String?,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    /** 0 = image, 1 = video. */
    val kind: Int,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "width_px") val widthPx: Int,
    @ColumnInfo(name = "height_px") val heightPx: Int,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    /** Capture time as reported by the source; null when it reported none. */
    @ColumnInfo(name = "date_taken") val dateTakenMillis: Long?,
    @ColumnInfo(name = "date_added") val dateAddedMillis: Long,
    @ColumnInfo(name = "date_modified") val dateModifiedMillis: Long,
    /** Resolved chronological key (see MediaDateResolver). Long.MIN_VALUE when undated. */
    @ColumnInfo(name = "sort_taken") val sortTakenMillis: Long,
    /** `DateSource` ordinal: where [sortTakenMillis] came from. */
    @ColumnInfo(name = "date_source") val dateSource: Int,
    @ColumnInfo(name = "day_taken") val dayTaken: Int,
    @ColumnInfo(name = "day_added") val dayAdded: Int,
    @ColumnInfo(name = "day_modified") val dayModified: Int,
    @ColumnInfo(name = "folder_id") val folderId: Long?,
    @ColumnInfo(name = "duration_ms") val durationMillis: Long?,
    val revision: Long,
    /** 1 when the current grant can read the item; 0 = out of scope (not deleted). */
    val accessible: Int = 1,
    /** 1 = EXIF capture time not read yet (only items whose source had no capture time). */
    @ColumnInfo(name = "exif_pending") val exifPending: Int = 0,
    /** Bit flags, see [HIDDEN_TRASHED] / [HIDDEN_EXCLUDED]; 0 = visible. */
    @ColumnInfo(name = "hidden", defaultValue = "0") val hidden: Int = 0,
) {
    companion object {
        /** In Trash (system or Gallery-managed). Hidden at once, before the provider confirms. */
        const val HIDDEN_TRASHED: Int = 1

        /** In a folder the user excluded from view (also removed from search and AI). */
        const val HIDDEN_EXCLUDED: Int = 2

        /**
         * In the Locked folder: the file lives in app-private storage and this row is excluded from
         * every library, search, People, Memories and indexer query. Kept separate from Trash so a
         * restore never resurrects a locked photo into the library.
         */
        const val HIDDEN_LOCKED: Int = 4
    }
}
