package app.luma.core.ml.ledger

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.BulkItem
import app.luma.core.ml.scheduler.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LedgerMembershipTest {
    @Test
    fun newDuplicateReceivesCompletedResultsAfterReadersPassedTheOldOwner() = runBlocking {
        fixtureDb { ledger, db ->
            seed(ledger, 10)
            val nodes =
                listOf(
                    AnalysisDag.EMBED_FACES,
                    AnalysisDag.DETECT_OBJECTS,
                    AnalysisDag.EMBED_IMAGE,
                    "ocr.latin",
                )
            ledger.seed(nodes.map { Seed(FP, it, KEY, 1) })
            ledger.complete(nodes.map { Completion(FP, it, KEY, 100, "digest") })
            db.ocrResultDao()
                .insert(
                    listOf(
                        OcrResultEntity(
                            assetId = 10,
                            revision = 1,
                            assetFp = FP.hex,
                            node = "ocr.latin",
                            nodeKey = KEY,
                            version = "v1",
                            text = "shirt",
                            lines = byteArrayOf(),
                            lineCount = 0,
                            createdAt = 1,
                        )
                    )
                )
            val faceCursor = db.ledgerDao().committedFacePage(0, 0, 20).last()
            val objectCursor = db.ledgerDao().committedObjectPage(KEY, 0, 0, 20).last()
            val ocrCursor = db.ocrResultDao().committedPage("ocr.latin", 0, 0, 20).last()
            ledger.upsertAssets(listOf(BulkItem(ref(2), 1)))
            ledger.setFingerprint(AssetId(2), 1, FP)
            assertTrue(
                db.ledgerDao()
                    .committedFacePage(
                        faceCursor.sequence,
                        faceCursor.assetId,
                        20,
                    )
                    .any { it.assetId == 2L }
            )
            assertTrue(
                db.ledgerDao()
                    .committedObjectPage(
                        KEY,
                        objectCursor.sequence,
                        objectCursor.assetId,
                        20,
                    )
                    .any { it.assetId == 2L }
            )
            val ocr =
                db.ocrResultDao()
                    .committedPage(
                        "ocr.latin",
                        ocrCursor.seq,
                        ocrCursor.assetId,
                        20,
                    )
                    .single()
            assertEquals(2L, ocr.assetId)
            assertEquals("shirt", ocr.text)
            assertEquals(WorkState.Done, ledger.get(FP, AnalysisDag.EMBED_FACES)!!.state)
            assertEquals(WorkState.Queued, ledger.get(FP, AnalysisDag.EMBED_IMAGE)!!.state)
            ledger.setFingerprint(AssetId(2), 1, FP)
            assertTrue(
                db.ocrResultDao()
                    .committedPage(
                        "ocr.latin",
                        ocr.seq,
                        ocr.assetId,
                        20,
                    )
                    .isEmpty()
            )
        }
    }

    @Test
    fun changedRevisionDropsUnownedQueuedAndRunningFaceWork() = runBlocking {
        for (running in listOf(false, true)) fixture { ledger ->
            seed(ledger, 1)
            if (running) ledger.claim(NODE, 1, 1000, 0)
            ledger.upsertAssets(listOf(BulkItem(ref(1, 2), 1)))
            ledger.setFingerprint(AssetId(1), 1, FP)
            ledger.seed(listOf(Seed(FP, NODE, KEY, 1)))
            assertNull(ledger.get(FP, NODE))
            assertEquals(0, ledger.pendingCount(NODE))
            assertEquals(1, ledger.unfingerprintedCount())
            assertEquals(1, ledger.claimUnfingerprinted(1, 1000, 0).size)
        }
    }

    @Test
    fun changedRevisionDoesNotInheritThePreviousFingerprintLease() = runBlocking {
        fixture { ledger ->
            ledger.upsertAssets(listOf(BulkItem(ref(1), 1)))
            assertEquals(1, ledger.claimUnfingerprinted(1, 1000, 0).size)
            ledger.upsertAssets(listOf(BulkItem(ref(1, 2), 1)))
            assertEquals(2L, ledger.claimUnfingerprinted(1, 1000, 0).single().asset.revision)
        }
    }

    @Test
    fun startupRetiresOwnerlessRowsLeftByAnOlderProcess() = runBlocking {
        fixtureDb { ledger, db ->
            db.ledgerDao()
                .upsertItems(
                    listOf(
                        WorkItemEntity(
                            FP.hex,
                            NODE,
                            KEY,
                            WorkState.Running.code,
                            null,
                            0,
                            0,
                            1000,
                            null,
                            null,
                            1,
                            1,
                        )
                    )
                )
            assertEquals(0, ledger.pendingCount(NODE))
            ledger.releaseOrphanedClaims()
            assertNull(ledger.get(FP, NODE))
            seed(ledger, 1)
            assertEquals(1, ledger.claim(NODE, 1, 1000, 1).size)
        }
    }

    @Test
    fun changingOrRemovingOneDuplicatePreservesOtherOwnersWork() = runBlocking {
        fixture { ledger ->
            seed(ledger, 1, 2, 3)
            ledger.upsertAssets(listOf(BulkItem(ref(1, 2), 1)))
            ledger.forget(listOf(AssetId(2)))
            assertEquals(1, ledger.pendingCount(NODE))
            assertEquals(listOf(3L), ledger.claim(NODE, 1, 1000, 0).single().assetIds)
        }
    }

    @Test
    fun lateFingerprintSeedsAndCompletionCannotRestoreForgottenWork() = runBlocking {
        fixture { ledger ->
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
    }

    private suspend fun fixture(block: suspend (RoomWorkLedger) -> Unit) {
        fixtureDb { ledger, _ -> block(ledger) }
    }

    private suspend fun fixtureDb(block: suspend (RoomWorkLedger, MlDatabase) -> Unit) {
        val db =
            Room.inMemoryDatabaseBuilder<MlDatabase>(RuntimeEnvironment.getApplication())
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        try {
            block(RoomWorkLedger(db, WallClock { 1 }), db)
        } finally {
            db.close()
        }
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
