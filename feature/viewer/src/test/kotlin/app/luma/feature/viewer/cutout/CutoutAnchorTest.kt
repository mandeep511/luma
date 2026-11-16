package app.luma.feature.viewer.cutout

import app.luma.core.model.NormBox
import org.junit.Assert.assertEquals
import org.junit.Test

class CutoutAnchorTest {
    private fun anchor(
        bbox: NormBox?,
        scale: Float = 1f,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
    ) =
        CutoutAnchor.forSubject(
            fitLeft = 0f,
            fitTop = 0f,
            fitWidth = 1000f,
            fitHeight = 1000f,
            bbox = bbox,
            scale = scale,
            offsetX = offsetX,
            offsetY = offsetY,
            viewportWidth = 1000f,
            viewportHeight = 1000f,
            cardWidth = 200f,
            cardHeight = 60f,
            margin = 10f,
            gap = 10f,
        )

    @Test
    fun sitsJustBelowTheSubjectCentredOnIt() {
        val at = anchor(NormBox(0.2f, 0.2f, 0.4f, 0.4f))
        assertEquals(200f, at.x, 0.01f)
        assertEquals(410f, at.y, 0.01f)
    }

    @Test
    fun flipsAboveWhenTheSubjectIsNearTheBottom() {
        val at = anchor(NormBox(0.2f, 0.9f, 0.4f, 0.95f))
        assertEquals(200f, at.x, 0.01f)
        assertEquals(830f, at.y, 0.01f)
    }

    @Test
    fun clampsInsideTheViewportAtTheRightEdge() {
        val at = anchor(NormBox(0.95f, 0.2f, 1f, 0.4f))
        assertEquals(790f, at.x, 0.01f)
    }

    @Test
    fun anUnboundedMaskFallsBackToThePhotosLowerCentre() {
        val at = anchor(null)
        assertEquals(400f, at.x, 0.01f)
        // The lower-centre anchor is clamped to the viewport, never placed off-screen.
        assertEquals(930f, at.y, 0.01f)
    }

    @Test
    fun theZoomTransformMovesTheAnchorWithThePhoto() {
        val at = anchor(NormBox(0.2f, 0.2f, 0.4f, 0.4f), scale = 2f, offsetX = 100f)
        // The subject box doubles about the photo centre and then translates with the pan.
        assertEquals(100f, at.x, 0.01f)
        assertEquals(310f, at.y, 0.01f)
    }
}
