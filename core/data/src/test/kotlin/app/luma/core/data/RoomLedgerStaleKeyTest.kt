package app.luma.core.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.luma.core.ml.ledger.MlAssetEntity
import app.luma.core.ml.ledger.MlDatabase
import app.luma.core.ml.ledger.RoomWorkLedger
import app.luma.core.ml.ledger.WorkItemEntity
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.ml.scheduler.NodeKeys
import app.luma.core.ml.scheduler.WorkState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The producer-bump pass must compare a committed row against the key the DAG is producing.
 *
 * A tokenised space (GPU/NPU, or a CPU rebuild at another prep) qualifies every semantic node key
 * with the space marker. The launch path used to build the expected key from the **bare** model
 * version, so every committed row looked stale on every launch and was returned to `Queued`; the
 * following resume re-keyed it to the DAG key, hiding the requeue in the final database. Measured
 * on device: `embed.image` done fell 2,789 → 16 → 9 across relaunches while every row kept the same
 * token key and 2,825 vectors stayed in the active space.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomLedgerStaleKeyTest {
    private val base = "embeddinggemma-2-tv-440m@e301f74d"
    private val token = "$base#embeddinggemma-2-tv-440m|gpu|e301f74d|prep-v2-txt256-img70-f32|256"

    @Test
    fun aBareVersionRequeuesTheWholeCorpusAndTheDagKeyDoesNot() = runBlocking {
        withLedger { ledger, db ->
            val dag = AnalysisDag.standard(setOf(AnalysisDag.EMBED_IMAGE)) { token }
            val node = dag.node(AnalysisDag.EMBED_IMAGE)
            val tokenKey = NodeKeys.key(node, token, emptyList())
            val bareKey = NodeKeys.key(node, base, emptyList())
            db.ledgerDao()
                .upsertAssets(
                    listOf(
                        MlAssetEntity(
                            1,
                            "content://1",
                            1,
                            10,
                            0,
                            0,
                            "image/jpeg",
                            null,
                            false,
                            10,
                            10,
                            0,
                            "fp1",
                            0,
                        )
                    )
                )
            db.ledgerDao()
                .upsertItems(
                    listOf(
                        WorkItemEntity(
                            "fp1",
                            AnalysisDag.EMBED_IMAGE,
                            tokenKey,
                            WorkState.Done.code,
                            null,
                            0,
                            0,
                            0,
                            1,
                            "digest",
                            0,
                            0,
                        )
                    )
                )

            // The old launch path: expected key from the bare model version. Every tokenised row
            // is stale, so the whole corpus is requeued even though the key never moved.
            assertEquals(1, ledger.requeueStaleKeys(dag, versionOf = { base }))
            assertEquals(
                WorkState.Queued,
                ledger.get(ContentFp("fp1"), AnalysisDag.EMBED_IMAGE)!!.state,
            )

            // Restore the committed row. The fixed path uses the DAG's own version function, so a
            // relaunch is a no-op and the same key survives.
            db.ledgerDao()
                .upsertItems(
                    listOf(
                        WorkItemEntity(
                            "fp1",
                            AnalysisDag.EMBED_IMAGE,
                            tokenKey,
                            WorkState.Done.code,
                            null,
                            0,
                            0,
                            0,
                            1,
                            "digest",
                            0,
                            0,
                        )
                    )
                )
            assertEquals(0, ledger.requeueStaleKeys(dag, versionOf = { token }))
            assertEquals(0, ledger.requeueStaleKeys(dag, versionOf = { token }))
            val kept = ledger.get(ContentFp("fp1"), AnalysisDag.EMBED_IMAGE)!!
            assertEquals(WorkState.Done, kept.state)
            assertEquals(tokenKey, kept.nodeKey)
            // The two key derivations are different identities; this is why the comparison matters.
            assertNotEquals(bareKey, tokenKey)
        }
    }

    @Test
    fun aStaleRootWithAPresentResultIsAdoptedInsteadOfRequeued() = runBlocking {
        withLedger { ledger, db ->
            val dag = AnalysisDag.standard(setOf(AnalysisDag.EMBED_IMAGE)) { token }
            val node = dag.node(AnalysisDag.EMBED_IMAGE)
            val tokenKey = NodeKeys.key(node, token, emptyList())
            val nextKey = NodeKeys.key(node, "$token-v2", emptyList())
            db.ledgerDao()
                .upsertAssets(
                    listOf(
                        MlAssetEntity(
                            1,
                            "content://1",
                            1,
                            10,
                            0,
                            0,
                            "image/jpeg",
                            null,
                            false,
                            10,
                            10,
                            0,
                            "fp1",
                            0,
                        )
                    )
                )
            db.ledgerDao()
                .upsertItems(
                    listOf(
                        WorkItemEntity(
                            "fp1",
                            AnalysisDag.EMBED_IMAGE,
                            tokenKey,
                            WorkState.Done.code,
                            null,
                            0,
                            0,
                            0,
                            1,
                            "digest",
                            0,
                            0,
                        )
                    )
                )

            // A real producer bump: the result is still present in the space being written, so the
            // row moves to the new key and stays Done instead of being embedded again.
            assertEquals(
                0,
                ledger.requeueStaleKeys(
                    dag,
                    versionOf = { "$token-v2" },
                    hasResult = { node, assetId ->
                        node == AnalysisDag.EMBED_IMAGE && assetId == 1L
                    },
                ),
            )
            val adopted = ledger.get(ContentFp("fp1"), AnalysisDag.EMBED_IMAGE)!!
            assertEquals(WorkState.Done, adopted.state)
            assertEquals(nextKey, adopted.nodeKey)
        }
    }

    private suspend fun withLedger(block: suspend (RoomWorkLedger, MlDatabase) -> Unit) {
        val db =
            Room.inMemoryDatabaseBuilder<MlDatabase>(RuntimeEnvironment.getApplication())
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        try {
            block(RoomWorkLedger(db), db)
        } finally {
            db.close()
        }
    }
}
