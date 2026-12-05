package app.luma.feature.editor.video.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for "the video is squeezed to the size of the view": the preview letterboxes the
 * clip at its own aspect ratio inside whatever stage the layout gives it.
 */
class VideoPreviewMathTest {
    @Test
    fun portraitClipInAWideStageIsFullHeightAndCentred() {
        // 9:16 in a 400x300 stage: height-bound, so 168.75 wide with equal side bars.
        val r = VideoPreviewMath.fitRect(400f, 300f, 1080, 1920)
        assertEquals(300f, r.height, 0.01f)
        assertEquals(300f * 1080f / 1920f, r.width, 0.01f)
        assertEquals((400f - r.width) / 2f, r.left, 0.01f)
        assertEquals(0f, r.top, 0.01f)
    }

    @Test
    fun landscapeClipInATallStageIsFullWidthAndCentred() {
        val r = VideoPreviewMath.fitRect(400f, 600f, 1920, 1080)
        assertEquals(400f, r.width, 0.01f)
        assertEquals(400f * 1080f / 1920f, r.height, 0.01f)
        assertEquals((600f - r.height) / 2f, r.top, 0.01f)
    }

    @Test
    fun squareClipFitsTheShortAxis() {
        val r = VideoPreviewMath.fitRect(400f, 300f, 1000, 1000)
        assertEquals(300f, r.width, 0.01f)
        assertEquals(300f, r.height, 0.01f)
        assertEquals(50f, r.left, 0.01f)
    }

    @Test
    fun aStageWithTheSameAspectIsFilledExactly() {
        val r = VideoPreviewMath.fitRect(411f, 231.1875f, 1920, 1080)
        assertEquals(0f, r.left, 0.01f)
        assertEquals(0f, r.top, 0.01f)
        assertEquals(411f, r.width, 0.01f)
        assertEquals(231.1875f, r.height, 0.01f)
    }

    @Test
    fun anUnmeasuredClipFillsTheStageInsteadOfCollapsing() {
        val r = VideoPreviewMath.fitRect(400f, 300f, 0, 0)
        assertEquals(400f, r.width, 0.01f)
        assertEquals(300f, r.height, 0.01f)
    }

    @Test
    fun aZeroStageIsEmptyAndNeverNaN() {
        val r = VideoPreviewMath.fitRect(0f, 0f, 1920, 1080)
        assertTrue(r.width == 0f && r.height == 0f)
    }

    @Test
    fun theRectAlwaysFitsInsideTheStage() {
        for ((boxW, boxH) in listOf(400f to 300f, 300f to 400f, 1080f to 2400f)) {
            for ((w, h) in listOf(1920 to 1080, 1080 to 1920, 640 to 480, 1000 to 1000)) {
                val r = VideoPreviewMath.fitRect(boxW, boxH, w, h)
                assertTrue(r.left >= 0f && r.top >= 0f)
                assertTrue(r.right <= boxW + 0.01f && r.bottom <= boxH + 0.01f)
                assertEquals(w.toFloat() / h, r.width / r.height, 0.01f)
            }
        }
    }

    @Test
    fun aQuarterTurnSwapsTheDisplayAxesAndHalfTurnDoesNot() {
        assertEquals(1080, VideoPreviewMath.displayWidth(1920, 1080, 90))
        assertEquals(1920, VideoPreviewMath.displayHeight(1920, 1080, 90))
        assertEquals(1080, VideoPreviewMath.displayWidth(1920, 1080, 270))
        assertEquals(1920, VideoPreviewMath.displayWidth(1920, 1080, 180))
        assertEquals(1080, VideoPreviewMath.displayHeight(1920, 1080, 180))
        assertEquals(1920, VideoPreviewMath.displayWidth(1920, 1080, 0))
        // A negative quarter turn is the same axis swap, not the unrotated size.
        assertEquals(1080, VideoPreviewMath.displayWidth(1920, 1080, -90))
    }
}