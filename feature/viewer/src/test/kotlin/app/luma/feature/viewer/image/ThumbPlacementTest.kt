package app.luma.feature.viewer.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The viewer's placeholder is the whole frame drawn contain-fitted in the photo's fit rect.
 *
 * The old placeholder was the grid's centre square drawn inside that rect, so the first frames
 * showed a crop of the photo and then jumped to the full picture when the preview landed. A stored
 * thumbnail now carries the whole frame ([app.luma.core.imageloading.ThumbnailFrame]), so the
 * placeholder normally fills the rect exactly; a disagreeing aspect is letterboxed, never
 * stretched.
 */
class ThumbPlacementTest {
    private fun frameIn(
        boxW: Float,
        boxH: Float,
        frameW: Float = boxW,
        frameH: Float = boxH,
    ): FloatArray = FloatArray(4).also { ThumbPlacement.frameIn(boxW, boxH, frameW, frameH, it) }

    @Test
    fun matchingAspectFillsTheBoxExactly() {
        val r = frameIn(900f, 1200f, 3000f, 4000f)
        assertEquals(0f, r[0], 0.01f)
        assertEquals(0f, r[1], 0.01f)
        assertEquals(900f, r[2], 0.01f)
        assertEquals(1200f, r[3], 0.01f)
    }

    @Test
    fun widerFrameIsLetterboxedVertically() {
        val r = frameIn(900f, 1200f, 1920f, 1080f)
        assertEquals(0f, r[0], 0f)
        assertEquals(900f, r[2], 0f)
        assertEquals(900f * 1080f / 1920f, r[3] - r[1], 0.01f)
        assertEquals((1200f - (r[3] - r[1])) / 2f, r[1], 0.01f)
    }

    @Test
    fun tallerFrameIsLetterboxedHorizontally() {
        val r = frameIn(1200f, 900f, 1080f, 1920f)
        assertEquals(900f, r[3], 0f)
        assertEquals(900f * 1080f / 1920f, r[2] - r[0], 0.01f)
        assertEquals((1200f - (r[2] - r[0])) / 2f, r[0], 0.01f)
    }

    @Test
    fun theFrameNeverLeavesTheBoxAndIsCentred() {
        val boxW = 800f
        val boxH = 600f
        val r = frameIn(boxW, boxH, 4000f, 3000f)
        assertTrue(r[0] >= 0f && r[1] >= 0f && r[2] <= boxW && r[3] <= boxH)
        assertEquals(boxW - r[2], r[0], 0.01f)
        assertEquals(boxH - r[3], r[1], 0.01f)
    }

    @Test
    fun degenerateInputWritesAnEmptyRectInsteadOfNaN() {
        val zero = frameIn(0f, 0f)
        assertTrue(zero.all { it == 0f })
        val noFrame = frameIn(900f, 900f, 0f, 0f)
        assertTrue(noFrame.all { it == 0f })
    }
}
