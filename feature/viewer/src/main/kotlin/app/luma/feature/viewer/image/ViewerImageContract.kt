package app.luma.feature.viewer.image

import android.graphics.Bitmap
import app.luma.core.model.MediaItem

/**
 * Progressive pixels for one photo: cached grid thumbnail (synchronous peek, main-thread safe),
 * then a screen-resolution preview, then region tiles while zoomed. Every suspend function decodes
 * off the main thread and is cancellable; nothing here holds more than the bounded neighbour
 * window.
 *
 * TODO-move: the platform implementation belongs in core/imageloading (full-decode lane). The
 * viewer depends only on this interface.
 */
interface ViewerImageLoader {
    /** Memory-cache peek of the grid's centre-cropped square thumbnail, or null. Never blocks. */
    fun peekThumbnail(item: MediaItem): Bitmap?

    /** Aspect-preserving, orientation-corrected decode whose longer side is at most [maxSidePx]. */
    suspend fun preview(item: MediaItem, maxSidePx: Int): Bitmap?

    /**
     * One-shot warm-up for the photo the user just tapped: starts the preview decode the viewer
     * will ask for, so it can land during the open flight instead of after it. Never starts region
     * tiles, and never runs on the caller's thread. A second call replaces (cancels) the first, so
     * a rapid tap-tap leaves one decode. [preview] waits for this decode and reuses it when it is
     * large enough; a warm-up for another photo is ignored and left to be replaced.
     *
     * The default does nothing: fakes and loaders without a decode lane simply develop as before.
     */
    fun prefetchPreview(request: ViewerPreviewRequest) {}

    /** Opens a region decoder for tiles, or null when the format cannot be region-decoded. */
    suspend fun openRegions(item: MediaItem): RegionSource?
}

/**
 * Identity and location of a photo the app is about to open, for a tap-time preview warm-up. The
 * grid has these three facts for a tile without loading the full media row, so the warm-up costs no
 * catalog read; [revision] keeps a stale result from ever being shown for a re-ingested photo.
 */
data class ViewerPreviewRequest(val mediaId: Long, val revision: Long, val uri: String)

/** Decodes rectangles of the full-resolution image. Close it when the page leaves the window. */
interface RegionSource : AutoCloseable {
    /** Oriented full-resolution size. */
    val widthPx: Int
    val heightPx: Int

    /**
     * Decodes the normalized region [left, top, right, bottom] (0..1 of the oriented image) at
     * 1/[sampleSize] resolution (power of two). Returns null when cancelled or failed.
     */
    suspend fun decode(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        sampleSize: Int,
    ): Bitmap?
}
