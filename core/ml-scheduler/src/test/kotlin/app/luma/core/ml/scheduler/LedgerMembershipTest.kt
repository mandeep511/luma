package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.BulkItem
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LedgerMembershipTest {
    @Test
    fun changedRevisionDropsUnownedQueuedAndRunningFaceWork() = runBlocking {
        for (running in listOf(false, true)) {
            val ledger = InMemoryLedger()
            seed(ledger, 1)
            if (running) ledger.claim(NODE, 1, 1000, 0)
            ledger.upsertAssets(listOf(BulkItem(ref(1, 2), 1)))
            ledger.setFingerprint(AssetId(1), 1, FP) // Completion of the old fingerprint read.
            ledger.seed(listOf(Seed(FP, NODE, KEY, 1)))
            assertNull(ledger.get(FP, NODE))
            assertEquals(0, ledger.pendingCount(NODE))
            assertEquals(1, ledger.unfingerprintedCount())
            assertEquals(1, ledger.claimUnfingerprinted(1, 1000, 0).size)
        }
    }

    @Test
    fun changedRevisionDoesNotInheritThePreviousFingerprintLease() = runBlocking {
        val ledger = InMemoryLedger()
        ledger.upsertAssets(listOf(BulkItem(ref(1), 1)))
        assertEquals(1, ledger.claimUnfingerprinted(1, 1000, 0).size)
        ledger.upsertAssets(listOf(BulkItem(ref(1, 2), 1)))
        assertEquals(2L, ledger.claimUnfingerprinted(1, 1000, 0).single().asset.revision)
    }

    @Test
    fun changingOrRemovingOneDuplicatePreservesOtherOwnersWork() = runBlocking {
        val ledger = InMemoryLedger()
        seed(ledger, 1, 2, 3)
        ledger.upsertAssets(listOf(BulkItem(ref(1, 2), 1)))
        ledger.forget(listOf(AssetId(2)))
        assertEquals(1, ledger.pendingCount(NODE))
        assertEquals(listOf(3L), ledger.claim(NODE, 1, 1000, 0).single().assetIds)
    }

    @Test
    fun lateFingerprintSeedsAndCompletionCannotRestoreForgottenWork() = runBlocking {
        val ledger = InMemoryLedger()
        seed(ledger, 1)
        ledger.claim(NODE, 1, 1000, 0)
        ledger.forget(listOf(AssetId(1)))
        ledger.setFingerprint(AssetId(1), 1, FP)
        ledger.seed(listOf(Seed(FP, NODE, KEY, 1)))
        ledger.complete(listOf(Completion(FP, NODE, KEY, 1, "digest")))
        ledger.skip(FP, AnalysisDag.EMBED_FACES, KEY, "no_faces")
        assertNull(ledger.get(FP, NODE))
        assertNull(ledger.get(FP, AnalysisDag.EMBED_FACES))
        assertEquals(0, ledger.pendingCount(NODE))
        assertTrue(ledger.claim(NODE, 1, 1000, 0).isEmpty())
    }

    private suspend fun seed(ledger: WorkLedger, vararg ids: Long) {
        ledger.upsertAssets(ids.map { BulkItem(ref(it), 1) })
        ids.forEach { ledger.setFingerprint(AssetId(it), 1, FP) }
        ledger.seed(listOf(Seed(FP, NODE, KEY, 1)))
    }

    private fun ref(id: Long, revision: Long = 1) =
        AssetRef(
            AssetId(id),
            "content://$id",
            revision,
            10,
            0,
            0,
            "image/jpeg",
            null,
            false,
            100,
            100,
        )

    private companion object {
        val FP = ContentFp("shared-face-photo")
        const val NODE = AnalysisDag.DETECT_FACES
        const val KEY = "face-test-key"
    }
}
