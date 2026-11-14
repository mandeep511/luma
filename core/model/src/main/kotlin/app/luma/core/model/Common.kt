package app.luma.core.model

// Shared building blocks for the domain contracts.
//
// Collections: :core:model is pure JVM and has no kotlinx-collections-immutable dependency, so the
// domain types use read-only `List`/`Set`. Contract (compose-stability.conf relies on it): a list
// handed out in a model is never mutated afterwards. Producers build a fresh list per emission
// (`buildList`, `toList()`) and never expose a backing `ArrayList` they keep writing to. Features
// may convert to `ImmutableList` at their own boundary when they need it.

/**
 * Opaque handle for a reversible operation (trash, correction, removal). Pass it back to the same
 * repository's `undo`. Valid for the process lifetime or until the operation is committed for good
 * (for example the reference-photo purge after its snackbar); `undo` on an expired token returns
 * `Outcome.Failure(LumaError.NotFound)`.
 */
@JvmInline public value class UndoToken(public val value: Long)

/**
 * Axis-aligned box in normalized coordinates of the *displayed* (EXIF-oriented) image: 0..1 on each
 * axis, origin top-left. Used for faces, objects, garments and region queries.
 */
public data class NormBox(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    public val width: Float
        get() = right - left

    public val height: Float
        get() = bottom - top

    public companion object {
        public val Full: NormBox = NormBox(0f, 0f, 1f, 1f)
    }
}

/**
 * One point in normalized coordinates of the *displayed* (EXIF-oriented) image: 0..1 on each axis,
 * origin top-left. A tap or a segmentation prompt, never a stored pixel coordinate.
 */
public data class NormPoint(val x: Float, val y: Float)

/** Inclusive epoch-millis range (UTC). Either end may be open (null). */
public data class TimeRange(val fromMillis: Long?, val toMillis: Long?)

/**
 * Coarse progress for anything long-running. [done] and [total] are counts (items, bytes, steps);
 * [total] is null while unknown (indeterminate). Producers emit in coarse steps (see each API).
 */
public data class Progress(val done: Long, val total: Long?) {
    /** 0..1, or null when indeterminate. */
    public val fraction: Float?
        get() = total?.takeIf { it > 0 }?.let { (done.toFloat() / it).coerceIn(0f, 1f) }

    public companion object {
        public val Indeterminate: Progress = Progress(0, null)
    }
}

/** Money in micro-units of [currency] (ISO 4217), so arithmetic stays exact. */
public data class Money(val micros: Long, val currency: String = "USD")
