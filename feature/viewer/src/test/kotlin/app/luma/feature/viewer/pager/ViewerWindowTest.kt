package app.luma.feature.viewer.pager

import app.luma.core.model.MediaId
import app.luma.feature.viewer.fake.SampleMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerWindowTest {
    private fun items(range: LongRange) = range.map { SampleMedia.photo(it) }

    @Test
    fun prependAndAppendKeepOrderAndSkipDuplicates() {
        val w =
            ViewerWindow.single(SampleMedia.photo(10))
                .prepend(items(6L..10L), requested = 5)
                .append(items(11L..12L), requested = 4)
        assertEquals((6L..12L).toList(), w.items.map { it.id.value })
        assertTrue(w.moreBefore)
        assertFalse(w.moreAfter)
    }

    @Test
    fun needsMoreNearEdgesOnly() {
        val w = ViewerWindow.single(SampleMedia.photo(1)).append(items(2L..30L), 40)
        assertTrue(w.needsBefore(0))
        assertFalse(w.needsAfter(0))
        val mid = w.copy(moreAfter = true)
        assertFalse(mid.needsAfter(10))
        assertTrue(mid.needsAfter(mid.size - 2))
    }

    @Test
    fun trimKeepsCurrentInsideAndIsNoOpWhenSmall() {
        val small = ViewerWindow.single(SampleMedia.photo(1))
        assertSame(small, small.trimAround(0))
        val big =
            ViewerWindow(moreBefore = false, moreAfter = false)
                .append(items(1L..500L), requested = 500)
        val trimmed = big.trimAround(400)
        assertEquals(ViewerWindow.MAX_ITEMS, trimmed.size)
        assertTrue(trimmed.indexOf(MediaId(401)) >= 0)
        assertTrue(trimmed.moreBefore)
    }

    @Test
    fun removingCurrentMovesToOlderNeighbourThenNewer() {
        val w = ViewerWindow(moreBefore = false, moreAfter = false).append(items(1L..3L), 3)
        val (afterMiddle, next) = w.remove(MediaId(2))
        assertEquals(MediaId(3), next)
        assertEquals(listOf(1L, 3L), afterMiddle.items.map { it.id.value })
        val (afterLast, prev) = afterMiddle.remove(MediaId(3))
        assertEquals(MediaId(1), prev)
        val (empty, none) = afterLast.remove(MediaId(1))
        assertEquals(0, empty.size)
        assertNull(none)
    }

    @Test
    fun updateReplacesInPlace() {
        val w = ViewerWindow(moreBefore = false, moreAfter = false).append(items(1L..3L), 3)
        val renamed = SampleMedia.photo(2, name = "renamed.jpg")
        val u = w.update(renamed)
        assertEquals("renamed.jpg", u.items[1].displayName)
        assertSame(u, u.update(renamed))
    }
}
