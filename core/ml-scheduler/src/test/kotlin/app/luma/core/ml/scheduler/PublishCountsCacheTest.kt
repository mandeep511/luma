package app.luma.core.ml.scheduler

import app.luma.core.ml.api.IndexPolicy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The runtime's published aggregates are cached. A 1 Hz thermal beat must not rescan the whole
 * ledger, and a ledger-writing path must force the next publish to recount.
 */
class PublishCountsCacheTest {

    /** Delegates every ledger call, counting the two aggregate queries `publishOnce` uses. */
    private class CountingLedger(private val delegate: WorkLedger) : WorkLedger by delegate {
        var coverageCalls = 0
        var remainingCalls = 0

        override suspend fun coverage(node: String): CoverageCounts {
            coverageCalls++
            return delegate.coverage(node)
        }

        override suspend fun unfingerprintedCount(): Int {
            remainingCalls++
            return delegate.unfingerprintedCount()
        }
    }

    @Test
    fun aPassivePublishReusesTheCountedAggregates() = runTest {
        val ledger = CountingLedger(InMemoryLedger())
        val harness = Harness(this, ledger = ledger)
        // Consent off keeps the bulk loop from committing new rows between the two publishes.
        harness.runtime.setIndexPolicy(IndexPolicy(understandingEnabled = false))

        harness.runtime.publishOnce() // on-demand refresh: counts once
        val coverage = ledger.coverageCalls
        val remaining = ledger.remainingCalls
        assertTrue("the first publish counts", coverage > 0)

        // A thermal sample changes mode/headroom only; the ledger did not move.
        harness.runtime.onSystem(SystemSignal.Thermal(headroom = 0.3f, severe = false))
        harness.runtime.publishOnce(forceCounts = false)
        assertEquals("no coverage rescan on a passive publish", coverage, ledger.coverageCalls)
        assertEquals("no pending rescan on a passive publish", remaining, ledger.remainingCalls)

        // The default stays exact for on-demand callers and tests.
        harness.runtime.publishOnce()
        assertTrue("an on-demand publish still recounts", ledger.coverageCalls > coverage)
    }

    @Test
    fun aLedgerWriteForcesTheNextPublishToRecount() = runTest {
        val ledger = CountingLedger(InMemoryLedger())
        val harness = Harness(this, ledger = ledger)

        harness.runtime.publishOnce()
        val first = ledger.coverageCalls
        assertTrue(first > 0)

        // The same notification the ingest path uses when new media lands.
        harness.runtime.notifyWorkQueued()
        harness.runtime.publishOnce(forceCounts = false)
        assertTrue("new work must be counted", ledger.coverageCalls > first)
    }
}
