package app.luma.core.model

@JvmInline public value class FolderId(public val value: Long)

/**
 * A place as the user understands it. Counts and cover are cached in the catalog and updated
 * incrementally, so opening Folders never walks storage.
 */
public data class Folder(
    val id: FolderId,
    val sourceId: SourceId,
    /** Path relative to the source root, e.g. `DCIM/Camera`. */
    val relativePath: String,
    val displayName: String,
    val itemCount: Int,
    val coverMediaId: MediaId?,
    val latestSortTimeMillis: Long?,
)
