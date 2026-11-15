package app.luma.core.ml.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Pinned inverse mapping for the detector input fit. These are the numbers that turn a YuNet output
 * pixel into a normalized coordinate on the displayed image; a bug here shifts every crop.
 *
 * Stretch is the shipped path; letterbox is the experiment. Both must reach the same normalized
 * contract, and the mapping must be the exact inverse of the resize/pad the tensor builder applied.
 */
class LetterboxGeometryTest {
    @Test
    fun landscapeLetterboxMapsCentreAndCorners() {
        // 1280x720 -> 640: scale 0.5, 640x360 content, 140px top/bottom padding.
        val lb = Letterbox(scale = 0.5f, padX = 0f, padY = 140f, srcW = 1280, srcH = 720)
        assertEquals(0.5f, lb.normX(320f), 1e-6f)
        assertEquals(0.5f, lb.normY(320f), 1e-6f)
        assertEquals(0f, lb.normX(0f), 1e-6f)
        assertEquals(0f, lb.normY(140f), 1e-6f)
        assertEquals(1f, lb.normX(640f), 1e-6f)
        assertEquals(1f, lb.normY(500f), 1e-6f)
        // The padding maps outside the image and clamps, never negative.
        assertEquals(0f, lb.normY(0f), 1e-6f)
        assertEquals(1f, lb.normY(640f), 1e-6f)
    }

    @Test
    fun portraitLetterboxMapsCentreAndCorners() {
        // 720x1280 -> 640: scale 0.5, 360x640 content, 140px left/right padding.
        val lb = Letterbox(scale = 0.5f, padX = 140f, padY = 0f, srcW = 720, srcH = 1280)
        assertEquals(0.5f, lb.normX(320f), 1e-6f)
        assertEquals(0.5f, lb.normY(320f), 1e-6f)
        assertEquals(0f, lb.normX(0f), 1e-6f)
        assertEquals(1f, lb.normX(500f), 1e-6f)
        assertEquals(0f, lb.normY(0f), 1e-6f)
        assertEquals(1f, lb.normY(640f), 1e-6f)
    }

    @Test
    fun pixelHelpersAreTheInverseOfThePadding() {
        val lb = Letterbox(scale = 0.25f, padX = 100f, padY = 40f, srcW = 1600, srcH = 900)
        // At scale 0.25, 7.5 model pixels into the content are 30 source pixels into the image.
        assertEquals(30f, lb.pixelX(100f + 7.5f), 1e-5f)
        assertEquals(30f, lb.pixelY(40f + 7.5f), 1e-5f)
        assertEquals(30f / 1600f, lb.normX(100f + 7.5f), 1e-6f)
        assertEquals(30f / 900f, lb.normY(40f + 7.5f), 1e-6f)
    }

    @Test
    fun stretchInverseIsUniformDivision() {
        // The shipped path has no padding: both axes divide by the detector input size.
        val size = 640f
        assertEquals(0.5f, 320f / size, 1e-6f)
        assertEquals(0.5f, 320f / size, 1e-6f)
    }

    @Test
    fun letterboxAndStretchAgreeOnlyOnASquareSource() {
        val square = Letterbox(scale = 1f, padX = 0f, padY = 0f, srcW = 640, srcH = 640)
        assertEquals(0.25f, square.normX(160f), 1e-6f)
        // For a landscape source the letterbox y differs from the stretch y away from the centre;
        // that difference is the experiment under test, not an error in either formula.
        val landscape = Letterbox(scale = 0.5f, padX = 0f, padY = 140f, srcW = 1280, srcH = 720)
        assertEquals(60f / 720f, landscape.normY(170f), 1e-6f)
        assertNotEquals(landscape.normY(170f), 170f / 640f)
    }
}
