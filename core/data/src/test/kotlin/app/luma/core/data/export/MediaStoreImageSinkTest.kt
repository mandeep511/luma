package app.luma.core.data.export

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/**
 * The pending-row discipline depends on this check: if validation wrongly fails, every save deletes
 * its own row and reports an error. `BitmapFactory.decodeStream` returns **null** for a
 * bounds-only decode, so null must not be read as "the file is broken" — only a failed open is.
 *
 * Real files stand in for MediaStore rows; the check only needs a stream it can reopen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MediaStoreImageSinkTest {
    @get:Rule val temp = TemporaryFolder()

    private val sink = MediaStoreImageSink(RuntimeEnvironment.getApplication())

    private fun jpeg(width: Int, height: Int): Uri {
        val file = temp.newFile("written-${width}x$height.jpg")
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.rgb(73, 106, 119))
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bmp.recycle()
        return Uri.fromFile(file)
    }

    @Test
    fun theWrittenPixelSizeValidates() {
        assertTrue(sink.validate(jpeg(320, 240), 320, 240))
    }

    @Test
    fun aDifferentPixelSizeIsRejected() {
        assertFalse(sink.validate(jpeg(320, 240), 640, 480))
    }

    @Test
    fun anUnreadableRowIsRejectedWithoutThrowing() {
        val gone = temp.newFile("gone.jpg").apply { delete() }
        assertFalse(sink.validate(Uri.fromFile(gone), 10, 10))
    }
}
