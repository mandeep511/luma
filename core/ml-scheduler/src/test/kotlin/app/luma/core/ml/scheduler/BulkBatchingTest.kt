package app.luma.core.ml.scheduler

import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.UiSignal
import app.luma.core.model.IndexSpace
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The CPU batching win, at the level that matters: how many items one bulk loop claims.
 *
 * The per-item cost is the real `Priors.IMAGE_CPU` (175 ms). Before this change a background claim
 * was sized against the 250 ms Background quantum cap, so a 440M vision invoke never fit and every
 * stream committed one row (one claim query, one transaction, one WAL fsync, one lease acquire) per
 * photo.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BulkBatchingTest {
    private val imagePrior = 175 * MS

    @Test
    fun backgroundBulkClaimsABatchInsteadOfOneItemAtATime() = runTest {
        val h = Harness(this, perItemNanos = imagePrior)
        h.power(charging = true)
        h.runtime.signal(UiSignal.AppVisible(false))
        h.runtime.openBulkWindow(BulkContext.Worker)
        h.runtime.enqueueBulk(Harness.plan(200, setOf(IndexSpace.Visual)))

        advanceTimeBy(1_000)
        runCurrent()
        assertTrue("nothing claimed", h.bulk[0].batches.isNotEmpty())
        assertEquals(
            "one background claim must amortise the per-batch work",
            16,
            h.bulk[0].batches.first(),
        )
    }

    @Test
    fun aFullBatchStillCommitsEveryItem() = runTest {
        val h = Harness(this, perItemNanos = imagePrior)
        h.power(charging = true)
        h.runtime.signal(UiSignal.AppVisible(false))
        h.runtime.openBulkWindow(BulkContext.Worker)
        h.runtime.enqueueBulk(Harness.plan(64, setOf(IndexSpace.Visual)))

        // 64 items at 175 ms each in full batches: long enough for every claim to finish.
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals("every claimed item is processed, not dropped", 64, h.bulk[0].processed.size)
        assertEquals(
            "four claims of sixteen, not sixty-four claims of one",
            listOf(16, 16, 16, 16),
            h.bulk[0].batches.toList(),
        )
    }
}
