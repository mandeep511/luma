package app.luma.feature.all.create

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * The collage preview and the export share this decoder, so its contract is tested directly: a
 * readable JPEG returns pixels at the requested cap, and an unreadable source returns null instead
 * of throwing.
 *
 * The regression it guards is subtle: `BitmapFactory.decodeStream` returns **null** when
 * `inJustDecodeBounds` is set. Treating that null as a failure made every collage empty while the
 * grid (which uses a different pipeline) rendered the same photos.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CollageDecoderTest {
    @get:Rule val temp = TemporaryFolder()

    private val context
        get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    private fun writeJpeg(width: Int, height: Int): java.io.File {
        val file = temp.newFile("photo-${width}x$height.jpg")
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(180, 95, 69))
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        return file
    }

    @Test
    fun aReadableJpegDecodesAtTheRequestedCap() {
        val file = writeJpeg(1200, 900)
        val decoded =
            CollageImageDecoder.decode(
                context = context,
                uri = file.toURI().toString(),
                targetEdge = 600,
                orientation = 0,
            )
        assertTrue("a real JPEG must decode", decoded != null)
        val bmp = requireNotNull(decoded)
        // The long edge is sampled under the cap rather than at the full 1200 px.
        assertTrue("sampled long edge ${bmp.width}", bmp.width <= 600 && bmp.width >= 300)
        assertEquals(4, bmp.width * 3 / bmp.height)
        bmp.recycle()
    }

    @Test
    fun aMissingSourceIsNullNotAThrow() {
        val missing = temp.newFile("gone.jpg").apply { delete() }
        assertNull(
            CollageImageDecoder.decode(
                context = context,
                uri = missing.toURI().toString(),
                targetEdge = 600,
                orientation = 0,
            )
        )
    }

    @Test
    fun syntheticFixturesPaintInsteadOfFailing() {
        // The fixture library has no files; the decoder paints its key. Without this a seeded
        // collage is nine numbered empty slots, and a private performance run measures nothing.
        val decoded =
            CollageImageDecoder.decode(
                context = context,
                uri = "luma-synthetic://media/300",
                targetEdge = 600,
                orientation = 0,
            )
        assertTrue("synthetic fixtures must paint", decoded != null)
        val bmp = requireNotNull(decoded)
        assertTrue("capped at the requested edge", maxOf(bmp.width, bmp.height) <= 600)
        bmp.recycle()
    }

    @Test
    fun largeCollagesDecodeSmallerPreviews() {
        assertEquals(720, previewEdge(2))
        assertEquals(720, previewEdge(4))
        assertEquals(560, previewEdge(5))
        assertEquals(560, previewEdge(9))
    }

    @Test
    fun aSchemeThisBuildCannotOpenIsNullNotAThrow() {
        assertNull(
            CollageImageDecoder.decode(
                context = context,
                uri = "ftp://example.com/photo.jpg",
                targetEdge = 600,
                orientation = 0,
            )
        )
    }
}
