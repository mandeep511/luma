package app.luma.core.ml.work

import app.luma.core.ml.api.BulkPhase
import app.luma.core.ml.api.RuntimeState
import app.luma.core.model.WaitReason
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the regression that silently stopped background indexing: a freshly connected runtime
 * reports Idle/Complete before it claims anything, and the worker treated that as "all done".
 */
class IndexWindowSettleTest {
    private fun state(
        phase: BulkPhase = BulkPhase.Idle,
        remaining: Int = 0,
        wait: WaitReason? = null,
        connected: Boolean = true,
    ) = RuntimeState.Disconnected.copy(
        connected = connected,
        bulkPhase = phase,
        bulkRemaining = remaining,
        waitingFor = wait,
    )

    @Test
    fun pendingWorkNeverSettlesEvenWhenPhaseLooksComplete() {
        assertFalse(bulkWindowSettled(state(BulkPhase.Complete, remaining = 16_460), 600_000))
        assertFalse(bulkWindowSettled(state(BulkPhase.Idle, remaining = 16_460), 600_000))
        assertFalse(bulkWindowSettled(state(BulkPhase.Running, remaining = 3), 600_000))
    }

    @Test
    fun coldStartGraceBeforeTrustingAnEmptyQueue() {
        assertFalse(bulkWindowSettled(state(BulkPhase.Idle), elapsedMillis = 0))
        assertFalse(bulkWindowSettled(state(BulkPhase.Idle), elapsedMillis = 19_999))
        assertTrue(bulkWindowSettled(state(BulkPhase.Idle), elapsedMillis = 20_000))
        assertTrue(bulkWindowSettled(state(BulkPhase.Complete), elapsedMillis = 20_000))
    }

    @Test
    fun disconnectedRuntimeIsNeverSettled() {
        assertFalse(bulkWindowSettled(state(connected = false), elapsedMillis = 600_000))
    }

    @Test
    fun pausedEndsTheWindowButInUseKeepsItOpen() {
        assertTrue(bulkWindowSettled(state(BulkPhase.Paused, remaining = 900), 1_000))
        assertFalse(
            bulkWindowSettled(
                state(BulkPhase.Waiting, remaining = 900, wait = WaitReason.DeviceInUse),
                1_000,
            )
        )
        // Waiting for a charger/thermal headroom is reported so WorkManager can retry later.
        assertTrue(
            bulkWindowSettled(
                state(BulkPhase.Waiting, remaining = 900, wait = WaitReason.Charger),
                1_000,
            )
        )
    }
}
