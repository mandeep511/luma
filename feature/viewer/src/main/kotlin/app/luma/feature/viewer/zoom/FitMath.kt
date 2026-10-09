package app.luma.feature.viewer.zoom

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

/** Display width after EXIF/MediaStore orientation (90 and 270 swap the axes). */
val app.luma.core.model.MediaItem.orientedWidth: Int
    get() = if (orientationDegrees % 180 != 0) heightPx else widthPx

val app.luma.core.model.MediaItem.orientedHeight: Int
    get() = if (orientationDegrees % 180 != 0) widthPx else heightPx

/** [fitRect] for [item]'s oriented size. */
fun fitRect(viewport: Size, item: app.luma.core.model.MediaItem): Rect =
    fitRect(viewport, item.orientedWidth, item.orientedHeight)

/**
 * The rect an image of [imageWidth] x [imageHeight] occupies when fitted (contain) and centred in
 * [viewport]. Shared by the pager page, the open/close transition and the details print, so every
 * layer agrees on where "fit" is to the pixel.
 */
fun fitRect(viewport: Size, imageWidth: Int, imageHeight: Int): Rect {
    if (viewport.width <= 0f || viewport.height <= 0f || imageWidth <= 0 || imageHeight <= 0)
        return Rect(0f, 0f, viewport.width, viewport.height)
    val s = minOf(viewport.width / imageWidth, viewport.height / imageHeight)
    val w = imageWidth * s
    val h = imageHeight * s
    val left = (viewport.width - w) / 2f
    val top = (viewport.height - h) / 2f
    return Rect(left, top, left + w, top + h)
}
