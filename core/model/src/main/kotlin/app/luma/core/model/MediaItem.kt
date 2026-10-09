package app.luma.core.model

/** Stable catalog identity. Never derived from a filename; survives renames and moves. */
@JvmInline public value class MediaId(public val value: Long)

public enum class MediaKind {
    Image,
    Video,
}

/**
 * Lightweight catalog record: enough to place, sort and draw a cell. EXIF, hashes, faces and
 * vectors live in lazy side tables, never here.
 *
 * Times are epoch milliseconds (UTC). [dateTakenMillis] is null when the capture time is unknown;
 * [sortTimeMillis] is the normalized key (taken, else modified) used for the chronological grid.
 * [revision] changes whenever the source bytes or edit recipe change; caches key on it.
 */
public data class MediaItem(
    val id: MediaId,
    val sourceId: SourceId,
    /** Source-specific item identity (MediaStore `_id`, SAF document id). */
    val sourceItemKey: String,
    /** Content URI as a string so this module stays free of android.net.Uri. */
    val uri: String,
    val mimeType: String,
    val kind: MediaKind,
    val sizeBytes: Long,
    val widthPx: Int,
    val heightPx: Int,
    val orientationDegrees: Int,
    val dateTakenMillis: Long?,
    val dateAddedMillis: Long,
    val dateModifiedMillis: Long,
    val sortTimeMillis: Long,
    val folderId: FolderId?,
    val durationMillis: Long?,
    val revision: Long,
)

/**
 * Sort keys for the catalog. Every ordering breaks ties by [MediaId] so paging is deterministic.
 */
public enum class MediaSort {
    Taken,
    Added,
    Modified,
}
