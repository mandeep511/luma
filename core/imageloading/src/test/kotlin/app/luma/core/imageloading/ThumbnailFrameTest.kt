package app.luma.core.imageloading

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A stored thumbnail keeps the source's aspect ratio and is sized by its short side. The grid
 * centre-crops it (so the crop must be exactly [ThumbnailFrame]'s short side), and the viewer draws
 * the whole frame as the placeholder for the same photo — the reported open flash was a square crop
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
    fun panoramasAreCappedSoTheCacheCannotMultiply() {
        // 10:1 would be a 1000px long side at a 100px short side: the cap holds it at 2x.
        val size = ThumbnailFrame.sizeFor(10_000, 1_000, 100)
        assertEquals(200, size.width)
        assertEquals(100, size.height)
        assertEquals(ThumbnailFrame.MAX_LONG_SIDE_RATIO * size.shortSide, size.longSide)
    }

    @Test
    fun tallFramesAreCappedTheSameWay() {
        val size = ThumbnailFrame.sizeFor(500, 5_000, 64)
        assertEquals(64, size.width)
        assertEquals(128, size.height)
    }

    @Test
    fun degenerateSourceFallsBackToASquare() {
        val size = ThumbnailFrame.sizeFor(0, 0, 80)
        assertEquals(80, size.width)
        assertEquals(80, size.height)
        assertEquals(1, ThumbnailFrame.sizeFor(10, 10, 0).width)
    }

    @Test
    fun theGridCropStaysAtNativeResolution() {
        // Whatever the aspect, the centre square the grid draws is exactly the requested short
        // side.
        for ((w, h) in listOf(1920 to 1080, 1080 to 1920, 4000 to 3000, 3000 to 4000)) {
            val size = ThumbnailFrame.sizeFor(w, h, 128)
            assertEquals(128, size.shortSide)
            assertTrue(size.longSide >= size.shortSide)
        }
    }
}
