package app.luma.feature.viewer.pager

import app.luma.core.model.MediaId
import app.luma.feature.viewer.fake.SampleMedia
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for "a different photo opens" and "share sends the first photo".
 *
 * The window starts as the opened item and grows in front of it, which moves the anchor's index
 * without moving the pager. A page number is therefore not an identity; the anchor is the media id,
 * and only a page the user settled on may replace it.
 */
class ViewerPagerAnchorTest {
    private val library = (1L..100L).map { SampleMedia.photo(it) }

    private fun windowOf(vararg ids: Long) =
        ViewerWindow(items = ids.map { library[(it - 1).toInt()] }.toImmutableList())

    @Test
    fun prependingNewerItemsMovesTheAnchorToItsNewPage() {
        val single = windowOf(50)
        assertNull(ViewerPagerAnchor.pageFor(single, MediaId(50), 0))

        val grown = windowOf(26, 27, 28, 49, 50, 51)
        // Page 0 is now photo 26; the anchor must move to page 4 before anything is adopted.
        assertEquals(4, ViewerPagerAnchor.pageFor(grown, MediaId(50), 0))
    }

    @Test
    fun whenTheAnchorIsAlreadyUnderThePagerNothingMoves() {
        val window = windowOf(48, 49, 50, 51)
        assertNull(ViewerPagerAnchor.pageFor(window, MediaId(50), 2))
    }

    @Test
    fun theFirstObservationIsNeverAnAdoption() {
        // The collector's initial value is the page the viewer opened on. A prepend can land
        // between composition and that first emission, which is exactly the wrong-photo race.
        assertFalse(
            ViewerPagerAnchor.mayAdopt(
                settledPage = 0,
                anchoredPage = 4,
                reanchoring = false,
                firstObservation = true,
            )
        )
    }

    @Test
    fun ourOwnReanchorIsNeverAnAdoption() {
        assertFalse(
            ViewerPagerAnchor.mayAdopt(
                settledPage = 4,
                anchoredPage = 0,
                reanchoring = true,
                firstObservation = false,
            )
        )
    }

    @Test
    fun aPageTheUserSettledOnBecomesTheAnchor() {
        assertTrue(
            ViewerPagerAnchor.mayAdopt(
                settledPage = 5,
                anchoredPage = 4,
                reanchoring = false,
                firstObservation = false,
            )
        )
    }

    @Test
    fun settlingOnTheSamePageChangesNothing() {
        assertFalse(
            ViewerPagerAnchor.mayAdopt(
                settledPage = 4,
                anchoredPage = 4,
                reanchoring = false,
                firstObservation = false,
            )
        )
    }

    @Test
    fun aDragOwnsThePageUntilItSettles() {
        // The collector ignores every frame while the finger is down: no anchor change, and (since
        // the grid work hangs off adoption) no follow, hide or scroll during a swipe. The settle at
        // the end is the only report.
        assertFalse(ViewerPagerAnchor.mayFollow(scrolling = true))
        assertTrue(ViewerPagerAnchor.mayFollow(scrolling = false))
    }

    @Test
    fun aVanishedAnchorIsReplacedByWhatNowSitsUnderThePager() {
        val window = windowOf(49, 51, 52)
        // Photo 50 was at page 1 and was deleted; page 1 now holds 51, the older neighbour.
        assertEquals(MediaId(51), ViewerPagerAnchor.replacement(window, 1)?.id)
        // Out-of-range pages clamp instead of crashing.
        assertEquals(MediaId(52), ViewerPagerAnchor.replacement(window, 99)?.id)
        assertNull(ViewerPagerAnchor.replacement(ViewerWindow(), 0))
    }

    @Test
    fun theShareTargetFollowsTheSettledPage() {
        // Open 50, prepend 24 newer (its index becomes 24), swipe once to the right (page 25).
        val grown = windowOf(*(26L..51L).toList().toLongArray())
        val anchored = ViewerPagerAnchor.pageFor(grown, MediaId(50), 0)!!
        assertEquals(24, anchored)
        val settled = anchored + 1
        assertTrue(
            ViewerPagerAnchor.mayAdopt(
                settledPage = settled,
                anchoredPage = anchored,
                reanchoring = false,
                firstObservation = false,
            )
        )
        // The item the share/edit actions resolve is the one on the settled page, not page 0.
        assertEquals(MediaId(51), grown.items[settled].id)
    }
}
