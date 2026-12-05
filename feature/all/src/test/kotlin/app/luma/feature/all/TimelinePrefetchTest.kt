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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TimelinePrefetchTest {
    @Test
    fun thumbnailWarmupWaitsForItsMetadataWithoutBlockingTheVisibleWindow() = runTest {
        val ready = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val shape = TimelineLayout(MediaSort.Taken, intArrayOf(20_000), intArrayOf(1024), 1024)
        val repository = object : TimelineRepository {
            override suspend fun layout(sort: MediaSort) = shape
            override suspend fun ordinalOf(layout: TimelineLayout, anchor: TimelineAnchor) =
                (anchor.mediaId - 1).toInt()
            override suspend fun anchorOf(id: MediaId, sort: MediaSort): TimelineAnchor? = null
            override suspend fun block(
                layout: TimelineLayout,
                start: Int,
                count: Int,
                previous: TimelineItem?,
            ): TimelineBlock {
                if (start >= 512) {
                    entered.complete(Unit)
                    ready.await()
                }
                return TimelineBlock(start, (start until minOf(start + count, 1024)).map { i ->
                    TimelineItem(MediaId(i + 1L), "content://fixture/$i", MediaKind.Image,
                        0, 1, 0, 1024L - i, 20_000)
                }, consistent = true)
            }
        }
        val window = TimelineWindow(repository, backgroundScope)
        window.replace(shape, 0)
        val prefetch = async { window.awaitLoaded(512, 530) }
        runCurrent()
        entered.await()
        assertFalse(prefetch.isCompleted)
        assertNull(window.peek(512))
        assertEquals(MediaId(1), window.peek(0)?.id)
        ready.complete(Unit)
        runCurrent()
        prefetch.await()
        assertEquals(MediaId(513), window.peek(512)?.id)
    }
}
