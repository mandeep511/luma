package app.luma.app.navigation

import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The viewer's continuity holder: swipes only record, and the grid is asked to move exactly once,
 * when the close animation starts. Which id actually becomes a scroll (present, gone, or the same
 * photo that was opened) is the pure rule in `:feature:all` (`ViewerReturnTest`).
 */
class ViewerReturnMemoryTest {
    @Test
    fun swipingRecordsTheSettledPhotoWithoutAskingTheGridToMove() {
        val requests = mutableListOf<Long>()
        val memory = ViewerReturnMemory(openedId = 1, onRequest = { requests += it })

        memory.onSettled(2)
        memory.onSettled(3)
        memory.onSettled(4)

        assertEquals(4L, memory.settledId)
        assertTrue("a swipe must never scroll the hidden grid", requests.isEmpty())
    }

    @Test
    fun closingAsksForTheLastSettledPhotoExactlyOnce() {
        val requests = mutableListOf<Long>()
        val memory = ViewerReturnMemory(openedId = 1, onRequest = { requests += it })
        memory.onSettled(2)
        memory.onSettled(9)

        memory.onClosing()
        // Predictive back, drag-to-dismiss and the pop all funnel into the same close: the second
        // call must not request a second scroll.
        memory.onClosing()

        assertEquals(listOf(9L), requests)
    }

    @Test
    fun aViewerThatNeverSettledAsksForNothing() {
        val requests = mutableListOf<Long>()
        val memory = ViewerReturnMemory(openedId = 7, onRequest = { requests += it })

        memory.onClosing()

        assertTrue(requests.isEmpty())
        assertNull(memory.settledId)
    }

    @Test
    fun twoStackedViewersKeepTheirOwnSettledPhoto() {
        val requests = mutableListOf<Long>()
        val first = ViewerReturnMemory(openedId = 1, onRequest = { requests += it })
        val second = ViewerReturnMemory(openedId = 2, onRequest = { requests += it })
        first.onSettled(11)
        second.onSettled(22)

        second.onClosing()
        first.onClosing()

        assertEquals(listOf(22L, 11L), requests)
    }

    @Test
    fun aSavedSettleSurvivesRestore() {
        val requests = mutableListOf<Long>()
        val saver = ViewerReturnMemory.saver(openedId = 1) { requests += it }
        val memory = ViewerReturnMemory(openedId = 1) { requests += it }
        memory.onSettled(5)

        val scope = SaverScope { true }
        val saved = with(scope) { saver.run { save(memory) } }
        val restored = requireNotNull(saver.restore(requireNotNull(saved)))
        restored.onClosing()

        assertEquals(listOf(5L), requests)
    }
}
