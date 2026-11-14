package app.luma.feature.viewer.image

import androidx.exifinterface.media.ExifInterface
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The full-res tile path can only rotate by the catalog's degrees; it cannot mirror. Those four
 * EXIF tags must therefore fall back to the ImageDecoder preview instead of showing a mirrored
 * zoom.
 */
class ExifOrientationTest {
    @Test
    fun mirrorTagsAreRecognisedAndPureRotationsAreNot() {
        assertTrue(
            PlatformViewerImageLoader.exifOrientationIsMirrored(
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL
            )
        )
        assertTrue(
            PlatformViewerImageLoader.exifOrientationIsMirrored(
                ExifInterface.ORIENTATION_FLIP_VERTICAL
            )
        )
        assertTrue(
            PlatformViewerImageLoader.exifOrientationIsMirrored(ExifInterface.ORIENTATION_TRANSPOSE)
        )
        assertTrue(
            PlatformViewerImageLoader.exifOrientationIsMirrored(
                ExifInterface.ORIENTATION_TRANSVERSE
            )
        )
        assertFalse(
            PlatformViewerImageLoader.exifOrientationIsMirrored(ExifInterface.ORIENTATION_NORMAL)
        )
        assertFalse(
            PlatformViewerImageLoader.exifOrientationIsMirrored(ExifInterface.ORIENTATION_ROTATE_90)
        )
        assertFalse(
            PlatformViewerImageLoader.exifOrientationIsMirrored(
                ExifInterface.ORIENTATION_ROTATE_180
            )
        )
        assertFalse(
            PlatformViewerImageLoader.exifOrientationIsMirrored(
                ExifInterface.ORIENTATION_ROTATE_270
            )
        )
    }
}
