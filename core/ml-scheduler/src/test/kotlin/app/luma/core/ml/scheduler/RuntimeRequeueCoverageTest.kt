package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.BulkItem
import app.luma.core.ml.api.IndexPolicy
import app.luma.core.ml.scheduler.fake.FakeModels
import app.luma.core.model.IndexSpace
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Coverage truth and the skipped-before-model re-arm path, driven through the real runtime. */
class RuntimeRequeueCoverageTest {
    private suspend fun seed(
        harness: Harness,
        id: Long,
        fp: String,
        key: String = "k",
    ): ContentFp {
        harness.ledger.upsertAssets(listOf(BulkItem(Harness.ref(id), id.toInt())))
        val content = ContentFp(fp)
        harness.ledger.setFingerprint(AssetId(id), 1, content)
        harness.ledger.seed(listOf(Seed(content, AnalysisDag.EMBED_IMAGE, key, id.toInt())))
        return content
    }

    @Test
    fun skippedWorkIsRequeuedWhenTheModelIsVerifiedOnDisk() = runTest {
        val harness = Harness(this)
        // Consent off keeps the background lane from claiming the row before we inspect it.
        harness.runtime.setIndexPolicy(IndexPolicy(understandingEnabled = false))
        val fp = seed(harness, 1, "aa")
        harness.ledger.skip(fp, AnalysisDag.EMBED_IMAGE, "k", SkipReasons.MODEL_ABSENT)

        // Weights not on disk: no resurrection.
        harness.host.absent += FakeModels.Text
        assertEquals(0, harness.runtime.rearmSkippedWork())
        assertEquals(WorkState.Skipped, harness.ledger.get(fp, AnalysisDag.EMBED_IMAGE)!!.state)

        // Verified pack (`.ok` marker): the skipped item returns to Queued and may run again.
        harness.host.absent -= FakeModels.Text
        assertEquals(1, harness.runtime.rearmSkippedWork())
        val item = harness.ledger.get(fp, AnalysisDag.EMBED_IMAGE)!!
        assertEquals(WorkState.Queued, item.state)
        assertNull(item.skipReason)
    }

    @Test
    fun intentionalSkipsStaySkippedWhenTheModelArrives() = runTest {
        val harness = Harness(this)
        harness.runtime.setIndexPolicy(IndexPolicy(understandingEnabled = false))
        val fp = seed(harness, 1, "aa")
        harness.ledger.skip(fp, AnalysisDag.EMBED_IMAGE, "k", SkipReasons.NOT_TEXTY)

        harness.host.absent -= FakeModels.Text
        assertEquals(0, harness.runtime.rearmSkippedWork())
        val item = harness.ledger.get(fp, AnalysisDag.EMBED_IMAGE)!!
        assertEquals(WorkState.Skipped, item.state)
        assertEquals(SkipReasons.NOT_TEXTY, item.skipReason)
    }

    @Test
    fun publishedCoverageSeparatesDoneFromSkipped() = runTest {
        val harness = Harness(this)
        val done = seed(harness, 1, "aa")
        val skipped = seed(harness, 2, "bb")
        harness.ledger.complete(
            listOf(Completion(done, AnalysisDag.EMBED_IMAGE, "k", 7, "digest"))
        )
        harness.ledger.skip(skipped, AnalysisDag.EMBED_IMAGE, "k", SkipReasons.MODEL_ABSENT)
        harness.host.absent += FakeModels.Text
        harness.runtime.publishOnce()

        val coverage = harness.runtime.coverage(IndexSpace.Visual).value
        assertEquals(1, coverage.done)
        assertEquals(1, coverage.understood)
        assertEquals(1, coverage.skipped)
        assertEquals(2, coverage.total)
        // Scheduling treats the skip as resolved; user-facing understanding does not.
        assertTrue(coverage.complete)
        assertEquals(1, coverage.skippedForMissingModel)
    }

    @Test
    fun unsupportedSpacePublishesNoResults() = runTest {
        val harness = Harness(this)
        harness.runtime.publishOnce()
        val text = harness.runtime.coverage(IndexSpace.Text).value
        assertEquals(0, text.done)
        assertEquals(0, text.total)
        assertTrue(!text.supported)
    }
}
