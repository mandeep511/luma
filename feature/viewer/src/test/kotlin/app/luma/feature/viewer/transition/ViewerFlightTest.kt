package app.luma.feature.viewer.transition

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The grid work a viewer asks for: a hole only for a real flight, one follow per settled page,
 * nothing after the close began, and no selection special case.
 */
class ViewerFlightTest {
    private val tile = Rect(100f, 200f, 400f, 500f)

    @Test
    fun openingOnALaidOutTileHidesItForTheFlight() {
        val flight = ViewerFlight()
        assertEquals(7L, flight.onOpen(7, tile))
    }

    @Test
    fun openingWithoutATileHidesNothing() {
        // The viewer fades in place; hiding the tile would leave a hole where the photo should be.
        val flight = ViewerFlight()
        assertNull(flight.onOpen(7, null))
    }

    @Test
    fun reducedMotionHidesNothingBecauseThereIsNoFlight() {
        val flight = ViewerFlight(reducedMotion = true)
        assertNull(flight.onOpen(7, tile))
        assertNull(flight.onClose(7, tile))
    }

    @Test
    fun eachSettledPageIsFollowedOnce() {
        val flight = ViewerFlight()
        flight.onOpen(1, tile)

        assertEquals(2L, flight.onSettle(2))
        // The same settled page reported again (a window change, a recomposition) moves nothing.
        assertNull(flight.onSettle(2))
        assertEquals(3L, flight.onSettle(3))
    }

    @Test
    fun nothingIsFollowedAfterTheCloseBegan() {
        val flight = ViewerFlight()
        flight.onOpen(1, tile)
        flight.onClose(1, tile)

        // A settle that races the close must not move the grid out from under the landing.
        assertNull(flight.onSettle(2))
    }

    @Test
    fun aCloseWithATileHidesThatTileAndOneWithoutHidesNothing() {
        val flight = ViewerFlight()
        flight.onOpen(1, tile)
        assertEquals(5L, flight.onClose(5, tile))

        // The photo left the catalog: no rect, so the fade must not leave a hole.
        assertNull(flight.onClose(5, null))
    }

    @Test
    fun aReopenedViewerStartsWithACleanFlight() {
        val flight = ViewerFlight()
        flight.onOpen(1, tile)
        flight.onSettle(2)
        flight.onClose(2, tile)

        // Reuse (a restored entry, a preview) must not inherit "closing" or the last follow.
        assertEquals(9L, flight.onOpen(9, tile))
        assertEquals(10L, flight.onSettle(10))
    }

    @Test
    fun selectionContextAsksForTheSameTile() {
        // Opened by tapping a tile, and opened from the selection bar's Open action: the same
        // photo,
        // the same tile, the same flight. The rule has no selection branch on purpose - Back from a
        // selection viewer must land on the photo's tile with the mode still on.
        val tapped = ViewerFlight()
        val fromBar = ViewerFlight()
        assertEquals(tapped.onOpen(4, tile), fromBar.onOpen(4, tile))
        assertEquals(tapped.onSettle(5), fromBar.onSettle(5))
        assertEquals(tapped.onClose(5, tile), fromBar.onClose(5, tile))
    }

    @Test
    fun aFlightStartsWhereTheTileIsNowNotWhereTheTapSawIt() {
        // The grid published a staged insert on the release, so the tile moved by one row between
        // the capture and the first flight frame. Growing from the capture would jump.
        val captured = Rect(100f, 200f, 400f, 500f)
        val live = Rect(100f, 560f, 400f, 860f)
        assertEquals(live, openingOrigin(live, captured))
    }

    @Test
    fun aTileThatLeftTheLaidOutWindowStillFliesFromTheCapture() {
        // Scrolled out from under the flight: no live rect, and the capture is the only geometry.
        assertEquals(tile, openingOrigin(live = null, captured = tile))
    }

    @Test
    fun aFlightWithNoRectAtAllFades() {
        assertNull(openingOrigin(live = null, captured = null))
    }
}
