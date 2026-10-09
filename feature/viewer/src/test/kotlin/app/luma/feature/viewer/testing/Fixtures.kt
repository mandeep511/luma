package app.luma.feature.viewer.testing

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix

/** The hero test photo (cropped from design/mocks/09-viewer.png), 636 x 930, portrait. */
object Fixtures {
    val beach: Bitmap by lazy {
        val stream =
            requireNotNull(
                Fixtures::class.java.classLoader!!.getResourceAsStream("fixtures/beach.jpg")
            )
        stream.use { BitmapFactory.decodeStream(it) }
    }

    /** Landscape variant (rotated) so pages differ in shape. */
    val beachLandscape: Bitmap by lazy {
        Bitmap.createBitmap(
            beach,
            0,
            0,
            beach.width,
            beach.height,
            Matrix().apply { postRotate(90f) },
            true,
        )
    }

    /** Centre-cropped square, like the grid's cached thumbnail. */
    fun squareThumb(src: Bitmap = beach, size: Int = 256): Bitmap {
        val side = minOf(src.width, src.height)
        val crop =
            Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        return Bitmap.createScaledBitmap(crop, size, size, true)
    }
}
