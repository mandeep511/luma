package app.luma.core.imageloading

import android.graphics.Bitmap
import app.luma.core.model.MediaId

/**
 * Admission order. Lower ordinal always wins: a visible cell never waits behind prefetch, and
 * prefetch never waits behind bulk work (AI preprocessing, cache warming).
 */
enum class LoadPriority {
    /** On screen now, or under the user's finger (open, scrub target). */
    Visible,
    /** Near-future viewport and viewer neighbors. Dropped first under pressure. */
    Prefetch,
    /** Idle-time work. Paused while the user is interacting. */
    Bulk,
}

/** Cache identity. Any change to source bytes, rotation or edit recipe yields a new key. */
data class ThumbnailKey(
    val mediaId: MediaId,
    val revision: Long,
    val rotationDegrees: Int,
    val recipeHash: Long = 0L,
    /**
     * Locked-folder content. A secure key uses a separate memory-only LRU and never reads or writes
     * the normal thumbnail disk cache, so a private preview cannot survive in `cacheDir/thumbs`.
     */
    val secure: Boolean = false,
)

/** Size is the on-screen cell size in pixels, never the camera resolution. */
data class ThumbnailRequest(
    val key: ThumbnailKey,
    val uri: String,
    val widthPx: Int,
    val heightPx: Int,
    val priority: LoadPriority,
)

sealed interface ThumbnailResult {
    data class Ready(val bitmap: Bitmap, val fromMemory: Boolean) : ThumbnailResult

    /** Typed so the cell can show a specific, retryable state instead of a black square. */
    data class Failed(val reason: Reason) : ThumbnailResult {
        enum class Reason {
            NotFound,
            AccessRevoked,
            SourceUnavailable,
            Corrupt,
            Unsupported,
        }
    }
}

/**
 * The only way UI gets pixels.
 *
 * Contract:
 * - [peek] is synchronous, allocation-free and safe on the main thread (memory cache only), so a
 *   cell can draw a cached bitmap in the same frame it is composed. It may return a smaller cached
 *   size (at least half the request) so density changes never flash placeholders; use
 *   [isSharpEnough] to decide whether to [load] the proper size as well.
 * - [load] suspends; cancelling the caller's coroutine cancels the decode (CancellationSignal for
 *   provider thumbnails) before it consumes more resources.
 * - Concurrency is bounded per lane (thumbnail decode, full decode); excess requests queue by
 *   [LoadPriority], newest first within a priority.
 */
interface ThumbnailPipeline {
    fun peek(key: ThumbnailKey, widthPx: Int, heightPx: Int): Bitmap?

    suspend fun load(request: ThumbnailRequest): ThumbnailResult

    /** Fire-and-forget warmup. The handle cancels everything not yet started. */
    fun prefetch(requests: List<ThumbnailRequest>): PrefetchHandle

    /** Promote or demote queued work (e.g. prefetch becoming visible). No-op if already done. */
    fun reprioritize(key: ThumbnailKey, widthPx: Int, heightPx: Int, priority: LoadPriority)

    /** While true (finger down, fling, scrub) bulk work is held; visible and prefetch continue. */
    fun setInteracting(active: Boolean)

    /** Respond to ComponentCallbacks2 levels: drop prefetch, then shrink memory cache. */
    fun onTrimMemory(level: Int)

    /**
     * Drops every secure (Locked-folder) bitmap from memory. Called when the vault session locks;
     * secure entries are never on disk, so this is the whole purge.
     */
    fun purgeSecure()
}

fun interface PrefetchHandle {
    fun cancel()
}

/**
 * Decode sizes are quantized to 32px steps (at most 512px) so neighbouring cell sizes share cache
 * entries, while a 3-column phone cell (about 340px) never pays for 512px pixels.
 */
object ThumbnailSizes {
    const val STEP = 32
    const val MAX = 512

    fun bucketFor(px: Int): Int =
        (((px.coerceAtLeast(1) + STEP - 1) / STEP) * STEP).coerceAtMost(MAX)

    /**
     * The side that carries the grid's centre crop: a stored frame is sized by its short side
     * ([ThumbnailFrame]), so this is its effective resolution for a square cell.
     */
    fun shortSide(bitmap: Bitmap): Int = minOf(bitmap.width, bitmap.height)

    /** True when [bitmap] is sharp enough for a cell of [px] (no upgrade load needed). */
    fun isSharpEnough(bitmap: Bitmap, px: Int): Boolean =
        shortSide(bitmap) >= bucketFor(px) - STEP / 2
}
