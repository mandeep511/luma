package app.luma.core.imageloading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A stored thumbnail keeps the source's aspect ratio and is sized by its short side. The grid
 * centre-crops it (so the crop must be exactly [ThumbnailFrame]'s short side), and the viewer draws
 * the whole frame as the placeholder for the same photo - the reported open flash was a square crop
 * standing in for a different picture.
 */
class ThumbnailFrameTest {
    @Test
    fun landscapeKeepsItsAspectAndTheShortSideIsTheCellSize() {
        val size = ThumbnailFrame.sizeFor(1920, 1080, 100)
        assertEquals(178, size.width)
        assertEquals(100, size.height)
        assertEquals(100, size.shortSide)
    }

    @Test
    fun portraitKeepsItsAspectOnTheOtherAxis() {
        val size = ThumbnailFrame.sizeFor(1080, 1920, 100)
        assertEquals(100, size.width)
        assertEquals(178, size.height)
    }

    @Test
    fun fourByThreeIsTheCommonCameraCase() {
        val size = ThumbnailFrame.sizeFor(4000, 3000, 120)
        assertEquals(160, size.width)
        assertEquals(120, size.height)
    }

    @Test
    fun squareIsUnchangedFromTheOldSquareCrop() {
        val size = ThumbnailFrame.sizeFor(1000, 1000, 96)
        assertEquals(96, size.width)
        assertEquals(96, size.height)
    }

    @Test
    fun panoramaShrinksBothSidesSoTheAspectStaysTrue() {
        // A 10:1 frame may not exceed four times the square cell's area. The old rule clamped the
        // long side while pinning the short side, which stored a 2:1 frame and squashed the photo.
        val size = ThumbnailFrame.sizeFor(10_000, 1_000, 100)
        assertAspect(10.0, size)
        assertTrue(size.area <= 4L * 100 * 100)
        assertEquals(632, size.width)
        assertEquals(63, size.height)
    }

    @Test
    fun tallFramesFollowTheSameAreaRule() {
        val size = ThumbnailFrame.sizeFor(500, 5_000, 64)
        assertAspect(0.1, size)
        assertTrue(size.area <= 4L * 64 * 64)
    }

    @Test
    fun aModeratePanoramaKeepsTheFullCellShortSide() {
        // Up to the area budget nothing shrinks, so the grid crop stays exactly at cell resolution.
        val size = ThumbnailFrame.sizeFor(4_000, 1_000, 100)
        assertEquals(400, size.width)
        assertEquals(100, size.height)
        assertAspect(4.0, size)
    }

    @Test
    fun degenerateSourceFallsBackToASquare() {
        val size = ThumbnailFrame.sizeFor(0, 0, 80)
        assertEquals(80, size.width)
        assertEquals(80, size.height)
        assertEquals(1, ThumbnailFrame.sizeFor(10, 10, 0).width)
    }

    @Test
    fun theGridCropStaysAtNativeResolutionForOrdinaryPhotos() {
        // Whatever the aspect up to the area budget, the centre square the grid draws is exactly
        // the requested short side.
        for ((w, h) in listOf(1920 to 1080, 1080 to 1920, 4000 to 3000, 3000 to 4000)) {
            val size = ThumbnailFrame.sizeFor(w, h, 128)
            assertEquals(128, size.shortSide)
            assertTrue(size.longSide >= size.shortSide)
        }
    }

    @Test
    fun everyFrameIsAspectTrueAndInsideTheAreaBudget() {
        val ratios = listOf(1.0, 1.5, 4.0 / 3.0, 16.0 / 9.0, 2.0, 3.0, 4.0, 8.0, 16.0, 32.0)
        for (ratio in ratios) {
            val w = (1000 * ratio).toInt()
            val size = ThumbnailFrame.sizeFor(w, 1000, 128)
            assertAspect(ratio, size)
            assertTrue(
                "ratio $ratio stored ${size.width}x${size.height}",
                size.area <= 4L * 128 * 128,
            )
            // The pipeline accepts a cached frame at half the requested size. The budget keeps
            // that true through 16:1; beyond it the frame is a sliver and may be re-requested.
            if (ratio <= 16.0) {
                assertTrue(
                    "ratio $ratio short side ${size.shortSide}",
                    size.shortSide * 2 >= 128,
                )
            }
        }
    }

    /** The stored frame's aspect matches the source within rounding (1 px each side). */
    private fun assertAspect(expected: Double, size: FrameSize) {
        val actual = size.width.toDouble() / size.height
        val tolerance = expected * 0.02
        assertTrue(
            "expected aspect ~$expected, stored ${size.width}x${size.height} ($actual)",
            kotlin.math.abs(actual - expected) <= tolerance,
        )
    }
}
