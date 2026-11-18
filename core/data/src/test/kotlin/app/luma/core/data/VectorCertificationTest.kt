package app.luma.core.data

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.luma.core.ml.ledger.MlAssetEntity
import app.luma.core.ml.ledger.MlDatabase
import app.luma.core.ml.ledger.RoomWorkLedger
import app.luma.core.ml.ledger.WorkItemEntity
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.ml.scheduler.NodeOutput
import app.luma.core.ml.scheduler.WorkState
import app.luma.core.ml.service.ActiveVectorLookup
import app.luma.core.ml.service.VectorCertification
import app.luma.core.ml.space.VectorSpace
import app.luma.core.ml.vector.VectorSpaceIndex
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The one-time certification must prove a durable vector before writing a committed row, never
 * invent one, never cross a space boundary, and settle an expired claim without touching a live
 * one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VectorCertificationTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: MlDatabase
    private lateinit var ledger: RoomWorkLedger
    private lateinit var index: VectorSpaceIndex
    private lateinit var lookup: ActiveVectorLookup

    private val spaceA = VectorSpace("embeddinggemma-2-tv-440m", "gpu", "e301f74d", "prep-a", 256)
    private val spaceB = VectorSpace("embeddinggemma-2-tv-440m", "npu", "e301f74d", "prep-b", 256)

    private companion object {
        /** The current `embed.image` DAG key the test rows are written and certified under. */
        const val KEY = "key"
    }

    @Before
    fun setUp() {
        db =
            Room.inMemoryDatabaseBuilder<MlDatabase>(RuntimeEnvironment.getApplication())
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        ledger = RoomWorkLedger(db)
        index = VectorSpaceIndex(File(tmp.root, "vec"), dims = 256)
        lookup =
            object : ActiveVectorLookup {
                override val liveAssets: Int
                    get() = index.activeLiveAssets

                override fun seqOf(assetId: Long): Long? = index.activeSeqOf(assetId)

                override fun vectorAt(row: Long): FloatArray? = index.activeVectorAt(row)
            }
    }

    @After
    fun tearDown() {
        index.close()
        db.close()
    }

    @Test
    fun aPresentVectorIsCertifiedAndAMissingOneStaysQueued() = runBlocking {
        asset(1)
        asset(2)
        queued(1)
        queued(2)
        val seq = vector(1)

        val report = run()

        assertEquals(1, report.certified)
        assertEquals(1, report.skipped)
        assertEquals(2, report.scanned)
        assertEquals(2, report.queuedBefore)
        assertEquals(1, report.queuedAfter)
        val done = item(1)
        assertEquals(WorkState.Done, done.state)
        assertEquals(seq, done.payloadRef!!)
        assertEquals(1, NodeOutput.decodeFacts(done.outDigest)[AnalysisDag.FACT_TEXTY])
        assertEquals(WorkState.Queued, item(2).state)
        assertEquals(1, report.vectorsBefore)
        assertEquals(1, report.vectorsAfter)
    }

    @Test
    fun everyAssetSharingAFingerprintMustHaveAVector() = runBlocking {
        asset(4, fp = "shared")
        asset(5, fp = "shared")
        queued(4, fp = "shared")
        vector(4)

        assertEquals(0, run().certified)
        assertEquals(WorkState.Queued, item(4, fp = "shared").state)

        vector(5)
        val report = run()
        assertEquals(1, report.certified)
        assertEquals(WorkState.Done, item(4, fp = "shared").state)
    }

    @Test
    fun aSecondRunCertifiesNothing() = runBlocking {
        asset(1)
        queued(1)
        vector(1)

        assertEquals(1, run().certified)
        val second = run()

        assertEquals(0, second.certified)
        assertEquals(0, second.queuedBefore)
        assertEquals(0, second.queuedAfter)
    }

    @Test
    fun certifiedCountEqualsTheQueuedDrop() = runBlocking {
        (1L..3L).forEach { asset(it) }
        (1L..3L).forEach { queued(it) }
        vector(1)
        vector(3)

        val report = run()

        assertEquals(2, report.certified)
        assertEquals(3, report.queuedBefore)
        assertEquals(1, report.queuedAfter)
        assertEquals(report.queuedBefore - report.queuedAfter, report.certified)
        assertFalse(report.mismatch)
    }

    @Test
    fun aBusyWindowRefusesAndCertifiesNothing() = runBlocking {
        asset(1)
        queued(1)
        vector(1)
        var logs = emptyList<String>()

        val report =
            VectorCertification(
                    ledger,
                    lookup,
                    awaitWindow = { false },
                    log = { logs += it },
                )
                .run(nodeKey = KEY)

        assertTrue(report.refused)
        assertEquals(0, report.certified)
        assertEquals(WorkState.Queued, item(1).state)
        assertTrue(logs.single().startsWith("certify refused"))
    }

    @Test
    fun aVectorInAnotherSpaceDoesNotCertify() = runBlocking {
        asset(2)
        queued(2)
        index.bind(spaceB, spaceB)
        index.append(listOf(2L), FloatArray(256) { 0.0625f }, spaceB)
        index.flush()
        index.bind(spaceA, spaceA)

        val report = run()

        assertEquals(0, report.certified)
        assertEquals(1, report.skipped)
        assertEquals(WorkState.Queued, item(2).state)
        assertNull(item(2).payloadRef)
    }

    @Test
    fun anAppendedRowPastTheDurableWatermarkIsNotCertified() = runBlocking {
        asset(1)
        queued(1)
        index.bind(spaceA, spaceA)
        // Appended into the mapped segment but not fsynced yet: readable from memory, not durable.
        index.append(listOf(1L), FloatArray(256) { 0.0625f }, spaceA)

        val report = run()

        assertEquals(0, report.certified)
        assertEquals(1, report.skipped)
        assertEquals(0, report.vectorsBefore)
        assertEquals(WorkState.Queued, item(1).state)
        assertNull(item(1).payloadRef)

        // Once the segment is fsynced the same row becomes provable and certifies.
        index.flush()
        assertEquals(1, run().certified)
        assertEquals(WorkState.Done, item(1).state)
    }

    @Test
    fun aStaleKeyRowIsNotCertified() = runBlocking {
        asset(1)
        queued(1, key = "stale")
        vector(1)

        val report = run()

        assertEquals(0, report.scanned)
        assertEquals(0, report.certified)
        assertEquals(0, report.queuedBefore)
        assertEquals(WorkState.Queued, item(1).state)
    }

    @Test
    fun theSummaryLineIsSingleAndCarriesTheCounts() = runBlocking {
        asset(1)
        queued(1)
        vector(1)
        val logs = ArrayList<String>()

        VectorCertification(ledger, lookup, awaitWindow = { true }, log = { logs += it })
            .run(nodeKey = KEY)

        assertEquals(1, logs.size)
        assertTrue(logs.single().startsWith("certify done "))
        assertTrue(logs.single().contains("scanned=1"))
        assertTrue(logs.single().contains("certified=1"))
        assertTrue(logs.single().contains("skipped=0"))
        assertTrue(logs.single().contains("vectorsBefore=1"))
        assertTrue(logs.single().contains("vectorsAfter=1"))
    }

    @Test
    fun anExpiredRunningClaimIsReclaimedAndCertified() = runBlocking {
        asset(1)
        // A dead process's claim: Running, lease long expired, no owner to release it.
        runningRow(1, leaseUntil = 1)
        vector(1)

        val report = run()

        assertEquals(1, report.scanned)
        assertEquals(1, report.certified)
        assertEquals(1, report.queuedBefore)
        assertEquals(0, report.queuedAfter)
        assertFalse(report.mismatch)
        assertEquals(WorkState.Done, item(1).state)
    }

    @Test
    fun aLiveRunningClaimIsLeftToItsBatch() = runBlocking {
        asset(1)
        runningRow(1, leaseUntil = System.currentTimeMillis() + 600_000)
        vector(1)

        val report = run()

        assertEquals(0, report.scanned)
        assertEquals(0, report.certified)
        assertEquals(0, report.queuedBefore)
        assertEquals(WorkState.Running, item(1).state)
    }

    private suspend fun run(): VectorCertification.Report =
        VectorCertification(ledger, lookup, awaitWindow = { true }).run(nodeKey = KEY)

    private suspend fun asset(id: Long, fp: String = "fp$id") {
        db.ledgerDao()
            .upsertAssets(
                listOf(
                    MlAssetEntity(
                        assetId = id,
                        uri = "content://$id",
                        revision = 1,
                        sizeBytes = 10,
                        modifiedMillis = 0,
                        orientation = 0,
                        mime = "image/jpeg",
                        thumb = null,
                        screenshot = false,
                        width = 100,
                        height = 100,
                        rank = 0,
                        fp = fp,
                        fpLeaseUntil = 0,
                    )
                )
            )
    }

    private suspend fun queued(id: Long, fp: String = "fp$id", key: String = KEY) {
        workItem(id, fp, key, WorkState.Queued.code, leaseUntil = 0)
    }

    /**
     * A `Running` row exactly as a claim leaves it: state 1 plus a lease horizon. `leaseUntil`
     * in the past is a dead process's orphan; far future is a live batch.
     */
    private suspend fun runningRow(id: Long, leaseUntil: Long, fp: String = "fp$id", key: String = KEY) {
        workItem(id, fp, key, WorkState.Running.code, leaseUntil = leaseUntil)
    }

    private suspend fun workItem(
        id: Long,
        fp: String,
        key: String,
        state: Int,
        leaseUntil: Long,
    ) {
        db.ledgerDao()
            .upsertItems(
                listOf(
                    WorkItemEntity(
                        assetFp = fp,
                        node = AnalysisDag.EMBED_IMAGE,
                        nodeKey = key,
                        state = state,
                        skipReason = null,
                        attempts = 0,
                        crashes = 0,
                        leaseUntil = leaseUntil,
                        payloadRef = null,
                        outDigest = null,
                        rank = 0,
                        updatedAt = 0,
                    )
                )
            )
    }

    private fun vector(id: Long, value: Float = 0.0625f): Long {
        if (index.space() == null) index.bind(spaceA, spaceA)
        val seq = index.append(listOf(id), FloatArray(256) { value }, spaceA)
        index.flush()
        return seq
    }

    private suspend fun item(id: Long, fp: String = "fp$id") =
        ledger.get(ContentFp(fp), AnalysisDag.EMBED_IMAGE)!!
}
