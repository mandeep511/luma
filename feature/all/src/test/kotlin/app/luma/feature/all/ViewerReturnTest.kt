package app.luma.feature.all

import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The viewer's return rule: the grid follows the photo the user last settled on, never a swipe
 * (the scroll itself happens once, at close) and never index 0 when that photo is gone.
 */
class ViewerReturnTest {
    @Test
    fun theSettledPhotoIsTheOneTheGridMustReveal() {
        assertEquals(42, viewerReturnOrdinal(openedId = 1, settledId = 5, ordinal = 42))
    }

    @Test
    fun aSettledPhotoThatLeftTheCatalogLeavesTheGridWhereItIs() {
        // Deleted or trashed elsewhere: no ordinal, and no jump to the top of the timeline.
        assertNull(viewerReturnOrdinal(openedId = 1, settledId = 5, ordinal = null))
    }

    @Test
    fun thePhotoTheViewerOpenedAtNeedsNoScroll() {
        // Swiped away and back: the grid never moved, so it is already right.
        assertNull(viewerReturnOrdinal(openedId = 5, settledId = 5, ordinal = 42))
    }

    @Test
    fun aViewerThatNeverSettledAsksForNothing() {
        assertNull(viewerReturnOrdinal(openedId = 1, settledId = null, ordinal = null))
    }

    @Test
    fun anExplicitShowInAllMovesEvenToThePhotoTheViewerOpenedAt() {
        // Details > Show in All can be reached from a folder, person or search viewer: the All grid
        // may not have been underneath, so "already at the opened photo" is not a safe assumption.
        assertEquals(
            42,
            viewerReturnOrdinal(openedId = 5, settledId = 5, ordinal = 42, revealAlways = true),
        )
    }

    @Test
    fun anExplicitShowInAllStillNeverJumpsWhenThePhotoHasNoOrdinal() {
        assertNull(
            viewerReturnOrdinal(openedId = 5, settledId = 5, ordinal = null, revealAlways = true),
        )
    }

    @Test
    fun theReturnRestLandsBelowTheStatusBarWithARevealMargin() {
        // 56px status bar, 12px reveal margin: the row's top is 68px below the viewport top.
        assertEquals(-68, viewerReturnScrollOffset(statusBarPx = 56, revealMarginPx = 12))
        // A zero/negative measurement can never pull the grid upward.
        assertEquals(0, viewerReturnScrollOffset(statusBarPx = 0, revealMarginPx = 0))
        assertEquals(-12, viewerReturnScrollOffset(statusBarPx = -8, revealMarginPx = 12))
    }

    @Test
    fun theRevealMarginIsOneGutterSoThePreviousRowStaysBehindTheBar() {
        // A row's bottom is one gutter above the next row's top. With margin == gutter, the row
        // above the settled photo ends exactly at the status-bar edge; a larger margin leaks a
        // clipped sliver of it below the bar (the reported "row at the very top").
        val statusBar = 173
        val gutter = 11
        val targetTop = statusBar + gutter
        val previousRowBottom = targetTop - gutter
        assertEquals(statusBar, previousRowBottom)
        assertEquals(-184, viewerReturnScrollOffset(statusBar, gutter))
    }

    @Test
    fun theOrdinalMapsThroughTheLayoutToTheGridIndex() {
        // Two days of media: [title][header d0][d0 items][header d1][d1 items].
        val layout =
            TimelineLayout(
                sort = MediaSort.Taken,
                days = intArrayOf(20_000, 19_996),
                counts = intArrayOf(2, 3),
                snapshotSeq = 7,
            )
        // Ordinal 2 is the first photo of the older day, at grid index 5.
        assertEquals(5, AllViewModel.FIRST_TIMELINE_INDEX + layout.itemIndexOfOrdinal(2))
        // Ordinal 0 is the first photo overall, right after its header.
        assertEquals(2, AllViewModel.FIRST_TIMELINE_INDEX + layout.itemIndexOfOrdinal(0))
    }
}
