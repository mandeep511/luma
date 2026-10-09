package app.luma.feature.viewer.image

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TileMathTest {
    @Test
    fun previewTarget_neighbourIsFit_activeIsTwiceFitCapped_neverAboveSource() {
        assertEquals(1440, TileMath.previewTargetSide(1440, 4000, active = false))
        assertEquals(2560, TileMath.previewTargetSide(1440, 4000, active = true))
        assertEquals(2000, TileMath.previewTargetSide(1000, 4000, active = true))
        assertEquals(1200, TileMath.previewTargetSide(1440, 1200, active = true))
        // Fit larger than the cap: never below fit.
        assertEquals(3000, TileMath.previewTargetSide(3000, 0, active = true))
        assertEquals(0, TileMath.previewTargetSide(0, 4000, active = true))
    }

    @Test
    fun sampleSize_isLargestPowerOfTwoStillAtLeastScreenResolution() {
        assertEquals(2, TileMath.sampleSizeFor(4000, 1440f)) // 2000 >= 1440, 1000 < 1440
        assertEquals(1, TileMath.sampleSizeFor(4000, 2001f))
        assertEquals(1, TileMath.sampleSizeFor(4000, 9000f)) // beyond 1:1
        assertEquals(4, TileMath.sampleSizeFor(4000, 1000f)) // exactly 1000 at /4
        assertEquals(1, TileMath.sampleSizeFor(0, 1000f))
    }

    @Test
    fun needsTiles_onlyWhenPreviewCannotResolveTheScreen() {
        val fit = 1440f
        // At fit: never.
        assertFalse(TileMath.needsTiles(1f, 2560, 8000, fit))
        // 1.5x: preview 2560 >= 2160 * 1.2? no (2592) -> tiles.
        assertTrue(TileMath.needsTiles(1.5f, 2560, 8000, fit * 1.5f))
        // 1.4x: 2016 * 1.2 = 2419 <= 2560 -> preview is enough.
        assertFalse(TileMath.needsTiles(1.4f, 2560, 8000, fit * 1.4f))
        // Preview already full resolution.
        assertFalse(TileMath.needsTiles(4f, 3000, 3000, fit * 4f))
        // Source barely larger than preview: tiles at the chosen sample must beat it.
        assertTrue(TileMath.needsTiles(3f, 2560, 2700, fit * 3f))
    }

    @Test
    fun tileKey_roundTrips() {
        val k = TileMath.tileKey(8, 1234, 567)
        assertEquals(8, TileMath.sampleOf(k))
        assertEquals(1234, TileMath.colOf(k))
        assertEquals(567, TileMath.rowOf(k))
    }

    @Test
    fun visibleRange_coversRegionPlusMargin_clampedToGrid() {
        // 4096 x 3072 at sample 1: 8 x 6 tiles of 512.
        val out = IntArray(4)
        TileMath.visibleRange(4096, 3072, 1, 0.25f, 0.25f, 0.5f, 0.5f, out)
        // x 1024..2048 (+-128) -> cols 1..4; y 768..1536 (+-128) -> rows 1..3.
        assertArrayEquals(intArrayOf(1, 1, 4, 3), out)
        TileMath.visibleRange(4096, 3072, 1, 0f, 0f, 1f, 1f, out)
        assertArrayEquals(intArrayOf(0, 0, 7, 5), out)
        // Sample 4: tile = 2048 source px -> 2 x 2 grid.
        TileMath.visibleRange(4096, 3072, 4, 0f, 0f, 1f, 1f, out)
        assertArrayEquals(intArrayOf(0, 0, 1, 1), out)
    }

    @Test
    fun visibleTiles_centreFirst() {
        val keys = TileMath.visibleTiles(4096, 4096, 1, 0.375f, 0.375f, 0.625f, 0.625f)
        // Region x 1536..2560: cols 2..5 with margin (1408..2688); centre col/row 3.5 -> 3,4.
        val first = keys.first()
        val c = TileMath.colOf(first)
        val r = TileMath.rowOf(first)
        assertTrue(c in 3..4 && r in 3..4)
        val corner = keys.last()
        assertTrue(
            TileMath.colOf(corner) in intArrayOf(2, 5) && TileMath.rowOf(corner) in intArrayOf(2, 5)
        )
        assertEquals(16, keys.size)
    }

    @Test
    fun tileBounds_lastTileClampedToImage() {
        val out = FloatArray(4)
        TileMath.tileBounds(1000, 600, TileMath.tileKey(1, 1, 1), out)
        assertArrayEquals(floatArrayOf(0.512f, 512 / 600f, 1f, 1f), out, 1e-6f)
    }

    @Test
    fun orientedToRaw_mapsEachRightAngle() {
        val out = FloatArray(4)
        // Top-left quarter of the oriented image.
        TileMath.orientedToRaw(0f, 0f, 0.5f, 0.5f, 0, out)
        assertArrayEquals(floatArrayOf(0f, 0f, 0.5f, 0.5f), out, 0f)
        // Raw rotated 90 CW to display: oriented top-left came from raw bottom-left.
        TileMath.orientedToRaw(0f, 0f, 0.5f, 0.5f, 90, out)
        assertArrayEquals(floatArrayOf(0f, 0.5f, 0.5f, 1f), out, 0f)
        TileMath.orientedToRaw(0f, 0f, 0.5f, 0.5f, 180, out)
        assertArrayEquals(floatArrayOf(0.5f, 0.5f, 1f, 1f), out, 0f)
        // 270: oriented top-left came from raw top-right.
        TileMath.orientedToRaw(0f, 0f, 0.5f, 0.5f, 270, out)
        assertArrayEquals(floatArrayOf(0.5f, 0f, 1f, 0.5f), out, 0f)
        // Non-square region at 90: width and height swap.
        TileMath.orientedToRaw(0.1f, 0.2f, 0.3f, 0.6f, -270, out)
        assertArrayEquals(floatArrayOf(0.2f, 0.7f, 0.6f, 0.9f), out, 1e-6f)
    }
}
