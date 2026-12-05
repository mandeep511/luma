package app.luma.feature.all.create

import app.luma.core.model.MediaId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The framing verbs a screen reader can reach. Pan and zoom are the only two that depend on the
 * slot's measured size and on the photo's own dimensions, so they are the two that can silently
 * show background through a slot. These tests pin the clamp, not the gesture (the gesture path is
 * the same math, driven per frame).
 */
@RunWith(RobolectricTestRunner::class)
class CollageFramingMathTest {
    private fun frame() = CollageFrame(MediaId(1))

    @Test
    fun aPhotoThatExactlyCoversItsSlotCannotPan() {
        // 200x200 source in a 100x100 slot at scale 1: cover is the whole slot, zero slack.
        val frame = frame()
        val moved =
            CollageExportMath.panFrame(
                frame,
                dx = 0.08f,
                dy = 0.08f,
                srcW = 200,
                srcH = 200,
                dstW = 100f,
                dstH = 100f,
            )
        assertFalse(moved)
        assertEquals(0f, frame.offsetX, 0f)
        assertEquals(0f, frame.offsetY, 0f)
    }

    @Test
    fun aPortraitPhotoPansVerticallyAndStopsAtTheSlack() {
        // 100x200 source in a 100x100 slot: cover leaves 0.5 slot of vertical slack, none horizontal.
        val frame = frame()
        repeat(20) {
            CollageExportMath.panFrame(
                frame,
                dx = 0.08f,
                dy = 0.08f,
                srcW = 100,
                srcH = 200,
                dstW = 100f,
                dstH = 100f,
            )
        }
        assertEquals(0f, frame.offsetX, 0f)
        assertEquals(0.5f, frame.offsetY, 0.0001f)
    }

    @Test
    fun zoomClampsToTheSliderRangeAndStopsMovingAtTheEnd() {
        val frame = frame()
        assertTrue(
            CollageExportMath.zoomFrame(
                frame,
                factor = 1.25f,
                srcW = 200,
                srcH = 200,
                dstW = 100f,
                dstH = 100f,
            )
        )
        assertEquals(1.25f, frame.scale, 0.0001f)
        repeat(10) {
            CollageExportMath.zoomFrame(
                frame,
                factor = 2f,
                srcW = 200,
                srcH = 200,
                dstW = 100f,
                dstH = 100f,
            )
        }
        assertEquals(4f, frame.scale, 0.0001f)
        assertFalse(
            CollageExportMath.zoomFrame(
                frame,
                factor = 2f,
                srcW = 200,
                srcH = 200,
                dstW = 100f,
                dstH = 100f,
            )
        )
        assertTrue(
            CollageExportMath.zoomFrame(
                frame,
                factor = 0.125f,
                srcW = 200,
                srcH = 200,
                dstW = 100f,
                dstH = 100f,
            )
        )
        assertEquals(1f, frame.scale, 0.0001f)
        assertFalse(
            CollageExportMath.zoomFrame(
                frame,
                factor = 0.5f,
                srcW = 200,
                srcH = 200,
                dstW = 100f,
                dstH = 100f,
            )
        )
    }

    @Test
    fun zoomingOutPullsAPreviouslyLegalPanBackInsideTheSlot() {
        // Zoom to 4 and pan to the edge, then zoom all the way out: at scale 1 the square photo
        // exactly covers the slot, so any leftover offset would expose the background.
        val frame = frame()
        repeat(10) {
            CollageExportMath.zoomFrame(
                frame,
                factor = 2f,
                srcW = 200,
                srcH = 200,
                dstW = 100f,
                dstH = 100f,
            )
        }
        CollageExportMath.panFrame(
            frame,
            dx = 0.5f,
            dy = 0.5f,
            srcW = 200,
            srcH = 200,
            dstW = 100f,
            dstH = 100f,
        )
        assertEquals(0.5f, frame.offsetX, 0.0001f)
        CollageExportMath.zoomFrame(
            frame,
            factor = 0.25f,
            srcW = 200,
            srcH = 200,
            dstW = 100f,
            dstH = 100f,
        )
        assertEquals(1f, frame.scale, 0.0001f)
        assertEquals(0f, frame.offsetX, 0f)
        assertEquals(0f, frame.offsetY, 0f)
    }

    @Test
    fun anUnmeasuredSlotRefusesTheActionInsteadOfGuessing() {
        val frame = frame()
        assertFalse(
            CollageExportMath.panFrame(
                frame,
                dx = 0.08f,
                dy = 0f,
                srcW = 200,
                srcH = 200,
                dstW = 0f,
                dstH = 0f,
            )
        )
        assertFalse(
            CollageExportMath.zoomFrame(
                frame,
                factor = 1.25f,
                srcW = 200,
                srcH = 200,
                dstW = 0f,
                dstH = 0f,
            )
        )
    }
}
