package app.luma.feature.editor.look

import app.luma.feature.editor.recipe.AdjustParam
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LooksTest {
    @Test
    fun histogramAndAutoIgnoreTransparentMargins() {
        val pixels = intArrayOf(0, 0x00ffffff, 0xff000000.toInt(), 0xffffffff.toInt())
        val counts = app.luma.feature.editor.adjust.lumaCounts(pixels)
        assertEquals(2, counts.sum())
        assertEquals(1, counts[0])
        assertEquals(1, counts[255])
        assertEquals(.5f, LookAnalysis.analyzePixels(pixels).meanLuma, .001f)
        assertEquals(.5f, LookAnalysis.analyzePixels(IntArray(30)).meanLuma, .001f)
    }

    @Test
    fun blackAndWhitePixelsSplitTheHistogram() {
        val black = LookAnalysis.analyzePixels(IntArray(100) { 0xFF000000.toInt() })
        assertEquals(0f, black.meanLuma, 0.001f)
        assertEquals(0f, black.p90Luma, 0.001f)
        val white = LookAnalysis.analyzePixels(IntArray(100) { 0xFFFFFFFF.toInt() })
        assertEquals(1f, white.meanLuma, 0.001f)
        assertEquals(1f, white.p90Luma, 0.001f)
    }

    @Test
    fun autoStaysBoundedAndExplainsItself() {
        val dark = EditLooks.auto(PhotoStats(0.12f, 0.02f, 0.22f, 0.10f))
        assertTrue(dark.values[AdjustParam.Exposure] > 0f)
        assertTrue(dark.values[AdjustParam.Shadows] > 0f)
        assertTrue(dark.measured)
        assertTrue(dark.description.isNotBlank())
        for (p in AdjustParam.entries) {
            assertTrue("${p.name} in range", dark.values[p] in -1f..1f)
        }
        val flat = EditLooks.auto(PhotoStats(0.5f, 0.48f, 0.52f, 0.3f))
        assertTrue("flat contrast is lifted", flat.values[AdjustParam.Contrast] > 0f)
        val bright = EditLooks.auto(PhotoStats(0.9f, 0.7f, 0.99f, 0.2f))
        assertTrue("bright highlights are protected", bright.values[AdjustParam.Highlights] <= 0f)
        assertTrue(bright.values[AdjustParam.Exposure] <= 0f)
    }

    @Test
    fun fixedLooksAreDistinctAndMonoRemovesColour() {
        assertEquals(EditLooks.fixed.size, EditLooks.fixed.map { it.name }.distinct().size)
        assertEquals(-1f, EditLooks.Mono.values[AdjustParam.Saturation], 0.0001f)
        assertEquals(-1f, EditLooks.Noir.values[AdjustParam.Saturation], 0.0001f)
        assertTrue(EditLooks.Warm.values[AdjustParam.Warmth] > 0f)
        assertFalse(EditLooks.Original.measured)
    }
}
