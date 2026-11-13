package app.luma.feature.viewer.transition

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The shared-element hole is one id, not a per-photo set. Opening hides the tapped photo; a close
 * after paging must replace it with the settled photo (so the tapped one comes back), a missing
 * target must clear it, and disposing the viewer must always leave every tile visible.
 */
class ViewerHoleTest {
    private class Target : ViewerReturnTarget {
        val holes = mutableListOf<Long?>()
        override fun boundsOf(mediaId: Long): Rect? = null
        override fun ensureVisible(mediaId: Long) = Unit
        override fun setHidden(mediaId: Long?) {
            holes += mediaId
        }
    }

    @Test
    fun openingHidesTheTappedPhoto() {
        val target = Target()
        val hole = ViewerHole(target)
        hole.show(7L)
        assertEquals(7L, hole.hiddenId)
        assertEquals(listOf(7L), target.holes)
    }

    @Test
    fun aCloseAfterPagingReplacesTheOpenedIdWithTheSettledOne() {
        val target = Target()
        val hole = ViewerHole(target)
        hole.show(7L) // opened
        hole.show(9L) // settled far away
        assertEquals(9L, hole.hiddenId)
        // The old id is no longer the hole: exactly one tile can be hidden.
        assertEquals(listOf(7L, 9L), target.holes)
    }

    @Test
    fun aMissingTargetClearsTheHole() {
        val target = Target()
        val hole = ViewerHole(target)
        hole.show(7L)
        hole.show(null) // fade fallback: no tile rect
        assertNull(hole.hiddenId)
        assertEquals(listOf(7L, null), target.holes)
    }

    @Test
    fun clearingOnLandingAndOnDisposeIsIdempotent() {
        val target = Target()
        val hole = ViewerHole(target)
        hole.show(7L)
        hole.clear() // onClosed
        assertNull(hole.hiddenId)
        hole.clear() // DisposableEffect on an entry that already closed: no second call
        assertEquals(listOf<Long?>(7L, null), target.holes)
    }

    @Test
    fun aViewerWithNoReturnTargetStillTracksItsOwnHole() {
        val hole = ViewerHole(target = null)
        hole.show(4L)
        assertEquals(4L, hole.hiddenId)
        hole.clear()
        assertNull(hole.hiddenId)
    }
}
