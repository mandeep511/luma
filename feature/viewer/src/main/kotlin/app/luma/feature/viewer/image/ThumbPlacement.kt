package app.luma.feature.viewer.image

import kotlin.math.min

/**
 * Where a whole-frame thumbnail goes inside the photo's contain-fitted box.
 *
 * Thumbnails keep the source's aspect ratio ([app.luma.core.imageloading.ThumbnailFrame]), and the
 * box the viewer gives this photo is already the image's fit rect, so the placeholder normally
 * fills it exactly. When the stored frame's aspect disagrees with the catalog's (a rotation or
 * pixel-aspect mismatch, a video poster), contain-fitting keeps the content undistorted and centred
 * instead of stretching it — the same rule the preview follows, so the develop crossfade has
 * nothing to jump between.
 *
 * Pure geometry, no Android types, so the placement is unit tested on the JVM. Writes into [out] so
 * the draw path allocates nothing.
 */
internal object ThumbPlacement {
    /** Writes the frame as `[left, top, right, bottom]` in box coordinates into [out]. */
    fun frameIn(
        boxWidth: Float,
        boxHeight: Float,
        frameWidth: Float,
        frameHeight: Float,
        out: FloatArray,
    ) {
        if (boxWidth <= 0f || boxHeight <= 0f || frameWidth <= 0f || frameHeight <= 0f) {
            out[0] = 0f
            out[1] = 0f
            out[2] = 0f
            out[3] = 0f
            return
        }
        val scale = min(boxWidth / frameWidth, boxHeight / frameHeight)
        val w = frameWidth * scale
        val h = frameHeight * scale
        val left = (boxWidth - w) / 2f
        val top = (boxHeight - h) / 2f
        out[0] = left
        out[1] = top
        out[2] = left + w
        out[3] = top + h
    }
}
