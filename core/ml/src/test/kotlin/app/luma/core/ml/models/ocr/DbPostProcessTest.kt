package app.luma.core.ml.models.ocr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DbPostProcessTest {
    private fun map(side: Int, block: (Int, Int) -> Float): FloatArray =
        FloatArray(side * side) { i -> block(i % side, i / side) }

    @Test
    fun oneFilledRectangleBecomesOneAnalyticallyUnclippedQuad() {
        val side = 64
        val probabilities = map(side) { x, y -> if (x in 10..39 && y in 20..29) 0.9f else 0.05f }
        val quads = DbPostProcess.detect(probabilities, side, side)
        assertEquals(1, quads.size)
        val quad = quads[0]
        // Box score is the mean probability inside the min-area rect (before unclip).
        assertEquals(0.9f, quad.score, 0.02f)
        // distance = area * ratio / perimeter = (29*9*1.4) / (2*38) ~= 4.8 px, so the corners move
        // outward by that distance on every side.
        assertTrue("left ${quad.x(0)}", quad.x(0) < 10f)
        assertTrue("right ${quad.x(1)}", quad.x(1) > 39f)
        assertTrue("top ${quad.y(0)}", quad.y(0) < 20f)
        assertTrue("bottom ${quad.y(2)}", quad.y(2) > 29f)
    }

    @Test
    fun belowThresholdProbabilitiesProduceNothing() {
        val side = 32
        val quads = DbPostProcess.detect(map(side) { _, _ -> 0.19f }, side, side)
        assertTrue(quads.isEmpty())
    }

    @Test
    fun blobSmallerThanMinimumSizeIsDropped() {
        val side = 32
        val probabilities = map(side) { x, y -> if (x in 5..6 && y in 5..6) 0.9f else 0f }
        assertTrue(DbPostProcess.detect(probabilities, side, side).isEmpty())
    }

    @Test
    fun lowConfidenceBoxIsDroppedByTheBoxThreshold() {
        val side = 64
        // A real box (min side 3 after thresholding) whose interior probability is only 0.3.
        val probabilities = map(side) { x, y -> if (x in 10..40 && y in 20..23) 0.3f else 0f }
        assertTrue(DbPostProcess.detect(probabilities, side, side).isEmpty())
    }

    @Test
    fun twoComponentsComeBackInReadingOrder() {
        val side = 64
        val probabilities =
            map(side) { x, y ->
                val right = x in 30..44 && y in 10..16
                val left = x in 4..20 && y in 10..16
                val lower = x in 4..20 && y in 30..36
                when {
                    right || left || lower -> 0.9f
                    else -> 0f
                }
            }
        val quads = OcrGeometry.sortReadingOrder(DbPostProcess.detect(probabilities, side, side))
        assertEquals(3, quads.size)
        // Top row first, left before right; the lower line last.
        assertEquals(4f, quads[0].x(0), 6f)
        assertEquals(30f, quads[1].x(0), 6f)
        assertTrue(quads[2].y(0) > quads[1].y(0))
    }

    @Test
    fun rowToleranceSwapsNeighboursThatAreVisuallyOnTheSameLine() {
        val left = OcrQuad(floatArrayOf(10f, 105f, 20f, 105f, 20f, 115f, 10f, 115f), 1f)
        val right = OcrQuad(floatArrayOf(50f, 100f, 60f, 100f, 60f, 110f, 50f, 110f), 1f)
        val ordered = OcrGeometry.sortReadingOrder(listOf(right, left))
        assertEquals(10f, ordered[0].x(0), 0f)
        assertEquals(50f, ordered[1].x(0), 0f)
    }
}
