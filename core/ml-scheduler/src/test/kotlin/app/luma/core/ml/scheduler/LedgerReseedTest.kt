package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.BulkItem
import app.luma.core.model.IndexSpace
import app.luma.core.model.MediaId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A space migration changes the semantic node's version, which changes every root key. The ledger
 * itself re-queues the corpus in asset order, so the drain starts even when no app-issued plan
 * arrives, and a second call is idempotent.
 *
 * The result-aware tests pin the other half: a key move must not re-embed an asset whose vector is
 * still present in the space being written. The probe in these tests mirrors the real one in
 * `MlHost`: a vector in the current space **and** a committed ledger row for the current
 * fingerprint. A vector in another space, a changed revision or a failed row is not a result.
 */
class LedgerReseedTest {
    private val ledger = InMemoryLedger()
    private var version = "embeddinggemma-2-tv-440m@e301f74d#cpu"
    private val dag = AnalysisDag.standard(setOf(AnalysisDag.EMBED_IMAGE)) { version }
    private val node = AnalysisDag.EMBED_IMAGE

    /** Asset ids with a live vector in the space currently being written. */
    private val vectors = HashSet<Long>()

    private suspend fun hasResult(node: String, asset: FingerprintedAsset): Boolean =
        node == this.node &&
            asset.id in vectors &&
            ledger.get(asset.fp, node)?.state == WorkState.Done

    private suspend fun reseed(): Int =
        ledger.reseedRoots(dag, setOf(IndexSpace.Visual), hasResult = ::hasResult)

    private fun keyFor(fp: ContentFp): String =
        dag.rootSeeds(fp, 0, setOf(IndexSpace.Visual)).single().nodeKey

    private suspend fun addAssets(vararg ids: Long) {
        ledger.upsertAssets(ids.map { BulkItem(asset(it), 0) })
        for (id in ids) ledger.setFingerprint(AssetId(id), 1, ContentFp("fp-$id"))
    }

    private suspend fun embedAll(ids: List<Long>) {
        vectors += ids
        for (id in ids) {
            val fp = ContentFp("fp-$id")
            val key = keyFor(fp)
            ledger.seed(listOf(Seed(fp, node, key, 0)))
            ledger.complete(listOf(Completion(fp, node, key, id, DIGEST)))
        }
    }

    @Test
    fun aNewKeyRequeuesEveryRootAndReplayingItIsIdempotent() = runBlocking {
        val assets = (1L..3L).map { asset(it) }
        ledger.upsertAssets(assets.map { BulkItem(it, 0) })
        for (a in assets) ledger.setFingerprint(a.id, a.revision, ContentFp("fp-${a.id.value}"))

        val first = ledger.reseedRoots(dag, setOf(IndexSpace.Visual))
        assertEquals(3, first)
        assertEquals(3, ledger.pendingCount(AnalysisDag.EMBED_IMAGE))

        // One asset completes under the first key.
        val claimed = ledger.claim(AnalysisDag.EMBED_IMAGE, 1, 1_000, 0).single()
        ledger.complete(
            listOf(
                Completion(
                    claimed.fp,
                    claimed.node,
                    claimed.nodeKey,
                    0L,
                    NodeKeys.hex(ByteArray(16)),
                )
            )
        )
        assertEquals(2, ledger.pendingCount(AnalysisDag.EMBED_IMAGE))

        // The same key again: nothing is re-queued (a migration resume must not restart the drain).
        assertEquals(3, ledger.reseedRoots(dag, setOf(IndexSpace.Visual)))
        assertEquals(2, ledger.pendingCount(AnalysisDag.EMBED_IMAGE))

        // A new space changes the key: all three assets are queued again, including the done one.
        version = "embeddinggemma-2-tv-440m@e301f74d#gpu"
        assertEquals(3, ledger.reseedRoots(dag, setOf(IndexSpace.Visual), pageSize = 2))
        assertEquals(3, ledger.pendingCount(AnalysisDag.EMBED_IMAGE))
        assertTrue(ledger.fingerprintedAfter(0, 10).map { it.id } == listOf(1L, 2L, 3L))
    }

    @Test
    fun everyEmbeddedAssetIsSkippedAndTheQueueDoesNotMove() = runBlocking {
        addAssets(1, 2, 3)
        embedAll(listOf(1, 2, 3))

        assertEquals(0, reseed())
        assertEquals(0, ledger.pendingCount(node))
    }

    @Test
    fun halfEmbeddedSeedsExactlyTheMissingHalf() = runBlocking {
        addAssets(1, 2, 3, 4)
        embedAll(listOf(1, 3))

        assertEquals(2, reseed())
        assertEquals(2, ledger.pendingCount(node))
        val claimed = ledger.claim(node, 10, 1_000, 0).map { it.fp }.toSet()
        assertEquals(setOf(ContentFp("fp-2"), ContentFp("fp-4")), claimed)
    }

