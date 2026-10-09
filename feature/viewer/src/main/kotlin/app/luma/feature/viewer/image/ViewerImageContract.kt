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

    /** Opens a region decoder for tiles, or null when the format cannot be region-decoded. */
    suspend fun openRegions(item: MediaItem): RegionSource?
}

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
