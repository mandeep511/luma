package app.luma.core.data

import app.luma.core.data.sync.AnalysisChangeQueue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AnalysisChangeQueueTest {
    @Test
    fun aPermanentlyFailingBatchDoesNotBlockNewerIds() = runTest {
        val queue = AnalysisChangeQueue()
        val delivered = ArrayList<List<Long>>()
        var failures = 0
        queue.offer(listOf(1))
        val collector = launch {
            queue.collect(onFailure = { failures++ }) { ids ->
                delivered += ids
                if (ids == listOf(1L)) {
                    if (delivered.size == 1) queue.offer(listOf(2))
                    error("runtime restarting")
                }
            }
        }
        runCurrent()
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(2, failures)
        assertEquals(listOf(listOf(1L), listOf(2L), listOf(1L)), delivered)
        collector.cancelAndJoin()
    }

    @Test
    fun aTransientFailureRetriesWithoutAnotherNotification() = runTest {
        val queue = AnalysisChangeQueue()
        queue.offer(listOf(7))
        val delivered = ArrayList<Long>()
        var attempts = 0
        val collector = launch {
            queue.collect(onFailure = {}) { ids ->
                if (++attempts == 1) error("runtime restarting")
                delivered += ids
            }
        }
        runCurrent()
        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(listOf(7L), delivered)
        collector.cancelAndJoin()
    }

    @Test
    fun repeatedSignalsCoalesceButAnEditDuringDeliveryIsRetained() = runTest {
        val queue = AnalysisChangeQueue()
        val release = CompletableDeferred<Unit>()
        val delivered = ArrayList<List<Long>>()
        queue.offer(listOf(1, 1))
        queue.offer(listOf(1))
        val collector = launch {
            queue.collect(onFailure = { throw it }) { ids ->
                delivered += ids
                if (delivered.size == 1) release.await()
            }
        }
        runCurrent()
        queue.offer(listOf(1))
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf(listOf(1L), listOf(1L)), delivered)
        collector.cancelAndJoin()
    }

    @Test
    fun cancellationPreservesTheUnacknowledgedIdsForTheNextCollector() = runTest {
        val queue = AnalysisChangeQueue()
        queue.offer(listOf(9))
        val first = launch {
            queue.collect(onFailure = { throw it }) { awaitCancellation() }
        }
        runCurrent()
        first.cancelAndJoin()
        val delivered = ArrayList<Long>()
        val next = launch {
            queue.collect(onFailure = { throw it }) { delivered += it }
        }
        runCurrent()
        assertEquals(listOf(9L), delivered)
        next.cancelAndJoin()
    }

    @Test
    fun blockedDeliveryTimesOutAndRecoversWithoutLosingOrDuplicatingTheBatch() = runTest {
        val queue = AnalysisChangeQueue()
        queue.offer((1L..600L).toList())
        val delivered = ArrayList<Long>()
        var attempts = 0
        val collector = launch {
            queue.collect(onFailure = {}) { ids ->
                attempts++
                assertTrue("delivery stays bounded", ids.size <= 256)
                if (attempts == 1) awaitCancellation()
                delivered += ids
            }
        }
        runCurrent()
        advanceTimeBy(31_001)
        runCurrent()
        assertEquals((1L..600L).toSet(), delivered.toSet())
        assertEquals(600, delivered.size)
        collector.cancelAndJoin()
    }
}