    @Test
    fun aNewSpaceStillSeedsEveryAsset() = runBlocking {
        addAssets(1, 2, 3)
        embedAll(listOf(1, 2, 3))

        // A migration writes into a fresh space directory: the old space's vectors must not count.
        vectors.clear()
        version = "embeddinggemma-2-tv-440m@e301f74d#gpu"

        assertEquals(3, reseed())
        assertEquals(3, ledger.pendingCount(node))
    }

    @Test
    fun aChangedRevisionSeedsOnlyThatAsset() = runBlocking {
        addAssets(1, 2, 3)
        embedAll(listOf(1, 2, 3))

        // Same bytes, new revision: the upsert clears the fingerprint, re-fingerprinting yields a
        // new content identity. The old vector is still in the index but no longer answers for it.
        ledger.upsertAssets(listOf(BulkItem(asset(2, revision = 2), 0)))
        ledger.setFingerprint(AssetId(2), 2, ContentFp("fp-2-r2"))

        assertEquals(1, reseed())
        assertEquals(1, ledger.pendingCount(node))
        assertEquals(ContentFp("fp-2-r2"), ledger.claim(node, 10, 1_000, 0).single().fp)
    }

    @Test
    fun aFailedRowIsNeverSkippedEvenWhenItsVectorSurvives() = runBlocking {
        addAssets(1, 2, 3, 4)
        embedAll(listOf(1, 2, 3))

        // Asset 4 has a vector (a committed batch that the ledger later failed), so the skip rule
        // must look at the row's state, not only at the index.
        vectors += 4
        val failedFp = ContentFp("fp-4")
        ledger.seed(listOf(Seed(failedFp, node, keyFor(failedFp), 0)))
        repeat(3) {
            ledger.claim(node, 10, 1_000, 0).first { it.fp == failedFp }
            ledger.fail(failedFp, node, crashAttributed = false)
        }
        assertEquals(WorkState.Failed, ledger.get(failedFp, node)!!.state)

        // A producer bump moves the key; the failed row is retried, the committed ones are adopted.
        version = "embeddinggemma-2-tv-440m@e301f74d#cpu-v2"
        assertEquals(1, reseed())
        assertEquals(1, ledger.pendingCount(node))
        assertEquals(WorkState.Queued, ledger.get(failedFp, node)!!.state)
        assertEquals(keyFor(failedFp), ledger.get(failedFp, node)!!.nodeKey)
    }

    @Test
    fun aProducerBumpAdoptsCommittedVectorsInsteadOfReEmbedding() = runBlocking {
        addAssets(1, 2, 3)
        embedAll(listOf(1, 2, 3))
        version = "embeddinggemma-2-tv-440m@e301f74d#cpu-v2"

        assertEquals(0, reseed())
        assertEquals(0, ledger.pendingCount(node))
        for (id in 1L..3L) {
            val fp = ContentFp("fp-$id")
            val row = ledger.get(fp, node)!!
            assertEquals(WorkState.Done, row.state)
            assertEquals(keyFor(fp), row.nodeKey)
        }
    }

    @Test
    fun aSecondReseedWithEverythingEmbeddedSeedsNothing() = runBlocking {
        addAssets(1, 2, 3)
        embedAll(listOf(1, 2, 3))

        assertEquals(0, reseed())
        assertEquals(0, reseed())
        assertEquals(0, ledger.pendingCount(node))
    }

    @Test
    fun aSecondReseedDoesNotQueueTheSameWorkTwice() = runBlocking {
        addAssets(1, 2, 3, 4)
        embedAll(listOf(1, 3))

        assertEquals(2, reseed())
        val pending = ledger.pendingCount(node)
        assertEquals(2, pending)
        // The queued half has no result yet, so it is offered again; `seed` is idempotent and the
        // queue must not grow. Once the drain commits them, a reseed offers nothing.
        assertEquals(2, reseed())
        assertEquals(pending, ledger.pendingCount(node))
        embedAll(listOf(2, 4))
        assertEquals(0, reseed())
        assertEquals(0, ledger.pendingCount(node))
    }

    private fun asset(id: Long, revision: Long = 1) =
        AssetRef(
            id = MediaId(id),
            uri = "content://media/$id",
            revision = revision,
            sizeBytes = 10,
            modifiedMillis = 0,
            orientationDegrees = 0,
            mimeType = "image/jpeg",
            thumbnailPath = null,
            isScreenshot = false,
            width = 100,
            height = 100,
        )

    private companion object {
        val DIGEST: String = NodeKeys.hex(ByteArray(16))
    }
}
