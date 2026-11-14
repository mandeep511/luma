package app.luma.feature.memories.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression for the stale cover overlay: a sourced cover may only exist while the open flight is
 * between the card and the plate. At rest it must be gone, not left at alpha 0 or p 0.
 */
class MemoryCoverFlightTest {

    @Test
    fun sourcedCoverLivesOnlyDuringTheFlight() {
        assertTrue(coverOverlayVisible(hasOrigin = true, flight = 0f))
        assertTrue(coverOverlayVisible(hasOrigin = true, flight = 0.42f))
        assertFalse(coverOverlayVisible(hasOrigin = true, flight = 0.999f))
        assertFalse(coverOverlayVisible(hasOrigin = true, flight = 1f))
        assertFalse(coverOverlayVisible(hasOrigin = true, flight = 1.2f))
    }

    @Test
    fun noSourceBoundsNeverShowsACoverLayer() {
        assertFalse(coverOverlayVisible(hasOrigin = false, flight = 0f))
        assertFalse(coverOverlayVisible(hasOrigin = false, flight = 0.5f))
        assertFalse(coverOverlayVisible(hasOrigin = false, flight = 1f))
    }

    @Test
    fun restoredCompositionDoesNotReplayStaleOriginBounds() {
        val origin = floatArrayOf(0f, 0f, 120f, 160f)
        assertTrue(flightOriginFor(origin, hasFlown = false) === origin)
        assertNull(flightOriginFor(origin, hasFlown = true))
        assertNull(flightOriginFor(null, hasFlown = false))
    }
}
