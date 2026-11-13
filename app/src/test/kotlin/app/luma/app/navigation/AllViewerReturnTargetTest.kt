package app.luma.app.navigation

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Rect
import app.luma.feature.all.AllFirstGrid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The All grid as the viewer's shared-element target: honest rects (null when the tile is not laid
 * out), forwarded follow/hole commands, and nothing at all when no grid is composed.
 */
class AllViewerReturnTargetTest {
    private class FakeGrid(
        var rect: Rect? = Rect(10f, 20f, 110f, 120f),
        var rest: Boolean = false,
    ) : AllFirstGrid {
        val followed = mutableListOf<Long>()
        var hole: Long? = null

        override fun bounds(position: Int): Rect? = rect

        override fun boundsOf(mediaId: Long): Rect? = rect

        override fun isAtRest(mediaId: Long): Boolean = rest

        override fun ensureVisible(mediaId: Long) {
            followed += mediaId
        }

        override fun setHidden(mediaId: Long?) {
            hole = mediaId
        }

        override fun isHidden(mediaId: Long): Boolean = hole == mediaId

        override fun thumbnail(position: Int): Bitmap? = null

        override val ready: StateFlow<Int> = MutableStateFlow(0)
        override val scrolling: Boolean = false
        override val visiblePhotos: Int = 0
        override val lastTouchAtMs: Long? = null
        override val viewportCompletedAtMs: Long? = null
    }

    @Test
    fun theTargetIsTheTileRectTheGridReports() {
        val grid = FakeGrid()
        val target = AllViewerReturnTarget { grid }
        assertEquals(Rect(10f, 20f, 110f, 120f), target.boundsOf(42))
    }

    @Test
    fun noLaidOutTileIsAnHonestNullSoTheViewerFades() {
        val grid = FakeGrid(rect = null)
        val target = AllViewerReturnTarget { grid }
        assertNull(target.boundsOf(42))
    }

    @Test
    fun aMissingGridAnswersNullForEveryRequest() {
        val target = AllViewerReturnTarget { null }
        assertNull(target.boundsOf(42))
        // A viewer opened over a folder (or with All not composed) must never crash or guess.
        target.ensureVisible(42)
        target.setHidden(42)
        target.setHidden(null)
    }

    @Test
    fun theRestingAnswerIsForwardedToTheGrid() {
        val grid = FakeGrid(rest = true)
        val target = AllViewerReturnTarget { grid }
        assertTrue(target.isAtRest(42))
        grid.rest = false
        assertFalse(target.isAtRest(42))
        assertFalse("no grid is never at rest", AllViewerReturnTarget { null }.isAtRest(42))
    }

    @Test
    fun followAndHoleAreForwardedToTheGrid() {
        val grid = FakeGrid()
        val target = AllViewerReturnTarget { grid }
        target.ensureVisible(7)
        target.setHidden(7)
        assertEquals(listOf(7L), grid.followed)
        assertEquals(7L, grid.hole)
        assertTrue(grid.isHidden(7))
        target.setHidden(null)
        assertNull(grid.hole)
    }

    @Test
    fun theGridIsResolvedAtCallTimeNotConstruction() {
        // `:app` keeps the handle in a state that is set when All composes and cleared when it
        // leaves; the target must see the current one.
        var grid: AllFirstGrid? = null
        val target = AllViewerReturnTarget { grid }
        assertNull(target.boundsOf(1))
        grid = FakeGrid()
        assertEquals(Rect(10f, 20f, 110f, 120f), target.boundsOf(1))
    }
}
