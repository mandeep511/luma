package app.luma.feature.people.data

import app.luma.core.model.NormBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FaceFramingTest {
    private val eps = 1e-4f

    private fun assertBox(expected: NormBox, actual: NormBox) {
        assertEquals(expected.left, actual.left, eps)
        assertEquals(expected.top, actual.top, eps)
        assertEquals(expected.right, actual.right, eps)
        assertEquals(expected.bottom, actual.bottom, eps)
    }

    @Test
    fun cropIsSquareInPixelsAndContainsTheFace() {
        val face = NormBox(0.40f, 0.30f, 0.50f, 0.45f)
        val crop = FaceFraming.squareCrop(face, 4000, 3000)
        assertEquals(crop.width * 4000, crop.height * 3000, 0.5f)
        assertTrue(crop.left <= face.left && crop.right >= face.right)
        assertTrue(crop.top <= face.top && crop.bottom >= face.bottom)
    }

    @Test
    fun cropShiftsInsideNearAnEdgeInsteadOfLeaving() {
        val crop = FaceFraming.squareCrop(NormBox(0f, 0f, 0.1f, 0.1f), 1000, 1000)
        assertEquals(0f, crop.left, eps)
        assertEquals(0f, crop.top, eps)
        assertTrue(crop.right <= 1f && crop.bottom <= 1f)
    }

    @Test
    fun hugeFaceIsCappedToTheShortSide() {
        val crop = FaceFraming.squareCrop(NormBox(0.1f, 0.1f, 0.9f, 0.9f), 2000, 1000)
        assertEquals(1000f, crop.width * 2000, 0.5f)
        assertEquals(1f, crop.height, eps)
    }

    @Test
    fun degenerateBoxYieldsTheCentredSquare() {
        assertBox(
            NormBox(0.25f, 0f, 0.75f, 1f),
            FaceFraming.squareCrop(NormBox(0.5f, 0.5f, 0.5f, 0.5f), 2000, 1000),
        )
    }

    @Test
    fun orientedToRawMatchesTheViewerConvention() {
        val box = NormBox(0.1f, 0.2f, 0.3f, 0.6f)
        assertBox(box, FaceFraming.orientedToRaw(box, 0))
        assertBox(NormBox(0.2f, 0.7f, 0.6f, 0.9f), FaceFraming.orientedToRaw(box, 90))
        assertBox(NormBox(0.7f, 0.4f, 0.9f, 0.8f), FaceFraming.orientedToRaw(box, 180))
        assertBox(NormBox(0.4f, 0.1f, 0.8f, 0.3f), FaceFraming.orientedToRaw(box, 270))
        assertBox(FaceFraming.orientedToRaw(box, 90), FaceFraming.orientedToRaw(box, -270))
    }

    @Test
    fun sampleSizeKeepsAtLeastTheTarget() {
        assertEquals(1, FaceFraming.sampleSize(500, 400))
        assertEquals(2, FaceFraming.sampleSize(800, 400))
        assertEquals(4, FaceFraming.sampleSize(1700, 400))
        assertEquals(1, FaceFraming.sampleSize(100, 0))
    }
}
