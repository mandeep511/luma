package app.luma.core.data.indexing

import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IndexingUpdatesTest {
    @Test
    fun phaseChangesAreImmediateWhileCountersRemainThrottled() = runTest {
        val source = MutableSharedFlow<IndexingStatus>(extraBufferCapacity = 10)
        val seen = mutableListOf<IndexingStatus>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            source.indexingUpdates { testScheduler.currentTime }.collect { seen += it }
        }
        source.emit(IndexingStatus.Idle.copy(phase = IndexingPhase.Running))
        runCurrent()
        advanceTimeBy(5)
        source.emit(IndexingStatus.Idle.copy(phase = IndexingPhase.Paused))
        runCurrent()
        assertEquals(IndexingPhase.Paused, seen.last().phase)
        source.emit(IndexingStatus.Idle.copy(phase = IndexingPhase.Paused, searchable = 1))
        runCurrent()
        assertEquals(0, seen.last().searchable)
        advanceTimeBy(250)
        runCurrent()
        assertEquals(1, seen.last().searchable)
    }
}
