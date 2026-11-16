package app.luma.core.model

/** Stable catalog identity. Never derived from a filename; survives renames and moves. */
@JvmInline public value class MediaId(public val value: Long)

public enum class MediaKind {
    Image,
    Video,
}

/**
 * Where an item's chronological time came from. Precision differs per source, and the UI must say
 * which one it used (spec: "Details expose the timestamp source and fallback"):
 * - [Taken]: capture time reported by the source (MediaStore `DATE_TAKEN`), millisecond precision.
 * - [Exif]: parsed from EXIF `DateTimeOriginal` because the source had no capture time. Second
 *   precision; the zone is the EXIF offset when present, otherwise the device zone (assumed).
 * - [Modified] / [Added]: file timestamps used as a fallback. They describe the file, not the
 *   moment, so they are approximate capture times and are labelled as such.
 * - [Unknown]: no trustworthy time at all. Such items go into an explicit Undated group instead of
 *   acquiring fabricated precision.
 * - [VaultRestore]: the date came back from the Locked folder's own snapshot when the photo was
 *   restored. MediaStore may have re-dated the new row; this source says "do not re-derive it".
 *   Appended after [Unknown] so stored ordinals keep their meaning.
 */
public enum class DateSource {
    Taken,
    Exif,
    Modified,
    Added,
    Unknown,
    VaultRestore,
}

/**
 * Lightweight catalog record: enough to place, sort and draw a cell and to explain its date. EXIF,
 * hashes, faces and vectors live in lazy side tables, never here.
 *
 * Times are epoch milliseconds (UTC). [dateTakenMillis] is the source's capture time, or null when
 * unknown; [sortTimeMillis] is the resolved chronological key and [dateSource] says where it came
 * from. [revision] changes whenever the source bytes or edit recipe change; caches key on it.
 */
public data class MediaItem(
    val id: MediaId,
    val sourceId: SourceId,
    /** Source-specific item identity (MediaStore `_id`, SAF document id). */
    val sourceItemKey: String,
    /** Content URI as a string so this module stays free of android.net.Uri. */
    val uri: String,
    val displayName: String,
    /** Path relative to the source root (`DCIM/Camera/`), when the source exposes one. */
    val relativePath: String?,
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
    val dateSource: DateSource,
    val folderId: FolderId?,
    val durationMillis: Long?,
    val revision: Long,
)

/**
 * Sort keys for the catalog. Every ordering breaks ties by [MediaId] so paging is deterministic,
 * and the date rail always describes the active key (an Added sort shows added dates).
 */
public enum class MediaSort {
    /** Resolved capture time (taken, else EXIF, else file-time fallback). */
    Taken,
    /** When the item entered the device's media index. */
    Added,
    /** Last file modification. */
    Modified,
}
