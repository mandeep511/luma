package app.luma.core.data.ml

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class OptimisticIndexingCommandsTest {
    @Test
    fun pauseChangesBeforeAcknowledgementAndFailureRollsBack() = runTest {
        val commands = OptimisticIndexingCommands(backgroundScope)
        val reply = CompletableDeferred<Boolean>()
        val pause = async { commands.request(true) { reply.await() } }
        runCurrent()
        assertEquals(true, commands.paused.value)
        assertFalse(pause.isCompleted)
        reply.complete(false)
        runCurrent()
        assertFalse(pause.await())
        assertNull(commands.paused.value)
    }

    @Test
    fun rapidResumeWinsAndOldFailureCannotRollItBack() = runTest {
        val commands = OptimisticIndexingCommands(backgroundScope)
        val reply = CompletableDeferred<Boolean>()
        val pause = async { commands.request(true) { reply.await() } }
        runCurrent()
        val resume = async { commands.request(false) { true } }
        runCurrent()
        assertEquals(false, commands.paused.value)
        reply.complete(false)
        runCurrent()
        assertFalse(pause.await())
        assertTrue(resume.await())
        assertEquals(false, commands.paused.value)
        advanceTimeBy(1_001)
        runCurrent()
        assertNull(commands.paused.value)
    }

    @Test
    fun unavailableRuntimeTimesOutAndRestoresObservedState() = runTest {
        val commands = OptimisticIndexingCommands(backgroundScope)
        val request = async { commands.request(false) { CompletableDeferred<Boolean>().await() } }
        runCurrent()
        assertEquals(false, commands.paused.value)
        advanceTimeBy(5_001)
        runCurrent()
        assertFalse(request.await())
        assertNull(commands.paused.value)
    }
}
