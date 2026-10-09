package app.luma.feature.viewer.transition

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhotoSnapshotTest {
    private val fit = Rect(0f, 480f, 1080f, 1920f) // 3:4 photo fitted on a 1080 x 2400 screen
    private val tile = Rect(100f, 300f, 400f, 600f) // 300px square grid tile

    private fun screen(s: PhotoSnapshot, lx: Float, ly: Float) =
        (fit.left + s.tx + lx * s.scale) to (fit.top + s.ty + ly * s.scale)

    @Test
    fun tileSnapshotClipsExactlyToTheTile() {
        val s = PhotoSnapshot().apply { setTile(fit, tile, 10f) }
        val (l, t) = screen(s, s.clipL, s.clipT)
        val (r, b) = screen(s, s.clipR, s.clipB)
        assertEquals(tile.left, l, 0.01f)
        assertEquals(tile.top, t, 0.01f)
        assertEquals(tile.right, r, 0.01f)
        assertEquals(tile.bottom, b, 0.01f)
        // Centre crop: the image covers the tile (width matches, height overflows).
        assertEquals(300f / 1080f, s.scale, 0.0001f)
        assertEquals(10f / s.scale, s.corner, 0.001f)
    }

    @Test
    fun lerpEndsAtFitIdentity() {
        val a = PhotoSnapshot().apply { setTile(fit, tile, 10f) }
        val b = PhotoSnapshot().apply { setFit(fit) }
        val out = PhotoSnapshot().apply { lerp(a, b, 1f) }
        assertEquals(1f, out.scale, 0f)
        assertEquals(0f, out.tx, 0f)
        assertEquals(1080f, out.clipR, 0f)
        assertEquals(0f, out.corner, 0f)
    }

    @Test
    fun heldDragScalesAboutTheGrabPoint() {
        val s = PhotoSnapshot()
        s.setHeld(fit, 1080f, 2400f, 1f, 0f, 0f, 0.8f, 540f, 1200f, 0f, 100f)
        // The local point under the grab point (screen 540, 1200 = local 540, 720) follows it.
        val (x, y) = screen(s, 540f, 720f)
        assertEquals(540f, x, 0.01f)
        assertEquals(1300f, y, 0.01f)
        assertEquals(0.8f, s.scale, 0f)
    }

    @Test
    fun dismissCommitUsesProjection() {
        val d = 2.625f
        assertTrue(DismissMath.shouldDismiss(130f * d, 0f, d))
        assertFalse(DismissMath.shouldDismiss(60f * d, 0f, d))
        // A short flick (20dp at 700dp/s, projected 146dp) commits.
        assertTrue(DismissMath.shouldDismiss(20f * d, 700f * d, d))
        assertFalse(DismissMath.shouldDismiss(40f * d, -2000f * d, d))
    }

    @Test
    fun dragScaleAndCanvasFollowTheSpec() {
        assertEquals(1f, DismissMath.dragScale(0f, 1f), 0f)
        assertEquals(0.85f, DismissMath.dragScale(300f, 1f), 0.0001f)
        assertEquals(0.7f, DismissMath.dragScale(2000f, 1f), 0.0001f)
        assertEquals(1f - 0.92f * 0.5f, DismissMath.canvasAlpha(130f, 1f), 0.0001f)
    }

    @Test
    fun progressVelocityPointsHome() {
        // Toward the tile (straight down) at 1000px/s over a 500px path: -2 progress/s.
        assertEquals(-2f, DismissMath.progressVelocity(0f, 1000f, 0f, 500f), 0.0001f)
        assertEquals(-10f, DismissMath.progressVelocity(0f, 99999f, 0f, 500f), 0f)
        assertEquals(0f, DismissMath.progressVelocity(0f, 1000f, 0f, 0f), 0f)
    }
}
