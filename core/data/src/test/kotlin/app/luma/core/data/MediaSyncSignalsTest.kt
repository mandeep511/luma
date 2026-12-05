package app.luma.core.data

import app.luma.core.data.sync.mediaSyncSignals
import app.luma.core.media.MediaChange
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MediaSyncSignalsTest {
    @Test
    fun firstChangeIsImmediateAndContinuousChangesCannotStarveSync() = runTest {
        val changes = MutableSharedFlow<MediaChange>()
        val delivered = mutableListOf<Long>()
        val collector = backgroundScope.launch {
            changes.mediaSyncSignals().collect { delivered += testScheduler.currentTime }
        }
        runCurrent()
        changes.emit(MediaChange.Dirty("external_primary"))
        runCurrent()
        assertEquals(listOf(0L), delivered)
        repeat(10) {
            advanceTimeBy(100)
            changes.emit(MediaChange.Dirty("external_primary"))
            runCurrent()
        }
        assertEquals(listOf(0L, 250L, 500L, 750L, 1000L), delivered)
        collector.cancel()
    }

    @Test
    fun finalChangeInABurstIsDeliveredWithoutAnotherNotification() = runTest {
        val changes = MutableSharedFlow<MediaChange>()
        val delivered = mutableListOf<MediaChange>()
        backgroundScope.launch { changes.mediaSyncSignals().collect { delivered += it } }
        runCurrent()
        changes.emit(MediaChange.Dirty("first"))
        runCurrent()
        advanceTimeBy(40)
        changes.emit(MediaChange.Dirty("second"))
        advanceTimeBy(40)
        changes.emit(MediaChange.VolumesChanged)
        advanceTimeBy(170)
        runCurrent()
        assertEquals(listOf(MediaChange.Dirty("first"), MediaChange.VolumesChanged), delivered)
    }
}
