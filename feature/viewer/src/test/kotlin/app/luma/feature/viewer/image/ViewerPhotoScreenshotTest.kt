package app.luma.feature.viewer.image

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import app.luma.core.model.MediaItem
import app.luma.feature.viewer.fake.SampleMedia
import app.luma.feature.viewer.testing.FakeViewerImageLoader
import app.luma.feature.viewer.testing.PHONE
import app.luma.feature.viewer.testing.Snapshotter
import app.luma.feature.viewer.testing.Themes
import kotlinx.coroutines.awaitCancellation
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class ViewerPhotoScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val portrait: MediaItem = SampleMedia.photo(1, width = 636, height = 930)
    private val landscape: MediaItem = SampleMedia.photo(2, width = 930, height = 636)

    /**
     * Thumbnail present, preview never lands: the square placeholder state (no fabricated bands).
     */
    private class ThumbOnly(private val real: ViewerImageLoader) : ViewerImageLoader {
        override fun peekThumbnail(item: MediaItem): Bitmap? = real.peekThumbnail(item)

        override suspend fun preview(item: MediaItem, maxSidePx: Int): Bitmap? = awaitCancellation()

        override suspend fun openRegions(item: MediaItem): RegionSource? = null
    }

    @Composable
    private fun Fitted(item: MediaItem, loader: ViewerImageLoader) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            // Phone viewport is narrower than both photos' aspect: fit is full width.
            ViewerPhoto(
                item = item,
                loader = loader,
                zoom = null,
                active = true,
                modifier =
                    Modifier.fillMaxWidth().aspectRatio(item.widthPx.toFloat() / item.heightPx),
            )
        }
    }

    @Test
    fun viewerPhoto() {
        val snap = Snapshotter(rule)
        val loader = FakeViewerImageLoader()
        for ((dark, theme) in Themes) {
            snap.shot("viewer_photo_fit_$theme", dark) { Fitted(portrait, loader) }
        }
        snap.shot("viewer_photo_thumb_only_portrait") { Fitted(portrait, ThumbOnly(loader)) }
        snap.shot("viewer_photo_thumb_only_landscape", dark = true) {
            Fitted(landscape, ThumbOnly(loader))
        }
        // Mid-develop: 80ms into the 200ms fade of the thumbnail out over the first decoded frame.
        snap.shot("viewer_photo_developing", settleMillis = 80) { Fitted(portrait, loader) }
    }
}
