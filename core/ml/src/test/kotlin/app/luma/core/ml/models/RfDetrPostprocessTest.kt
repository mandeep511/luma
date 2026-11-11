package app.luma.core.ml.models

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Pure host post-processing; no model, no Android, no inference. */
class RfDetrClassMapTest {
    @Test
    fun coco91ToCoco80DropsTheHolesAndKeepsLabelOrder() {
        val map = RfDetrPostprocess.COCO80_BY_COCO91
        assertEquals(91, map.size)
        assertEquals(80, RfDetrPostprocess.COCO80_IDS.size)
        assertEquals(80, map.count { it >= 0 })

        // Every COCO-80 index appears exactly once, ascending with the id table.
        val used = map.filter { it >= 0 }
        assertEquals((0 until 80).toList(), used.sorted())
        assertArrayEquals(RfDetrPostprocess.COCO80_IDS, RfDetrPostprocess.COCO80_IDS.sortedArray())

        // The 11 unused COCO-91 ids (N/A plus the ten holes) map to nothing.
        val holes = (0 until 91).filter { map[it] < 0 }
        assertArrayEquals(RfDetrPostprocess.COCO91_HOLES, holes.toIntArray())
        for (id in RfDetrPostprocess.COCO91_HOLES) assertEquals(-1, map[id])

        // Spot checks against the CocoLabels order used by the object path.
        assertEquals(0, map[1]) // person
        assertEquals(11, map[13]) // stop sign
        assertEquals(12, map[14]) // parking meter
        assertEquals(24, map[27]) // backpack
        assertEquals(60, map[67]) // dining table
        assertEquals(61, map[70]) // toilet
        assertEquals(62, map[72]) // tv
        assertEquals(73, map[84]) // book
        assertEquals(79, map[90]) // toothbrush
    }
}

class RfDetrNmsTest {
    private fun box(x1: Float, y1: Float, x2: Float, y2: Float, score: Float, id: Int) =
        RfDetrBox(x1, y1, x2, y2, score, id)

    @Test
    fun overlappingBoxesAreSuppressedOnlyWithinOneClass() {
        val best = box(0.1f, 0.1f, 0.5f, 0.5f, 0.9f, 0)
        val duplicate = box(0.12f, 0.12f, 0.52f, 0.52f, 0.8f, 0)
        val otherClass = box(0.12f, 0.12f, 0.52f, 0.52f, 0.7f, 1)

        val kept = RfDetrPostprocess.nmsPerClass(listOf(duplicate, best, otherClass), 0.6f)

        // Same-class duplicate (~0.82 IoU) is gone; the identical box of another class survives.
        assertEquals(listOf(best, otherClass), kept)
    }

    @Test
    fun lowOverlapBoxesSurvive() {
        val a = box(0.1f, 0.1f, 0.3f, 0.3f, 0.9f, 0)
        val b = box(0.6f, 0.6f, 0.8f, 0.8f, 0.8f, 0)
        assertEquals(2, RfDetrPostprocess.nmsPerClass(listOf(a, b), 0.6f).size)
    }

    @Test
    fun iouOfDisjointBoxesIsZero() {
        assertEquals(
            0f,
            RfDetrPostprocess.iou(
                box(0f, 0f, 0.2f, 0.2f, 1f, 0),
                box(0.5f, 0.5f, 0.7f, 0.7f, 1f, 0),
            ),
            0f,
        )
        // Identical boxes are 1.0, and touching edges do not count as overlap.
        assertEquals(
            1f,
            RfDetrPostprocess.iou(
                box(0.2f, 0.2f, 0.6f, 0.6f, 1f, 0),
                box(0.2f, 0.2f, 0.6f, 0.6f, 1f, 0),
            ),
            1e-6f,
        )
        assertEquals(
            0f,
            RfDetrPostprocess.iou(
                box(0f, 0f, 0.2f, 0.2f, 1f, 0),
                box(0.2f, 0f, 0.4f, 0.2f, 1f, 0),
            ),
            0f,
        )
    }
}

class RfDetrTopKTest {
    @Test
    fun ordersQueriesByTheirBestClassLogitAndClampsK() {
        val classes = 3
        val rows = 4
        val logits =
            floatArrayOf(
                -1f,
                0.5f,
                0f, // row 0 -> 0.5
                2f,
                1f,
                0f, // row 1 -> 2.0
                0f,
                0f,
                -5f, // row 2 -> 0.0
                3f,
                0f,
                0f, // row 3 -> 3.0
            )

        assertArrayEquals(intArrayOf(3, 1, 0, 2), RfDetrPostprocess.topK(logits, rows, classes, 4))
        assertArrayEquals(intArrayOf(3, 1, 0), RfDetrPostprocess.topK(logits, rows, classes, 3))
        assertArrayEquals(IntArray(0), RfDetrPostprocess.topK(logits, rows, classes, 0))
        // k larger than the query count is clamped, never read past the table.
        assertArrayEquals(
            intArrayOf(3, 1, 0, 2),
            RfDetrPostprocess.topK(logits, rows, classes, 99),
        )
    }

