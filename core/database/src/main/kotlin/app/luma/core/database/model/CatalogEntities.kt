package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * Item count per (sort mode, local day), maintained by SQLite triggers on `media` (see
 * [app.luma.core.database.CatalogTriggers]) so it is always exactly consistent with the rows the
 * timeline queries return. A few thousand rows even for decades of photos: the grid layout, rail
 * landmarks and date jumps read this table, never `media`.
 *
 * [sort] is the `MediaSort` ordinal, [day] an epoch day (`TimelineDay.UNDATED` for undated).
 */
@Entity(tableName = "date_buckets", primaryKeys = ["sort", "day"])
data class DateBucketEntity(val sort: Int, val day: Int, val count: Int)

/**
 * A media source (MediaStore volume, SAF tree, synthetic fixture) with its sync state. Scope and
 * availability live here, separate from item existence.
 */
@Entity(tableName = "sources", indices = [Index("kind", "locator", unique = true)])
data class SourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** `SourceKind` ordinal. */
    val kind: Int,
    /** MediaStore volume name, SAF tree URI, or the synthetic locator. */
    val locator: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    /** `SourceAccess` ordinal at the last sync. */
    val access: Int,
    val removable: Boolean,
    /** MediaStore version at the last completed sync; a different value forces a full rescan. */
    @ColumnInfo(name = "sync_version") val syncVersion: String?,
    /** MediaStore generation at the last completed sync, or -1. */
    @ColumnInfo(name = "sync_generation") val syncGeneration: Long,
    /** Zone the day columns were computed in; a change re-stamps days. */
    @ColumnInfo(name = "zone_id") val zoneId: String?,
    @ColumnInfo(name = "last_sync_millis") val lastSyncMillis: Long,
)
