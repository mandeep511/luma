package app.luma.feature.all

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The "Recently deleted" row shows a count only when the trash repository reports items. An empty
 * (or not-yet-loaded) trash must never render a fabricated badge.
 */
class RecentlyDeletedBadgeTest {
    @Test
    fun nothingWaitingMeansNoBadge() {
        assertNull(recentlyDeletedBadgeCount(0))
        assertNull(recentlyDeletedBadgeCount(-1))
    }

    @Test
    fun aRealCountIsShownUnchanged() {
        assertEquals(1, recentlyDeletedBadgeCount(1))
        assertEquals(3_000, recentlyDeletedBadgeCount(3_000))
    }
}
