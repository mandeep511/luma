package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.BulkItem
import app.luma.core.model.IndexSpace
import app.luma.core.model.MediaId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A space migration changes the semantic node's version, which changes every root key. The ledger
 * itself re-queues the corpus in asset order, so the drain starts even when no app-issued plan
 * arrives, and a second call is idempotent.
 */
class LedgerReseedTest {
    private val ledger = InMemoryLedger()
    private var version = "embeddinggemma-2-tv-440m@e301f74d#cpu"
    private val dag = AnalysisDag.standard(setOf(AnalysisDag.EMBED_IMAGE)) { version }

    @Test
    fun aNewKeyRequeuesEveryRootAndReplayingItIsIdempotent() = kotlinx.coroutines.runBlocking {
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

    private fun asset(id: Long) =
        AssetRef(
            id = MediaId(id),
            uri = "content://media/$id",
            revision = 1,
            sizeBytes = 10,
            modifiedMillis = 0,
            orientationDegrees = 0,
            mimeType = "image/jpeg",
            thumbnailPath = null,
            isScreenshot = false,
            width = 100,
            height = 100,
        )
}
