package app.luma.core.model

/**
 * A physical folder as Folders shows it: the catalog [Folder] plus the user's presentation
 * preferences and the source's availability. Preferences never move or rename files.
 */
/**
 * Everything the thumbnail pipeline needs to draw a cover, carried on the row that lists it.
 *
 * Folders and collections used to list only a cover id and resolve the rest lazily, one catalog
 * round trip per card. A returning page therefore composed with no cover and painted empty cards
 * for the frames until that trip landed. Resolving in the same query keeps the row authoritative
 * (no stale cache) and lets the first frame ask the pipeline for pixels synchronously.
 */
public data class CoverImage(
    val mediaId: MediaId,
    val uri: String,
    val revision: Long,
    val rotationDegrees: Int,
)

public data class FolderSummary(
    val folder: Folder,
    val sourceKind: SourceKind,
    /** "Internal", "SD card", the SAF tree name: the caption that tells two "Camera"s apart. */
    val sourceLabel: String,
    /** Parent path caption (`DCIM`), null at the source root. */
    val parentLabel: String?,
    /** User display label; null shows [Folder.displayName]. Never renames on disk. */
    val customLabel: String?,
    val pinned: Boolean,
    /** Order among pinned folders (ascending); 0 when not pinned. */
    val pinOrder: Int,
    /** Excluded from view: hidden from All, search and AI (a reversible app preference). */
    val excluded: Boolean,
    /** The folder contains `.nomedia` (affects other apps too; this is not encryption). */
    val hiddenByNoMedia: Boolean,
    /** False while the source is detached or revoked: listed as unavailable, never as deleted. */
    val available: Boolean,
    /** Epoch millis the source was last seen, for "Last seen 2 days ago"; null when available. */
    val lastSeenMillis: Long?,
    val capabilities: Capabilities,
    /**
     * Photos here feed on-device AI indexing (search, People, objects and text). On by default for
     * every folder, including folders that appear later. Turning it off hides them from AI results
     * and stops new analysis; the photos stay in the library and their stored vectors are kept.
     */
    val indexed: Boolean = true,
)

@JvmInline public value class CollectionId(public val value: Long)

public enum class CollectionKind {
    /** Hand-picked members (an album). Adding never moves or copies files. */
    Manual,
    /** Saved live query: membership is recomputed from [MediaCollection.query]. */
    Live,
}

/**
 * A virtual collection (album): an arrangement without moving files. Named `MediaCollection` so it
 * never shadows `kotlin.collections.Collection`.
 */
public data class MediaCollection(
    val id: CollectionId,
    val kind: CollectionKind,
    val name: String,
    val itemCount: Int,
    val coverMediaId: MediaId?,
    /** Coordinates of [coverMediaId], resolved in the listing query; null when there is no cover. */
    val cover: CoverImage? = null,
    /** True when the user chose the cover (otherwise it follows the newest member). */
    val coverPinned: Boolean,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    /** Only for [CollectionKind.Live]: the saved, editable query. */
    val query: SearchQuery?,
    val pinned: Boolean,
)

/** A favorite mark, stored in the Gallery catalog (not written to the file). */
public data class Favorite(val mediaId: MediaId, val favoritedAtMillis: Long)

/**
 * An item in Trash. On MediaStore sources this is the system trash (`IS_TRASHED`), so the platform
 * purges it at [expiresAtMillis] (30 days on Android 11+); Gallery mirrors the row so Trash opens
 * without a provider query. Sources without system trash use a Gallery-managed trash with the same
 * expiry semantics.
 */
public data class TrashItem(
    val mediaId: MediaId,
    val sourceId: SourceId,
    val uri: String,
    val displayName: String,
    val kind: MediaKind,
    val revision: Long,
    val orientationDegrees: Int,
    /** 0 for stills. */
    val durationMillis: Long,
    /** Where it lived before, so Restore can say "Back to Camera". */
    val originalRelativePath: String?,
    val trashedAtMillis: Long,
    /** When it is deleted for good. */
    val expiresAtMillis: Long,
)

/** Moves and copies are reviewed before they run (spec: capability-aware review). */
public data class MovePlan(
    val items: List<MediaId>,
    val destinationSourceId: SourceId,
    val destinationRelativePath: String,
    /** True for copy (originals stay), false for move. */
    val copy: Boolean,
    /** Count that will actually move (unavailable or unsupported items are excluded). */
    val movableCount: Int,
    val nameConflicts: Int,
    val bytesRequired: Long,
    val bytesAvailable: Long?,
    /** Cross-provider: copy, verify, then delete the original only when permitted. */
    val crossProvider: Boolean,
    val destinationSupportsTrash: Boolean,
    /** Non-null when the plan cannot run (no space, read-only destination...). User-facing copy. */
    val blockedReason: String?,
)

public sealed interface MoveEvent {
    /** Coarse progress, at most ~4 Hz. */
    public data class Running(val progress: Progress) : MoveEvent

    /**
     * Finished. [failed] lists items that did not move; for a cross-provider move a failure means
     * "Copied; original remains". A retry passes only [failed].
     */
    public data class Done(
        val moved: List<MediaId>,
        val failed: List<MediaId>,
        val undo: UndoToken?,
    ) : MoveEvent
}
