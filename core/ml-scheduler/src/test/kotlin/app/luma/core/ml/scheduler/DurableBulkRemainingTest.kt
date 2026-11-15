package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.BulkItem
import app.luma.core.ml.api.BulkPhase
import app.luma.core.ml.api.IndexPolicy
import app.luma.core.ml.scheduler.fake.FakeModels
import app.luma.core.model.WaitReason
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "How much is left" has one owner, and it reads the ledger. The live [AnalysisDag] is a snapshot:
 * a pack refresh replaces it, and residency can report a model Absent while files are promoted,
 * which publishes an empty node set. Reading that as zero ended a bulk window with ~20.5k rows
 * queued (device, 16 November 2026), so these tests pin the durable count against exactly that
 * shape.
 */
class DurableBulkRemainingTest {
    private suspend fun seed(
        harness: Harness,
        id: Long,
        fp: String,
        node: String = AnalysisDag.EMBED_IMAGE,
        key: String = "k",
    ): ContentFp {
        harness.ledger.upsertAssets(listOf(BulkItem(Harness.ref(id), id.toInt())))
        val content = ContentFp(fp)
        harness.ledger.setFingerprint(AssetId(id), 1, content)
        harness.ledger.seed(listOf(Seed(content, node, key, id.toInt())))
        return content
    }

    /** The device shape: a rebuild that empties the node set must not zero a durable count. */
    @Test
    fun aRebuildThatEmptiesTheGraphCannotZeroTheDurableCount() = runTest {
        val harness = Harness(this)
        harness.runtime.setIndexPolicy(IndexPolicy(understandingEnabled = false))
        seed(harness, 1, "aa")
        seed(harness, 2, "bb")
        assertEquals(2, harness.runtime.bulkRemaining())

        harness.host.absent += FakeModels.Text
        harness.residency.refreshDisk(FakeModels.Text)
        assertTrue(harness.runtime.rebuildDag())
        // The snapshot the old count read is empty; the ledger is not.
        assertTrue(harness.runtime.dag.nodes.isEmpty())
        assertEquals(2, harness.runtime.bulkRemaining())
    }

    @Test
    fun theDurableCountIsZeroOnlyWhenTheLedgerSaysSo() = runTest {
        val harness = Harness(this)
        harness.runtime.setIndexPolicy(IndexPolicy(understandingEnabled = false))
        val fp = seed(harness, 1, "aa")
        harness.ledger.complete(
            listOf(Completion(fp, AnalysisDag.EMBED_IMAGE, "k", payloadRef = 7, outDigest = "d"))
        )
        assertEquals(0, harness.runtime.bulkRemaining())

        // A rebuild with rows left behind can only report what the ledger holds.
        harness.host.absent += FakeModels.Text
        harness.residency.refreshDisk(FakeModels.Text)
        harness.runtime.rebuildDag()
        assertEquals(0, harness.runtime.bulkRemaining())
    }

    /**
     * Rows for a node whose model went away are not "running" and not "done". The honest published
     * state is the existing [WaitReason.Model], which gives the worker a bounded successor instead
     * of a nine-minute window that can never finish.
     */
    @Test
    fun rowsBlockedOnAMissingModelPublishTheModelWait() = runTest {
        val harness = Harness(this)
        harness.power(charging = true)
        // Consent off while the model is taken away, so no loop can claim the row first.
        harness.runtime.setIndexPolicy(IndexPolicy(understandingEnabled = false))
        seed(harness, 1, "aa")

        harness.host.absent += FakeModels.Text
        harness.residency.refreshDisk(FakeModels.Text)
        harness.runtime.rebuildDag()
        // Consent is on again but the pay-off is gone: the row cannot be claimed by any stream.
        harness.runtime.setIndexPolicy(IndexPolicy(understandingEnabled = true))
        harness.runtime.publishOnce()

        val state = harness.runtime.state.value
        assertEquals(1, state.bulkRemaining)
        assertEquals(BulkPhase.Waiting, state.bulkPhase)
        assertEquals(WaitReason.Model, state.waitingFor)
    }

    @Test
    fun facesRowsAreNotRemainingWhileTheUserHasFacesOff() = runTest {
        val harness = Harness(this, bulkNodes = listOf(AnalysisDag.DETECT_FACES to Lane.CpuLittle))
        harness.runtime.setIndexPolicy(
            IndexPolicy(understandingEnabled = false, facesEnabled = false)
        )
        seed(harness, 1, "aa", node = AnalysisDag.DETECT_FACES)
        assertEquals(0, harness.runtime.bulkRemaining())

        harness.runtime.setIndexPolicy(
            IndexPolicy(understandingEnabled = false, facesEnabled = true)
        )
        assertEquals(1, harness.runtime.bulkRemaining())
    }
}
