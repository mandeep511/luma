package app.luma.feature.viewer.image

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The fade rule of the viewer's develop (Google Photos teardown 2026-11-13, §3.3): the old layer
 * leaves, the new one is never translucent, and a shape change is always a hard cut.
 */
class ViewerDevelopTest {
    @Test
    fun thumbnailWithTheSameAspectFadesOut() {
        assertEquals(
            DevelopSwap.FADE,
            ViewerDevelop.swap(
                previous = DevelopPrevious.THUMBNAIL,
                previousWidthPx = 480,
                previousHeightPx = 360,
                incomingWidthPx = 1616,
                incomingHeightPx = 1212,
                reducedMotion = false,
            ),
        )
    }

    @Test
    fun aspectDifferenceAboveThreePercentHardCuts() {
        // 4:3 thumbnail, 3:2 decode: |1 - 1.333/1.5| = 11 %.
        assertEquals(
            DevelopSwap.CUT,
            ViewerDevelop.swap(
                previous = DevelopPrevious.THUMBNAIL,
                previousWidthPx = 480,
                previousHeightPx = 360,
                incomingWidthPx = 1500,
                incomingHeightPx = 1000,
                reducedMotion = false,
            ),
        )
        // Exactly at the guard the fade runs; just past it the swap cuts.
        assertTrue(ViewerDevelop.aspectsAgree(1000, 1000, 1030, 1000))
        assertFalse(ViewerDevelop.aspectsAgree(1000, 1000, 1031, 1000))
    }

    @Test
    fun rotatedAndPosterSourcesCutWhenTheStoredFrameDisagrees() {
        // Grid thumbnail stored landscape, EXIF-oriented decode portrait (a 90-degree mismatch).
        assertEquals(
            DevelopSwap.CUT,
            ViewerDevelop.swap(
                previous = DevelopPrevious.THUMBNAIL,
                previousWidthPx = 640,
                previousHeightPx = 480,
                incomingWidthPx = 480,
                incomingHeightPx = 640,
                reducedMotion = false,
            ),
        )
        // A video poster with black bars is a different shape from the frame it becomes.
        assertEquals(
            DevelopSwap.CUT,
            ViewerDevelop.swap(
                previous = DevelopPrevious.THUMBNAIL,
                previousWidthPx = 1920,
                previousHeightPx = 800,
                incomingWidthPx = 1920,
                incomingHeightPx = 1080,
                reducedMotion = false,
            ),
        )
    }

    @Test
    fun nothingPreviousMeansNoFrontLayer() {
        assertEquals(
            DevelopSwap.NONE,
            ViewerDevelop.swap(
                previous = DevelopPrevious.NONE,
                previousWidthPx = 0,
                previousHeightPx = 0,
                incomingWidthPx = 1616,
                incomingHeightPx = 1212,
                reducedMotion = false,
            ),
        )
    }

    @Test
    fun reducedMotionAlwaysCuts() {
        assertEquals(
            DevelopSwap.CUT,
            ViewerDevelop.swap(
                previous = DevelopPrevious.THUMBNAIL,
                previousWidthPx = 480,
                previousHeightPx = 360,
                incomingWidthPx = 1616,
                incomingHeightPx = 1212,
                reducedMotion = true,
            ),
        )
    }

    @Test
    fun aSecondDecodedTierSwapsInPlaceWithoutASecondFade() {
        // Nail -> preview: same geometry, only sharpness changes. Never a second fade.
        assertEquals(
            DevelopSwap.CUT,
            ViewerDevelop.swap(
                previous = DevelopPrevious.IMAGE,
                previousWidthPx = 1616,
                previousHeightPx = 1212,
                incomingWidthPx = 3232,
                incomingHeightPx = 2424,
                reducedMotion = false,
            ),
        )
    }

    @Test
    fun aDetailQualityUpgradeFadesIn() {
        // The HDR detail decode at zoom is a focused re-render of the same photo, not a ladder
        // tier: it fades so the sharper pixels arrive as a focus pull rather than a pop.
        assertEquals(
            DevelopSwap.FADE,
            ViewerDevelop.swap(
                previous = DevelopPrevious.IMAGE,
                previousWidthPx = 1616,
                previousHeightPx = 1212,
                incomingWidthPx = 3232,
                incomingHeightPx = 2424,
                reducedMotion = false,
                qualityUpgrade = true,
            ),
        )
    }

    @Test
    fun degenerateDimensionsCut() {
        assertEquals(
            DevelopSwap.CUT,
            ViewerDevelop.swap(
                previous = DevelopPrevious.THUMBNAIL,
                previousWidthPx = 0,
                previousHeightPx = 0,
                incomingWidthPx = 1616,
                incomingHeightPx = 1212,
                reducedMotion = false,
            ),
        )
        assertFalse(ViewerDevelop.aspectsAgree(480, 360, 0, 1212))
    }
}
