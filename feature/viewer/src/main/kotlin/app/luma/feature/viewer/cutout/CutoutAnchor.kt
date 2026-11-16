package app.luma.feature.viewer.cutout

import androidx.compose.ui.geometry.Offset
import app.luma.core.model.NormBox

/**
 * Where the subject's action card goes. The card belongs to the thing being held, not to the bottom
 * edge of the screen: it sits just under the subject's own box, flips above it when the subject is
 * low, and clamps inside the viewport so a subject at the frame edge never pushes its actions
 * off-screen.
 *
 * Pure float geometry on purpose: the caller supplies the fit rect and the current zoom transform,
 * and the unit test can prove every edge without a device. All values are pixels.
 */
object CutoutAnchor {
    fun forSubject(
        fitLeft: Float,
        fitTop: Float,
        fitWidth: Float,
        fitHeight: Float,
        bbox: NormBox?,
        scale: Float,
        offsetX: Float,
        offsetY: Float,
        viewportWidth: Float,
        viewportHeight: Float,
        cardWidth: Float,
        cardHeight: Float,
        margin: Float,
        gap: Float,
    ): Offset {
        val maxX = (viewportWidth - margin - cardWidth).coerceAtLeast(margin)
        val maxY = (viewportHeight - margin - cardHeight).coerceAtLeast(margin)
        val safeScale = scale.coerceAtLeast(0.01f)
        val centreX = fitLeft + fitWidth / 2f + offsetX
        val centreY = fitTop + fitHeight / 2f + offsetY

        if (bbox == null) {
            // No box (a mask the producer could not bound): the photo's lower centre is the only
            // honest anchor left. It is still inside the photo, never a screen edge.
            val x = (centreX - cardWidth / 2f).coerceIn(margin, maxX)
            val below = centreY + fitHeight * safeScale / 2f + gap
            val y = below.coerceIn(margin, maxY)
            return Offset(x, y)
        }

        val left = centreX + (bbox.left - 0.5f) * fitWidth * safeScale
        val right = centreX + (bbox.right - 0.5f) * fitWidth * safeScale
        val top = centreY + (bbox.top - 0.5f) * fitHeight * safeScale
        val bottom = centreY + (bbox.bottom - 0.5f) * fitHeight * safeScale

        val below = bottom + gap
        val above = top - gap - cardHeight
        val y =
            if (below + cardHeight <= viewportHeight - margin) below
            else if (above >= margin) above else below
        val x = ((left + right) / 2f - cardWidth / 2f).coerceIn(margin, maxX)
        return Offset(x, y.coerceIn(margin, maxY))
    }
}
