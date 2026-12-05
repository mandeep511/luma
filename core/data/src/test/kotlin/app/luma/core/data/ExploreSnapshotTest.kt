package app.luma.core.data

import app.luma.core.data.search.retainedExploreSnapshots
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExploreSnapshotTest {
    @Test
    fun slowFirstSnapshotCompletesWhileInvalidationsContinueAndConsumersShareTheWork() = runTest {
        val changes = MutableSharedFlow<Unit>(replay = 1)
        changes.emit(Unit)
        var refreshes = 0
        val snapshots =
            changes.retainedExploreSnapshots(
                backgroundScope,
                StandardTestDispatcher(testScheduler),
            ) {
                val pass = ++refreshes
                delay(2_500)
                pass
            }
        val spaces = mutableListOf<Int>()
        val addable = mutableListOf<Int>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            snapshots.collect { spaces += it }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            snapshots.collect { addable += it }
        }
        backgroundScope.launch {
            repeat(12) {
                delay(500)
                changes.emit(Unit)
            }
        }
        runCurrent()
        advanceTimeBy(2_500)
        runCurrent()
        assertEquals(listOf(1), spaces)
        assertEquals(spaces, addable)
        // Both projections plus many invalidations still produce only one trailing pass.
        assertEquals(2, refreshes)
        advanceTimeBy(2_500)
        runCurrent()
        assertEquals(listOf(1, 2), spaces)
        assertEquals(spaces, addable)
    }

    @Test
    fun shortAbsenceReplaysButAnIdleOwnerStopsAndExpiresItsSnapshot() = runTest {
        var starts = 0
        var stops = 0
        val changes = flow {
            starts++
            try {
                emit(Unit)
                awaitCancellation()
            } finally {
                stops++
            }
        }
        val snapshots =
            changes.retainedExploreSnapshots(
                backgroundScope,
                StandardTestDispatcher(testScheduler),
            ) {
                starts
            }
        val first =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                snapshots.collect()
            }
        runCurrent()
        assertEquals(listOf(1), snapshots.replayCache)
        first.cancel()
        runCurrent()
        advanceTimeBy(4_000)
        runCurrent()
        val returning = mutableListOf<Int>()
        val second =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                snapshots.collect { returning += it }
            }
        runCurrent()
        assertEquals(listOf(1), returning)
        assertEquals(1, starts)
        second.cancel()
        runCurrent()
        advanceTimeBy(5_001)
        runCurrent()
        assertEquals(1, stops)
        assertTrue(snapshots.replayCache.isEmpty())
        val fresh = mutableListOf<Int>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            snapshots.collect { fresh += it }
        }
        runCurrent()
        assertEquals(listOf(2), fresh)
    }
}
