package app.luma.feature.viewer.image

import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The placeholder square must be exactly the region of the contain-fitted photo that the centre-
 * cropped thumbnail covers: centred, uniform scale, never outside the box. Anything else makes the
 * thumbnail jump when the preview lands (the reported top/bottom blur flash).
 */
class ThumbPlacementTest {
    private fun squareIn(width: Float, height: Float): FloatArray =
        FloatArray(4).also { ThumbPlacement.squareIn(width, height, it) }

    @Test
    fun portraitBox_squareIsFullWidthAndVerticallyCentred() {
        val r = squareIn(900f, 1200f)
        assertEquals(0f, r[0], 0f)
        assertEquals(150f, r[1], 0f)
        assertEquals(900f, r[2], 0f)
        assertEquals(1050f, r[3], 0f)
    }

    @Test
    fun landscapeBox_squareIsFullHeightAndHorizontallyCentred() {
        val r = squareIn(1200f, 900f)
        assertEquals(150f, r[0], 0f)
        assertEquals(0f, r[1], 0f)
        assertEquals(1050f, r[2], 0f)
        assertEquals(900f, r[3], 0f)
    }

    @Test
    fun square_matchesThePreviewsCentreCropAtTheSameScale() {
        // A 3000 x 4000 photo contain-fitted into 900 x 1200 (scale 0.3). Its centre square is
        // 3000 x 3000 source px at (0, 500), which the preview draws at (0, 150), 900 x 900.
        val srcW = 3000
        val srcH = 4000
        val boxW = 900f
        val boxH = 1200f
        val s = min(boxW / srcW, boxH / srcH)
        val cropSide = min(srcW, srcH)
        val expectedLeft = (srcW - cropSide) / 2f * s
        val expectedTop = (srcH - cropSide) / 2f * s

        val r = squareIn(boxW, boxH)
        assertEquals(expectedLeft, r[0], 0.001f)
        assertEquals(expectedTop, r[1], 0.001f)
        assertEquals(expectedLeft + cropSide * s, r[2], 0.001f)
        assertEquals(expectedTop + cropSide * s, r[3], 0.001f)
        assertTrue(r[0] >= 0f && r[1] >= 0f && r[2] <= boxW && r[3] <= boxH)
    }

    @Test
    fun squareBox_fillsItExactly() {
        val r = squareIn(1080f, 1080f)
        assertEquals(0f, r[0], 0f)
        assertEquals(0f, r[1], 0f)
        assertEquals(1080f, r[2], 0f)
        assertEquals(1080f, r[3], 0f)
    }

    @Test
    fun degenerateBox_writesAnEmptySquare() {
        val zero = squareIn(0f, 0f)
        assertTrue(zero.all { it == 0f })
        val flat = squareIn(900f, 0f)
        assertEquals(0f, flat[2] - flat[0], 0f)
        assertEquals(0f, flat[3] - flat[1], 0f)
    }
}