    @Test
    fun gatherCopiesExactlyTheRequestedRowsAndZeroPadsTheRest() {
        // 4 rows x 2 values: [0,1] [2,3] [4,5] [6,7]
        val src = FloatArray(8) { it.toFloat() }
        val out = RfDetrPostprocess.gatherRows(src, 2, 4, intArrayOf(2, 0), outRows = 4)
        assertEquals(8, out.size)
        assertArrayEquals(floatArrayOf(4f, 5f, 0f, 1f, 0f, 0f, 0f, 0f), out, 0f)
    }

    @Test
    fun gatherRejectsRowsOutsideTheTableAndShortSources() {
        try {
            RfDetrPostprocess.gatherRows(FloatArray(8), 2, 4, intArrayOf(4), 1)
            fail("row 4 of 4 must be rejected")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("out of range"))
        }
        try {
            RfDetrPostprocess.gatherRows(FloatArray(6), 2, 4, intArrayOf(0), 1)
            fail("a 6-value source cannot hold 4 rows of 2")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("need"))
        }
        try {
            RfDetrPostprocess.topK(FloatArray(4), 2, 3, 2)
            fail("a 4-value table cannot hold 2 rows of 3")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("need"))
        }
    }
}

class RfDetrBoxMathTest {
    @Test
    fun cxcywhToXyxyClampsToTheFrame() {
        assertArrayEquals(
            floatArrayOf(0f, 0f, 0.9f, 1f),
            RfDetrPostprocess.cxcywhToXyxy(0.45f, 0.5f, 0.9f, 1.2f),
            1e-6f,
        )
        // Zero size and fully off-frame boxes collapse instead of producing inverted rectangles.
        assertTrue(RfDetrPostprocess.cxcywhToXyxy(0.5f, 0.5f, 0f, 0f).isEmpty())
        assertTrue(RfDetrPostprocess.cxcywhToXyxy(1.4f, 0.5f, 0.2f, 0.2f).isEmpty())
    }

    @Test
    fun decodeThresholdsMapsClassesAndSuppressesDuplicates() {
        val rows = 3
        val classes = RfDetrPostprocess.CLASSES
        val boxes =
            floatArrayOf(
                0.5f,
                0.5f,
                0.2f,
                0.2f, // row 0: centred 0.2 box
                0.505f,
                0.5f,
                0.2f,
                0.2f, // row 1: near duplicate of row 0
                0.2f,
                0.2f,
                0.1f,
                0.1f, // row 2: elsewhere
            )
        val logits = FloatArray(rows * classes) { -10f }
        logits[0 * classes + 1] = 3f // person, sigmoid ~0.953
        logits[1 * classes + 1] = 2.5f // person, ~0.924, suppressed by row 0
        logits[2 * classes + 2] = 0.2f // bicycle, ~0.55

        val out = RfDetrPostprocess.decode(boxes, logits, rows)

        assertEquals(2, out.size)
        assertEquals(0, out[0].classId)
        assertEquals(1, out[1].classId)
        assertTrue(out[0].score > out[1].score)
        // Normalized, ordered, clamped.
        for (b in out) {
            assertTrue(b.x1 in 0f..1f && b.y1 in 0f..1f && b.x2 in 0f..1f && b.y2 in 0f..1f)
            assertTrue(b.x2 > b.x1 && b.y2 > b.y1)
        }
    }

    @Test
    fun decodeDropsUnusedCoco91ClassesAndLowScores() {
        val rows = 2
        val classes = RfDetrPostprocess.CLASSES
        val boxes = floatArrayOf(0.5f, 0.5f, 0.2f, 0.2f, 0.5f, 0.5f, 0.2f, 0.2f)
        val logits = FloatArray(rows * classes) { -10f }
        logits[0 * classes + 12] = 6f // unused COCO-91 id
        logits[1 * classes + 1] = -5f // person but far below 0.45
        assertTrue(RfDetrPostprocess.decode(boxes, logits, rows).isEmpty())
    }

    @Test
    fun decodeCapsTheDetectionCount() {
        val rows = 40
        val classes = RfDetrPostprocess.CLASSES
        val boxes = FloatArray(rows * 4) { i -> if (i % 4 == 0) 0.5f else if (i % 4 == 1) 0.5f else 0.02f }
        val logits = FloatArray(rows * classes) { -10f }
        for (r in 0 until rows) logits[r * classes + 1] = 5f
        val out = RfDetrPostprocess.decode(boxes, logits, rows, maxDetections = 10)
        assertEquals(1, out.size) // all identical boxes: per-class NMS keeps one
        val varied = FloatArray(rows * 4)
        for (r in 0 until rows) {
            varied[r * 4] = 0.01f + r * 0.024f
            varied[r * 4 + 1] = 0.5f
            varied[r * 4 + 2] = 0.01f
            varied[r * 4 + 3] = 0.01f
        }
        assertEquals(10, RfDetrPostprocess.decode(varied, logits, rows, maxDetections = 10).size)
    }
}
