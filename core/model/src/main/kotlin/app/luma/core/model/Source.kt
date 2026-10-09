package app.luma.core.model

@JvmInline public value class SourceId(public val value: Long)

public enum class SourceKind {
    /** A MediaStore volume (internal, SD card, ...). */
    MediaStore,
    /** A user-granted Storage Access Framework tree. */
    SafTree,
    /** Items granted one by one through the photo picker or partial access. */
    Picked,
    /** Generated fixture library (debug/benchmark builds and tests only). Never user media. */
    Synthetic,
}

/** Scope is separate from existence: a revoked or detached source is unavailable, not deleted. */
public enum class SourceAccess {
    Full,
    /** Android 14+ "selected photos" access. */
    Partial,
    Revoked,
    Disconnected,
}

/**
 * Device-level media permission, independent of what the catalog already holds. [Partial] is the
 * Android 14+ "selected photos" grant: the library is incomplete by the user's choice, which the UI
 * must say instead of implying photos are missing.
 */
public enum class MediaAccessLevel {
    None,
    Partial,
    Full,
}

public data class Source(
    val id: SourceId,
    val kind: SourceKind,
    val displayName: String,
    /** MediaStore volume name or SAF tree URI. */
    val locator: String,
    val access: SourceAccess,
    val capabilities: Capabilities,
)

/** Operations a source supports. Bit flags so a set fits in one Int and compares cheaply. */
@JvmInline
public value class Capabilities(public val bits: Int) {
    public operator fun contains(other: Capabilities): Boolean = (bits and other.bits) == other.bits

    public operator fun plus(other: Capabilities): Capabilities = Capabilities(bits or other.bits)

    public companion object {
        public val None: Capabilities = Capabilities(0)
        public val Read: Capabilities = Capabilities(1 shl 0)
        public val Thumbnail: Capabilities = Capabilities(1 shl 1)
        public val Export: Capabilities = Capabilities(1 shl 2)
        public val Write: Capabilities = Capabilities(1 shl 3)
        public val Rename: Capabilities = Capabilities(1 shl 4)
        public val Move: Capabilities = Capabilities(1 shl 5)
        public val Trash: Capabilities = Capabilities(1 shl 6)
        public val Delete: Capabilities = Capabilities(1 shl 7)
    }
}
