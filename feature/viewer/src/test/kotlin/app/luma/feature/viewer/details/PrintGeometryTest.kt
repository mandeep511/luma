package app.luma.feature.viewer.details

import org.junit.Assert.assertEquals
import org.junit.Test

/** §4 print rect on a 412dp-wide phone (dp = 1 so numbers read as dp). */
class PrintGeometryTest {
    private val band = 44f

    @Test
    fun portraitThreeByFour() {
        val r = printRect(412f, 3072, 4096, band, 1f)
        assertEquals(62f, r.left, 0.01f)
        assertEquals(44f, r.top, 0.01f)
        assertEquals(288f, r.width, 0.01f)
        assertEquals(384f, r.height, 0.01f)
    }

    @Test
    fun landscapeCentresInBand() {
        val r = printRect(412f, 4096, 3072, band, 1f)
        assertEquals(288f, r.width, 0.01f)
        assertEquals(216f, r.height, 0.01f)
        assertEquals(44f + (384f - 216f) / 2f, r.top, 0.01f)
    }

    @Test
    fun tallNarrowsToKeepMaxHeight() {
        val r = printRect(412f, 1000, 3000, band, 1f)
        assertEquals(384f, r.height, 0.01f)
        assertEquals(128f, r.width, 0.01f)
        assertEquals((412f - 128f) / 2f, r.left, 0.01f)
    }

    @Test
    fun panoramaUsesFullWidth() {
        val r = printRect(412f, 5000, 1000, band, 1f)
        assertEquals(364f, r.width, 0.01f)
        assertEquals(24f, r.left, 0.01f)
        assertEquals(72.8f, r.height, 0.01f)
    }

    @Test
    fun scalesWithDensity() {
        val r = printRect(412f * 2.625f, 3072, 4096, band * 2.625f, 2.625f)
        assertEquals(288f * 2.625f, r.width, 0.05f)
    }
}
