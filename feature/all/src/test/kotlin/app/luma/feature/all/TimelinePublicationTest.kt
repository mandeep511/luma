package app.luma.feature.all

import app.luma.core.data.TimelineAnchor
import app.luma.core.data.TimelineBlock
import app.luma.core.data.TimelineRepository
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.MediaSort
import app.luma.core.model.TimelineItem
import app.luma.core.model.TimelineLayout
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelinePublicationTest {
    @Test
    fun aGestureStartingDuringTheReadDefersTheInsertUntilIdle() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val initial = TimelineLayout(MediaSort.Taken, intArrayOf(20_000), intArrayOf(2), 2)
        val inserted = TimelineLayout(MediaSort.Taken, intArrayOf(20_000), intArrayOf(3), 3)
        var gateReads = false
        var interacting = false
        val repository = object : TimelineRepository {
            override suspend fun layout(sort: MediaSort) = inserted
            override suspend fun ordinalOf(layout: TimelineLayout, anchor: TimelineAnchor) = 0
            override suspend fun anchorOf(id: MediaId, sort: MediaSort): TimelineAnchor? = null
            override suspend fun block(layout: TimelineLayout, start: Int, count: Int, previous: TimelineItem?): TimelineBlock {
                if (gateReads) { entered.complete(Unit); release.await() }
                return TimelineBlock(start, (start until minOf(start + count, layout.mediaCount)).map {
                    TimelineItem(MediaId(it + 1L), "content://fixture/$it", MediaKind.Image, 0, 1, 0, 3L - it, 20_000)
                }, consistent = true)
            }
        }
        val window = TimelineWindow(repository, backgroundScope)
        window.replace(initial, 0)
        gateReads = true
        val update = async { window.replace(inserted, 0, canPublish = { !interacting }) }
        entered.await()
        interacting = true
        release.complete(Unit)
        assertFalse(update.await())
        assertEquals(2, window.layout.mediaCount)
        interacting = false
        assertTrue(window.replace(inserted, 0, canPublish = { !interacting }))
        assertEquals(3, window.layout.mediaCount)
    }
}
