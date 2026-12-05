package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.BulkItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [InMemoryLedger] claims "the exact semantics of the Room one"; the purge-recovery operations are
 * part of that contract now. A purge returns a node's `Done` rows to the evidence state — `Queued`,
 * evidence cleared, same key — and deletes a dependent node's rows outright.
 */
class LedgerPurgeSemanticsTest {
    private val ledger = InMemoryLedger()

    @Test
    fun requeueDoneReturnsOnlyResultsAndClearsEvidence() = runBlocking {
        ledger.upsertAssets(
            listOf(
                BulkItem(
                    AssetRef(AssetId(1), "content://1", 1, 1, 0, 0, null, null, false, 1, 1),
                    0,
                )
            )
        )
        ledger.setFingerprint(AssetId(1), 1, ContentFp("fp"))
        ledger.seed(
            listOf(
                Seed(ContentFp("fp"), "n", "k1", 0),
                Seed(ContentFp("fp"), "d", "k1", 0),
            )
        )
        ledger.claim("n", 1, 60_000, 0)
        ledger.complete(listOf(Completion(ContentFp("fp"), "n", "k1", 5L, "digest")))
        ledger.claim("d", 1, 60_000, 0)
        // Three attempts burn the retry budget: the dependent ends Failed, not Queued.
        repeat(LedgerPolicy.MAX_ATTEMPTS) {
            ledger.fail(ContentFp("fp"), "d", crashAttributed = false)
        }

        assertEquals(1, ledger.requeueDone("n"))

        val row = ledger.get(ContentFp("fp"), "n")!!
        assertEquals(WorkState.Queued, row.state)
        assertEquals("k1", row.nodeKey)
        assertNull(row.payloadRef)
        assertNull(row.outDigest)
        assertEquals(0, row.attempts)
        // Only `Done` rows move: the dependent's failed row keeps its state.
        assertEquals(WorkState.Failed, ledger.get(ContentFp("fp"), "d")!!.state)
        // Idempotent: nothing left to requeue.
        assertEquals(0, ledger.requeueDone("n"))
    }

    @Test
    fun deleteNodeRowsRemovesEveryRowOfTheNodeOnly() = runBlocking {
        ledger.upsertAssets(
            (1L..2L).map { id ->
                BulkItem(
                    AssetRef(
                        AssetId(id),
                        "content://$id",
                        1,
                        1,
                        0,
                        0,
                        null,
                        null,
                        false,
                        1,
                        1,
                    ),
                    0,
                )
            }
        )
        for (id in 1L..2L) ledger.setFingerprint(AssetId(id), 1, ContentFp("fp$id"))
        ledger.seed(
            listOf(
                Seed(ContentFp("fp1"), "a", "k", 0),
                Seed(ContentFp("fp2"), "a", "k", 0),
                Seed(ContentFp("fp1"), "b", "k", 0),
            )
        )
        assertEquals(2, ledger.deleteNodeRows("a"))
        assertNull(ledger.get(ContentFp("fp1"), "a"))
        assertNull(ledger.get(ContentFp("fp2"), "a"))
        assertEquals(WorkState.Queued, ledger.get(ContentFp("fp1"), "b")!!.state)
    }
}
