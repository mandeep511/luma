package app.luma.feature.viewer.testing

import android.graphics.Bitmap
import app.luma.core.model.MediaItem
import app.luma.feature.viewer.image.RegionSource
import app.luma.feature.viewer.image.ViewerImageLoader

/** Serves the fixture photo for every item (landscape items get the rotated variant). */
class FakeViewerImageLoader(private val withThumb: Boolean = true) : ViewerImageLoader {
    private fun bitmapFor(item: MediaItem): Bitmap =
        if (item.widthPx > item.heightPx) Fixtures.beachLandscape else Fixtures.beach

    override fun peekThumbnail(item: MediaItem): Bitmap? =
        if (withThumb) Fixtures.squareThumb(bitmapFor(item)) else null

    override suspend fun preview(item: MediaItem, maxSidePx: Int): Bitmap = bitmapFor(item)

    override suspend fun openRegions(item: MediaItem): RegionSource? = null
}
