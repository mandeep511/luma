package app.luma.feature.viewer.image

import kotlin.math.min

/**
 * Where the grid's centre-cropped square thumbnail goes inside a photo box that is already
 * contain-fitted to the image's aspect.
 *
 * The thumbnail pipeline stores an exact `s x s` centre crop
 * ([app.luma.core.imageloading] `ThumbnailDecoder`), so that square is the only content the
 * placeholder really has. Contain-fitting the whole image maps the same square to a centred
 * square of side `min(boxWidth, boxHeight)` at the *same* scale: drawing it there is pixel-aligned
 * with the preview that replaces it (same crop, same scale, no jump). The outer bands are not in
 * the bitmap and must stay canvas.
 *
 * Pure geometry, no Android types, so the placement is unit tested on the JVM. Writes into [out] so
 * the draw path allocates nothing.
 */
internal object ThumbPlacement {
    /** Writes the square as `[left, top, right, bottom]` in box coordinates into [out]. */
    fun squareIn(width: Float, height: Float, out: FloatArray) {
        val side = min(width, height).coerceAtLeast(0f)
        val left = (width - side) / 2f
        val top = (height - side) / 2f
        out[0] = left
        out[1] = top
        out[2] = left + side
        out[3] = top + side
    }
}
