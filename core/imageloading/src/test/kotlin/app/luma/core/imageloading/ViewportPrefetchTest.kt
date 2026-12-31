package app.luma.core.imageloading

import app.luma.core.model.MediaId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportPrefetchTest {
    private class Pipeline : ThumbnailPipeline {
        val batches = mutableListOf<List<ThumbnailRequest>>()
        var cancellations = 0
        override fun peek(key: ThumbnailKey, widthPx: Int, heightPx: Int) = null
        override suspend fun load(request: ThumbnailRequest): ThumbnailResult = error("not a decode owner")
        override fun prefetch(requests: List<ThumbnailRequest>): PrefetchHandle {
            batches += requests
            return PrefetchHandle { cancellations++ }
        }
        override fun reprioritize(key: ThumbnailKey, widthPx: Int, heightPx: Int, priority: LoadPriority) = Unit
        override fun setInteracting(active: Boolean) = Unit
        override fun onTrimMemory(level: Int) = Unit
        override fun purgeSecure() = Unit
        fun indices() = batches.last().map { it.key.mediaId.value.toInt() }
    }

    private fun request(index: Int) = ThumbnailRequest(
        ThumbnailKey(MediaId(index.toLong()), 1, 0), "photo:$index", 64, 64, LoadPriority.Prefetch,
    )

    @Test
    fun speedExpandsTheWindowUntilReversalOrPause() {
        val plan = ScrollPrediction(3)
        assertEquals(6, plan.sample(0, true, 0))
        val medium = plan.sample(3, true, 100_000_000)
        assertTrue(medium > 6)
        val fast = plan.sample(9, true, 150_000_000)
        assertTrue(fast > medium)
        assertEquals(listOf(0, 1, 2), (0..2).map(plan::offset))
        assertTrue(plan.offset(3) > 3)
        assertEquals(6, plan.sample(6, false, 180_000_000))
        assertEquals(6, plan.sample(3, false, 900_000_000))
    }

    @Test
    fun predictedRowsNeverDuplicateOrExceedBudget() {
        for (columns in 1..40) {
            val plan = ScrollPrediction(columns)
            plan.sample(0, true, 0)
            val count = plan.sample(columns, true, 18_000_000)
            assertTrue(count <= 32)
            assertEquals((0 until count).toList(), (0 until count).map(plan::offset).sorted())
        }
    }

    @Test
    fun reversingOnlyTheLeadingEdgeSwitchesTheWarmRows() {
        val pipeline = Pipeline()
        val prefetch = ViewportPrefetch(pipeline, 2, ::request)
        prefetch.update(10, 19, 50)
        prefetch.update(8, 19, 50)
        assertEquals(listOf(7, 6, 5, 4), pipeline.indices())
        prefetch.cancel()
    }

    @Test
    fun forwardAndReverseWarmTheNearestTwoRowsFirst() {
        val pipeline = Pipeline()
        val prefetch = ViewportPrefetch(pipeline, 3, ::request)
        prefetch.update(20, 28, 100)
        assertEquals((29..34).toList(), pipeline.indices())
        prefetch.update(15, 23, 100)
        assertEquals((14 downTo 9).toList(), pipeline.indices())
        assertEquals(1, pipeline.cancellations)
    }

    @Test
    fun unchangedViewportDoesNotRestartWorkAndDisposeCancelsIt() {
        val pipeline = Pipeline()
        val prefetch = ViewportPrefetch(pipeline, 3, ::request)
        prefetch.update(0, 8, 100)
        repeat(20) { prefetch.update(0, 8, 100) }
        assertEquals(1, pipeline.batches.size)
        assertEquals(0, pipeline.cancellations)
        prefetch.cancel()
        prefetch.cancel()
        assertEquals(1, pipeline.cancellations)
    }

    @Test
    fun emptyOrEndViewportCancelsTheOldBatchEvenWithoutAReplacement() {
        val pipeline = Pipeline()
        val prefetch = ViewportPrefetch(pipeline, 3, ::request)
        prefetch.update(0, 8, 100)
        prefetch.update(94, 99, 100)
        assertEquals(1, pipeline.cancellations)
        assertEquals(1, pipeline.batches.size)
        prefetch.cancel()
        prefetch.update(0, 8, 100)
        prefetch.update(-1, -1, 0)
        assertEquals(2, pipeline.cancellations)
        assertEquals(2, pipeline.batches.size)
    }

    @Test
    fun aShrunkEmptyDatasetDoesNotCarryReverseDirectionIntoItsReplacement() {
        val pipeline = Pipeline()
        val prefetch = ViewportPrefetch(pipeline, 3, ::request)
        prefetch.update(70, 78, 100)
        prefetch.update(70, 78, 0)
        prefetch.update(0, 8, 100)
        assertEquals((9..14).toList(), pipeline.indices())
        assertEquals(1, pipeline.cancellations)
    }

    @Test
    fun wideLayoutsNeverInspectOrScheduleMoreThan32Entries() {
        val pipeline = Pipeline()
        var inspected = 0
        val prefetch = ViewportPrefetch(pipeline, 100) { inspected++; request(it) }
        prefetch.update(0, 299, 10_000)
        assertEquals(32, inspected)
        assertEquals((300..331).toList(), pipeline.indices())
    }

    @Test
    fun headersAndUnresolvedMetadataAreSkippedWithoutAnyExtraLookup() {
        val pipeline = Pipeline()
        val inspected = mutableListOf<Int>()
        val prefetch = ViewportPrefetch(pipeline, 3) { index ->
            inspected += index
            if (index < 2 || index % 2 != 0) null else request(index - 2)
        }
        prefetch.update(0, 0, 10)
        assertEquals((1..6).toList(), inspected)
        assertEquals(listOf(0, 2, 4), pipeline.indices())
        assertTrue(pipeline.batches.single().all { it.priority == LoadPriority.Prefetch })
    }
}
