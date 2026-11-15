package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * The durable record of one photo's private copy.
 *
 * The catalog row stays the identity (dates, day buckets, revision); this table is the file
 * contract. [state] is the two-phase move marker, so a process killed at any point resolves in one
 * direction: [MOVING] is not visible anywhere and its file is disposable; [READY] is a Locked photo
 * whose MediaStore source may still need deleting ([pendingDelete]).
 *
 * [sourceUri] is kept only for recovery/diagnostics. It is never opened after the move.
 */
@Entity(tableName = "vault_entries", indices = [Index("state")])
data class VaultEntryEntity(
    @PrimaryKey @ColumnInfo(name = "media_id") val mediaId: Long,
    @ColumnInfo(name = "file_name") val fileName: String,
    /** See [MOVING] / [READY]. */
    val state: Int,
    @ColumnInfo(name = "pending_delete") val pendingDelete: Int,
    @ColumnInfo(name = "source_uri") val sourceUri: String,
    /** The physical folder to return to when moved out; null restores to Pictures/Luma. */
    @ColumnInfo(name = "relative_path") val relativePath: String?,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "mime_type") val mimeType: String,
    val kind: Int,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "width_px") val widthPx: Int,
    @ColumnInfo(name = "height_px") val heightPx: Int,
    @ColumnInfo(name = "orientation_degrees") val orientationDegrees: Int,
    @ColumnInfo(name = "date_taken") val dateTakenMillis: Long?,
    @ColumnInfo(name = "date_added") val dateAddedMillis: Long,
    @ColumnInfo(name = "date_modified") val dateModifiedMillis: Long,
    @ColumnInfo(name = "sort_taken") val sortTakenMillis: Long,
    @ColumnInfo(name = "day_taken") val dayTaken: Int,
    val revision: Long,
    @ColumnInfo(name = "source_id") val sourceId: Long,
    @ColumnInfo(name = "folder_id") val folderId: Long?,
    @ColumnInfo(name = "locked_at") val lockedAtMillis: Long,
) {
    companion object {
        /** Bytes are being copied/no commit yet. Recovery removes the row and its file. */
        const val MOVING: Int = 0

        /** Committed: hidden from the library and visible inside Locked. */
        const val READY: Int = 1
    }
}
