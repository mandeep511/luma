package app.luma.feature.all

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The flight's "never aim at a sliver" rule: a tile the user can see most of is a legitimate
 * origin/destination even when the viewport clips an edge; a sliver is not.
 */
class TileOnScreenTest {
    private val cell = 340
    private val vw = 1080
    private val vh = 2000

    @Test
    fun aFullyVisibleTileIsOnScreen() {
        assertTrue(tileIsOnScreen(40, 600, cell, cell, vw, vh))
    }

    @Test
    fun aTileClippedByAnEdgeButMostlyVisibleIsOnScreen() {
        // Half off the bottom edge is still exactly half visible.
        assertTrue(tileIsOnScreen(40, vh - cell / 2, cell, cell, vw, vh))
        // A three-quarter-visible tile is a normal mid-scroll tap.
        assertTrue(tileIsOnScreen(40, vh - cell * 3 / 4, cell, cell, vw, vh))
        // Similarly for a left-edge clip.
        assertTrue(tileIsOnScreen(-cell / 4, 600, cell, cell, vw, vh))
    }

    @Test
    fun aSliverIsNotAValidTarget() {
        // Less than half the area: the user did not aim at this tile.
        assertFalse(tileIsOnScreen(40, vh - cell / 4, cell, cell, vw, vh))
        assertFalse(tileIsOnScreen(-cell * 3 / 4, 600, cell, cell, vw, vh))
        // Entirely outside.
        assertFalse(tileIsOnScreen(40, vh + 10, cell, cell, vw, vh))
        assertFalse(tileIsOnScreen(-cell - 10, 600, cell, cell, vw, vh))
    }

    @Test
    fun aDegenerateTileIsNeverOnScreen() {
        assertFalse(tileIsOnScreen(0, 0, 0, cell, vw, vh))
        assertFalse(tileIsOnScreen(0, 0, cell, 0, vw, vh))
    }
}
