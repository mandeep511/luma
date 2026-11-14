package app.luma.core.imageloading

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.exifinterface.media.ExifInterface
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A photo's thumbnail must have the same left/right as the source. This is the regression for media
 * 1422, where the provider's `loadThumbnail` returned a mirrored frame while the full-image decoder
 * did not: the photo path now decodes with `ImageDecoder` instead of the provider thumbnail.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class PlatformThumbnailDecoderTest {
    @get:Rule val temp = TemporaryFolder()

    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun thePhotoDecoderKeepsTheSourcesLeftAndRight() = runBlocking {
        val file = temp.newFile("asymmetric.jpg")
        writeAsymmetricJpeg(file)
        val decoder = PlatformThumbnailDecoder(context, BitmapPool(4L * 1024 * 1024))
        val decoded = decoder.decode("file://${file.absolutePath}", 64)
        val bitmap = decoded.scratch ?: decoded.display
        try {
            val y = bitmap.height / 2
            val left = bitmap.getPixel(bitmap.width / 8, y)
            val right = bitmap.getPixel(bitmap.width - bitmap.width / 8, y)
            assertTrue("left third must stay red-ish, was $left", Color.red(left) > 180)
            assertTrue("right third must stay blue-ish, was $right", Color.blue(right) > 120)
            assertEquals(
                "whole-frame aspect stays 2:1",
                2f,
                bitmap.width.toFloat() / bitmap.height,
                0.15f,
            )
        } finally {
            if (decoded.scratch == null) bitmap.recycle()
        }
    }

    @Test
    fun anExifRotatedPhotoIsDecodedUpright() = runBlocking {
        val file = temp.newFile("rotated.jpg")
        writeAsymmetricJpeg(file)
        ExifInterface(file.absolutePath).apply {
            setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_ROTATE_90.toString(),
            )
            saveAttributes()
        }
        val decoder = PlatformThumbnailDecoder(context, BitmapPool(4L * 1024 * 1024))
        val decoded = decoder.decode("file://${file.absolutePath}", 64)
        val bitmap = decoded.scratch ?: decoded.display
        try {
            assertEquals(
                "rotated frame is portrait",
                0.5f,
                bitmap.width.toFloat() / bitmap.height,
                0.12f,
            )
            val red = bitmap.getPixel(bitmap.width / 2, bitmap.height / 6)
            val blue = bitmap.getPixel(bitmap.width / 2, bitmap.height - bitmap.height / 6)
            assertTrue("original left (red) is now top, was $red", Color.red(red) > 150)
            assertTrue("original right (blue) is now bottom, was $blue", Color.blue(blue) > 100)
        } finally {
            if (decoded.scratch == null) bitmap.recycle()
        }
    }

    @Test
    fun anExifMirrorTagIsAppliedOnceSoSelfiesAreNotLeftRightFlipped() = runBlocking {
        val file = temp.newFile("selfie.jpg")
        writeAsymmetricJpeg(file)
        ExifInterface(file.absolutePath).apply {
            setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL.toString(),
            )
            saveAttributes()
        }
        val decoder = PlatformThumbnailDecoder(context, BitmapPool(4L * 1024 * 1024))
        val decoded = decoder.decode("file://${file.absolutePath}", 64)
        val bitmap = decoded.scratch ?: decoded.display
        try {
            val y = bitmap.height / 2
            val left = bitmap.getPixel(bitmap.width / 8, y)
            val right = bitmap.getPixel(bitmap.width - bitmap.width / 8, y)
            // The tag says the stored image is mirrored, so display mirrors it back: blue left.
            assertTrue("flipped left must be blue, was $left", Color.blue(left) > 120)
            assertTrue("flipped right must be red-ish, was $right", Color.red(right) > 180)
        } finally {
            if (decoded.scratch == null) bitmap.recycle()
        }
    }

    private fun writeAsymmetricJpeg(file: File) {
        val source = Bitmap.createBitmap(320, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(source)
        canvas.drawRect(0f, 0f, 160f, 160f, Paint().apply { color = Color.RED })
        canvas.drawRect(160f, 0f, 320f, 160f, Paint().apply { color = Color.BLUE })
        FileOutputStream(file).use { out ->
            source.compress(Bitmap.CompressFormat.JPEG, 100, out)
        }
        source.recycle()
    }
}
