package app.luma.core.imageloading

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lane order, reserved capacity, LIFO, coalescing and waiter-counted cancellation. */
class LaneSchedulerTest {
    /** Fake decode work: records start order and blocks until released. */
    private class Gates {
        val started = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        private val gates = HashMap<String, CompletableDeferred<Unit>>()

        suspend fun run(key: String): String {
            started += key
            val gate = gates.getOrPut(key) { CompletableDeferred() }
            try {
                gate.await()
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                cancelled += key
                throw e
            }
            return "bitmap:$key"
        }

        fun release(key: String) {
            gates.getOrPut(key) { CompletableDeferred() }.complete(Unit)
        }
    }

    private fun TestScope.scheduler(max: Int, gates: Gates): LaneScheduler<String, Unit, String> {
        val workScope =
            CoroutineScope(coroutineContext + Job() + StandardTestDispatcher(testScheduler))
        return LaneScheduler(workScope, max) { key, _ -> gates.run(key) }
    }

    @Test
    fun visibleWorkStartsBeforeQueuedPrefetchAndBulk() = runTest {
        val gates = Gates()
        val s = scheduler(max = 1, gates)
        backgroundScope.async { s.submit("running", Unit, LoadPriority.Prefetch) }
        runCurrent()
        backgroundScope.async { s.submit("bulk", Unit, LoadPriority.Bulk) }
        backgroundScope.async { s.submit("prefetch", Unit, LoadPriority.Prefetch) }
        backgroundScope.async { s.submit("visible", Unit, LoadPriority.Visible) }
        runCurrent()
        gates.release("running")
        runCurrent()
        assertEquals(listOf("running", "visible"), gates.started)
        gates.release("visible")
        runCurrent()
        gates.release("prefetch")
        runCurrent()
        assertEquals(listOf("running", "visible", "prefetch", "bulk"), gates.started)
    }

    @Test
    fun newestRequestWinsWithinALane() = runTest {
        val gates = Gates()
        val s = scheduler(max = 1, gates)
        backgroundScope.async { s.submit("busy", Unit, LoadPriority.Visible) }
        runCurrent()
        for (k in listOf("a", "b", "c")) backgroundScope.async {
            s.submit(k, Unit, LoadPriority.Visible)
        }
        runCurrent()
        for (k in listOf("busy", "c", "b", "a")) {
            gates.release(k)
            runCurrent()
        }
        assertEquals(listOf("busy", "c", "b", "a"), gates.started)
    }

    @Test
    fun speculativeWorkNeverTakesTheLastSlot() = runTest {
        val gates = Gates()
        val s = scheduler(max = 2, gates)
        backgroundScope.async { s.submit("p1", Unit, LoadPriority.Prefetch) }
        backgroundScope.async { s.submit("p2", Unit, LoadPriority.Prefetch) }
        runCurrent()
        assertEquals(listOf("p1"), gates.started)
        backgroundScope.async { s.submit("v", Unit, LoadPriority.Visible) }
        runCurrent()
        assertEquals(listOf("p1", "v"), gates.started) // the reserved slot, immediately
    }

    @Test
    fun duplicateRequestsShareOneExecution() = runTest {
        val gates = Gates()
        val s = scheduler(max = 2, gates)
        val a = backgroundScope.async { s.submit("k", Unit, LoadPriority.Visible) }
        val b = backgroundScope.async { s.submit("k", Unit, LoadPriority.Prefetch) }
        runCurrent()
        gates.release("k")
        runCurrent()
        assertEquals("bitmap:k", a.await())
        assertEquals("bitmap:k", b.await())
        assertEquals(listOf("k"), gates.started)
    }

    @Test
    fun cancellingTheOnlyWaiterOfQueuedWorkRemovesIt() = runTest {
        val gates = Gates()
        val s = scheduler(max = 1, gates)
        backgroundScope.async { s.submit("busy", Unit, LoadPriority.Visible) }
        runCurrent()
        val scrolledAway = backgroundScope.async { s.submit("gone", Unit, LoadPriority.Visible) }
        runCurrent()
        assertEquals(1, s.queuedCount(LoadPriority.Visible))
        scrolledAway.cancel()
        runCurrent()
        assertEquals(0, s.queuedCount(LoadPriority.Visible))
        gates.release("busy")
        runCurrent()
        assertFalse("gone" in gates.started)
    }

    @Test
    fun cancellingTheOnlyWaiterOfRunningWorkCancelsTheDecode() = runTest {
        val gates = Gates()
        val s = scheduler(max = 2, gates)
        val waiter = backgroundScope.async { s.submit("k", Unit, LoadPriority.Visible) }
        runCurrent()
        waiter.cancel()
        runCurrent()
        assertEquals(listOf("k"), gates.cancelled)
        assertEquals(0, s.runningCount())
    }

    @Test
    fun oneWaiterLeavingDoesNotCancelSharedWork() = runTest {
        val gates = Gates()
        val s = scheduler(max = 2, gates)
        val leaving = backgroundScope.async { s.submit("k", Unit, LoadPriority.Visible) }
        val staying = backgroundScope.async { s.submit("k", Unit, LoadPriority.Visible) }
        runCurrent()
        leaving.cancel()
        runCurrent()
        assertTrue(gates.cancelled.isEmpty())
        gates.release("k")
        runCurrent()
        assertEquals("bitmap:k", staying.await())
    }

    @Test
    fun aQueuedPrefetchIsPromotedWhenTheCellBecomesVisible() = runTest {
        val gates = Gates()
        val s = scheduler(max = 1, gates)
        backgroundScope.async { s.submit("busy", Unit, LoadPriority.Visible) }
        runCurrent()
        backgroundScope.async { s.submit("ahead", Unit, LoadPriority.Prefetch) }
        backgroundScope.async { s.submit("other", Unit, LoadPriority.Prefetch) }
        runCurrent()
        backgroundScope.async { s.submit("ahead", Unit, LoadPriority.Visible) }
        runCurrent()
        assertEquals(1, s.queuedCount(LoadPriority.Visible))
        gates.release("busy")
        runCurrent()
        assertEquals("ahead", gates.started.last())
    }

    @Test
    fun bulkWaitsWhileTheUserInteracts() = runTest {
        val gates = Gates()
        val s = scheduler(max = 4, gates)
        s.bulkPaused = true
        backgroundScope.async { s.submit("index", Unit, LoadPriority.Bulk) }
        runCurrent()
        assertTrue(gates.started.isEmpty())
        s.bulkPaused = false
        runCurrent()
        assertEquals(listOf("index"), gates.started)
    }

    @Test
    fun droppingQueuedPrefetchLeavesVisibleAndRunningWorkAlone() = runTest {
        val gates = Gates()
        val s = scheduler(max = 1, gates)
        val running = backgroundScope.async { s.submit("busy", Unit, LoadPriority.Prefetch) }
        runCurrent()
        val dropped = backgroundScope.async {
            runCatching { s.submit("p", Unit, LoadPriority.Prefetch) }
        }
        backgroundScope.async { s.submit("v", Unit, LoadPriority.Visible) }
        runCurrent()
        s.dropQueued(LoadPriority.Prefetch)
        runCurrent()
        assertTrue(dropped.await().exceptionOrNull() is WorkDroppedException)
        assertEquals(1, s.queuedCount(LoadPriority.Visible))
        gates.release("busy")
        runCurrent()
        assertEquals("bitmap:busy", running.await())
        assertEquals(listOf("busy", "v"), gates.started)
    }
}
