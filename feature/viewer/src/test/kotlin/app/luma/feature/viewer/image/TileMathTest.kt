package app.luma.feature.viewer.image

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TileMathTest {
    // Pixel 9 arithmetic from the teardown: 1080x2424, so the display long side is 2424.

    @Test
    fun ladder_landscapeUsesTheDisplayLongSideNotTheFitLongSide() {
        // A 4:3 landscape photo fits 1080x810: its fit long side is 1080, the screen's short side.
        val ladder = TileMath.previewLadder(1080, 2424, 4000, 360, active = true)
        assertEquals(1212, ladder.nailSidePx) // half the display long side
        assertEquals(2424, ladder.previewSidePx) // display long side, no 2x fit overshoot
        assertEquals(1212, ladder.firstSidePx)
    }

    @Test
    fun ladder_portraitKeepsTheNailEvenBelowFit() {
        // A 3:4 photo fills the height, so fit long = display long. The nail is still 6.7x sharper
        // than the grid thumbnail and arrives ~4x faster than the preview.
        val ladder = TileMath.previewLadder(2424, 2424, 4000, 360, active = true)
        assertEquals(1212, ladder.nailSidePx)
        assertEquals(2424, ladder.previewSidePx)
    }

    @Test
    fun ladder_panorama() {
        // 8000x2000 fits 1080x270; its whole-frame thumbnail is 720x180 (short side 180).
        val ladder = TileMath.previewLadder(1080, 2424, 8000, 180, active = true)
        assertEquals(1212, ladder.nailSidePx)
        assertEquals(2424, ladder.previewSidePx)
    }

    @Test
    fun ladder_tinySourceSkipsTheNailAndNeverUpscales() {
        // 800px source: the preview is the source itself and a 1212px nail would decode it again.
        val ladder = TileMath.previewLadder(1080, 2424, 800, 360, active = true)
        assertEquals(0, ladder.nailSidePx)
        assertEquals(800, ladder.previewSidePx)
        assertEquals(800, ladder.firstSidePx)
    }

    @Test
    fun ladder_videoPosterSource() {
        // 1920x1080 clip: the poster ladder stops at the source long side, nail still applies.
        val ladder = TileMath.previewLadder(1080, 2424, 1920, 360, active = true)
        assertEquals(1212, ladder.nailSidePx)
        assertEquals(1920, ladder.previewSidePx)
    }

    @Test
    fun ladder_unknownDisplayFallsBackToFit() {
        val ladder = TileMath.previewLadder(1080, 0, 4000, 360, active = true)
        assertEquals(540, ladder.nailSidePx) // half of the fit long side
        assertEquals(1080, ladder.previewSidePx)
    }

    @Test
    fun ladder_skipsTheNailWhenTheThumbnailIsAlreadyBigger() {
        // A small window: the nail would be 300px, less than the 360px thumbnail's short side.
        val ladder = TileMath.previewLadder(600, 600, 4000, 360, active = true)
        assertEquals(0, ladder.nailSidePx)
        assertEquals(600, ladder.previewSidePx)
    }

    @Test
    fun ladder_neighboursStayAtFit() {
        val ladder = TileMath.previewLadder(1440, 2424, 4000, 360, active = false)
        assertEquals(0, ladder.nailSidePx)
        assertEquals(1440, ladder.previewSidePx)
    }

    @Test
    fun ladder_capsThePreviewAt2560ButNeverBelowFit() {
        val capped = TileMath.previewLadder(1400, 3200, 6000, 360, active = true)
        assertEquals(1600, capped.nailSidePx)
        assertEquals(2560, capped.previewSidePx)
        // A window longer than the cap still gets one preview pixel per fit pixel.
        val wide = TileMath.previewLadder(3000, 3200, 6000, 360, active = true)
        assertEquals(1600, wide.nailSidePx)
        assertEquals(3000, wide.previewSidePx)
    }

    @Test
    fun ladder_noFitNoTargets() {
        assertEquals(TileMath.PreviewLadder(0, 0), TileMath.previewLadder(0, 2424, 4000, 360, true))
        assertEquals(0, TileMath.screenNailSide(0))
        assertEquals(1212, TileMath.screenNailSide(2424))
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
        // Below the detail threshold: the preview is the whole image.
        assertFalse(TileMath.needsTiles(1.4f, 2560, 8000, fit * 1.4f))
        assertFalse(TileMath.needsTiles(1.5f, 2560, 8000, fit * 1.5f))
        // 1.6x: 2304 * 1.05 = 2419 <= 2560 -> preview still has a pixel per screen pixel.
        assertFalse(TileMath.needsTiles(1.6f, 2560, 8000, fit * 1.6f))
        // 2.0x: 2880 * 1.05 = 3024 > 2560 -> tiles.
        assertTrue(TileMath.needsTiles(2f, 2560, 8000, fit * 2f))
        // A landscape fit is covered further by the display-sized preview: 2424 / (1080*2) = 1.12.
        assertFalse(TileMath.needsTiles(2f, 2424, 8000, 1080f * 2f))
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
