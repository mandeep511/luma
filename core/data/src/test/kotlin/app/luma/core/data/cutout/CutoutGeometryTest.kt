package app.luma.core.data.cutout

import app.luma.core.model.NormBox
import app.luma.core.model.NormPoint
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CutoutGeometryTest {
    private fun mask(
        width: Int = 200,
        height: Int = 200,
        paint: (x: Int, y: Int) -> Int,
    ): ByteArray = ByteArray(width * height) { i -> paint(i % width, i / width).toByte() }

    @Test
    fun rectangleBoundingBoxAndCoverage() {
        val alpha = mask { x, y -> if (x in 20 until 100 && y in 40 until 180) 255 else 0 }
        val bbox = CutoutGeometry.boundingBox(alpha, 200, 200)
        assertNotNull(bbox)
        assertEquals(0.10f, bbox!!.left, 0.001f)
        assertEquals(0.20f, bbox.top, 0.001f)
        assertEquals(0.50f, bbox.right, 0.001f)
        assertEquals(0.90f, bbox.bottom, 0.001f)
        assertEquals(80f * 140f / 40_000f, CutoutGeometry.coverage(alpha, 200, 200), 0.001f)
    }

    @Test
    fun emptyMaskHasNoBoxOrContour() {
        val empty = ByteArray(200 * 200)
        assertEquals(null, CutoutGeometry.boundingBox(empty, 200, 200))
        assertEquals(0, CutoutGeometry.contour(empty, 200, 200).size)
        assertEquals(0f, CutoutGeometry.coverage(empty, 200, 200), 0f)
    }

    @Test
    fun contourFollowsTheLargestRegion() {
        val alpha = mask { x, y ->
            when {
                // Small decoy first.
                x in 2..20 && y in 2..20 -> 255
                // Subject: a disc in the middle.
                (x - 100) * (x - 100) + (y - 100) * (y - 100) <= 60 * 60 -> 255
                else -> 0
            }
        }
        val contour = CutoutGeometry.contour(alpha, 200, 200)
        assertTrue("contour should have several points", contour.size >= 8)
        var minX = 1f
        var maxX = 0f
        var minY = 1f
        var maxY = 0f
        var i = 0
        while (i + 1 < contour.size) {
            minX = minOf(minX, contour[i])
            maxX = maxOf(maxX, contour[i])
            minY = minOf(minY, contour[i + 1])
            maxY = maxOf(maxY, contour[i + 1])
            i += 2
        }
        // The disc (0.2..0.8) wins over the decoy, allowing for the trace grid.
        assertTrue(minX in 0.15f..0.30f)
        assertTrue(maxX in 0.70f..0.85f)
        assertTrue(minY in 0.15f..0.30f)
        assertTrue(maxY in 0.70f..0.85f)
        assertTrue(abs((minX + maxX) / 2f - 0.5f) < 0.06f)
    }

    @Test
    fun containsUsesTheTappedPixelNotTheBoundingBox() {
        val alpha = mask { x, y ->
            if ((x - 100) * (x - 100) + (y - 100) * (y - 100) <= 40 * 40) 255 else 0
        }
        assertTrue(CutoutGeometry.contains(alpha, 200, 200, NormPoint(0.5f, 0.5f)))
        // Inside the bbox corner, outside the disc.
        assertFalse(CutoutGeometry.contains(alpha, 200, 200, NormPoint(0.32f, 0.32f)))
        assertFalse(CutoutGeometry.contains(alpha, 200, 200, NormPoint(1.2f, 0.5f)))
    }

    @Test
    fun screenMappingMatchesFitAndZoomAndInverts() {
        // 400x800 viewport, a 200x400 photo at fit: fit = (100, 0, 200x400) px.
        val out = FloatArray(4)
        CutoutGeometry.screenRect(
            NormBox(0.25f, 0.5f, 0.75f, 1f),
            fitLeft = 100f,
            fitTop = 0f,
            fitWidth = 200f,
            fitHeight = 400f,
            scale = 2f,
            offsetX = 10f,
            offsetY = -20f,
            out = out,
        )
        // centre x = 210, width = 400: 0.25..0.75 -> 110..310
        assertEquals(110f, out[0], 0.01f)
        assertEquals(310f, out[2], 0.01f)
        // centre y = 180, height = 800: 0.5..1 -> 180..580
        assertEquals(180f, out[1], 0.01f)
        assertEquals(580f, out[3], 0.01f)

        val point = FloatArray(2)
        assertTrue(
            CutoutGeometry.imagePoint(
                screenX = 310f,
                screenY = 380f,
                fitLeft = 100f,
                fitTop = 0f,
                fitWidth = 200f,
                fitHeight = 400f,
                scale = 2f,
                offsetX = 10f,
                offsetY = -20f,
                out = point,
            )
        )
        assertEquals(0.75f, point[0], 0.001f)
        assertEquals(0.75f, point[1], 0.001f)

        val outside = FloatArray(2)
        assertFalse(
            CutoutGeometry.imagePoint(
                0f,
                0f,
                100f,
                0f,
                200f,
                400f,
                2f,
                10f,
                -20f,
                outside,
            )
        )
    }

    @Test
    fun exifRotationMapsRawBoxesToDisplayedSpace() {
        val raw = NormBox(0.10f, 0.20f, 0.40f, 0.60f)
        fun assertBox(expected: NormBox, actual: NormBox) {
            assertEquals(expected.left, actual.left, 1e-5f)
            assertEquals(expected.top, actual.top, 1e-5f)
            assertEquals(expected.right, actual.right, 1e-5f)
            assertEquals(expected.bottom, actual.bottom, 1e-5f)
        }
        assertBox(raw, CutoutGeometry.orientedBox(raw, 0))
        assertBox(NormBox(0.40f, 0.10f, 0.80f, 0.40f), CutoutGeometry.orientedBox(raw, 90))
        assertBox(NormBox(0.60f, 0.40f, 0.90f, 0.80f), CutoutGeometry.orientedBox(raw, 180))
        assertBox(NormBox(0.20f, 0.60f, 0.60f, 0.90f), CutoutGeometry.orientedBox(raw, 270))
        // Normalization keeps negative/over-rotated EXIF values sane.
        assertBox(
            CutoutGeometry.orientedBox(raw, 90),
            CutoutGeometry.orientedBox(raw, 450),
        )
    }

    @Test
    fun orientationUsesTheDisplayedAspectForFit() {
        // A 400x200 raw photo shown at 90° is 200x400; fit in 400x800 is (100,0,200x400).
        val out = FloatArray(4)
        CutoutGeometry.screenRect(
            NormBox(0f, 0f, 1f, 1f),
            100f,
            0f,
            200f,
            400f,
            1f,
            0f,
            0f,
            out,
        )
        assertEquals(100f, out[0], 0.01f)
        assertEquals(300f, out[2], 0.01f)
        assertEquals(0f, out[1], 0.01f)
        assertEquals(400f, out[3], 0.01f)
    }
}
