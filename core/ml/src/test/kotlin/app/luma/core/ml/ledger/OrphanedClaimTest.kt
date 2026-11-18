package app.luma.core.ml.ledger

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.BulkItem
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.ml.scheduler.Seed
import app.luma.core.ml.scheduler.WallClock
import app.luma.core.ml.scheduler.WorkState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The certify quiesce contract, at the ledger: a claim is in flight only while its lease lives.
 * A `Running` row with an expired lease is reclaimable work, and a `Running` row at process
 * start belongs to a process that died. The Room ledger must agree with the scheduler's
 * `expiredLeasesAreReclaimed` rule, never invent inflight, and never burn an attempt on either
 * path.
 */
@RunWith(RobolectricTestRunner::class)
class OrphanedClaimTest {
    private lateinit var db: MlDatabase
    private lateinit var ledger: RoomWorkLedger

    /** Virtual epoch millis: claims expire by moving it, not by sleeping. */
    private var now = 1_000L
    private val wall = WallClock { now }

    @Before
    fun setUp() {
        db =
            Room.inMemoryDatabaseBuilder<MlDatabase>(RuntimeEnvironment.getApplication())
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        ledger = RoomWorkLedger(db, wall)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun aDeadProcessClaimIsReleasedOnStartup() = runBlocking {
        seeded()
        // The batch claimed, then the process was killed: no release, no commit.
        val items = ledger.claim(AnalysisDag.EMBED_IMAGE, 1, now + 60_000, now)
        assertEquals(1, items.size)
        assertEquals(1, ledger.runningImageCount())

        // A fresh process starts: nothing of its own is running, so every Running row is an
        // orphan. It must return them to Queued rather than read them as in flight.
        val released = ledger.releaseOrphanedClaims()
        assertEquals(1, released)
        assertEquals(0, ledger.runningImageCount())
        val row = ledger.get(ContentFp("fp1"), AnalysisDag.EMBED_IMAGE)!!
        assertEquals(WorkState.Queued, row.state)
        assertEquals(0, row.attempts)
        assertEquals(0, row.leaseUntilMillis)
    }

    @Test
    fun anExpiredLeaseIsNotInflightAndIsReclaimed() = runBlocking {
        seeded()
        ledger.claim(AnalysisDag.EMBED_IMAGE, 1, now + 60_000, now)
        now += 60_001

        // The same rule the claim query applies: an expired lease is work, not a writer.
        assertEquals(0, ledger.runningImageCount())
        val reclaimed = ledger.reclaimExpiredLeases(AnalysisDag.EMBED_IMAGE)
        assertEquals(1, reclaimed)
        assertEquals(WorkState.Queued, ledger.get(ContentFp("fp1"), AnalysisDag.EMBED_IMAGE)!!.state)
        assertEquals(0, ledger.get(ContentFp("fp1"), AnalysisDag.EMBED_IMAGE)!!.attempts)
    }

    @Test
    fun aLiveLeaseStaysInflightAndIsNotReclaimed() = runBlocking {
        seeded()
        ledger.claim(AnalysisDag.EMBED_IMAGE, 1, now + 60_000, now)

        assertEquals(1, ledger.runningImageCount())
        assertEquals(0, ledger.reclaimExpiredLeases(AnalysisDag.EMBED_IMAGE))
        assertEquals(WorkState.Running, ledger.get(ContentFp("fp1"), AnalysisDag.EMBED_IMAGE)!!.state)
    }

    @Test
    fun theExpiredClaimIsStillReclaimableByTheDrain() = runBlocking {
        seeded()
        ledger.claim(AnalysisDag.EMBED_IMAGE, 1, now + 60_000, now)
        now += 60_001

        // The untouched scheduler rule: an expired Running row claims again (attempts intact).
        val reclaimed = ledger.claim(AnalysisDag.EMBED_IMAGE, 1, now + 60_000, now)
        assertEquals(1, reclaimed.size)
        assertEquals(0, ledger.get(ContentFp("fp1"), AnalysisDag.EMBED_IMAGE)!!.attempts)
    }

    @Test
    fun startupReleaseTouchesOnlyRunningRows() = runBlocking {
        seeded()
        ledger.claim(AnalysisDag.EMBED_IMAGE, 1, now + 60_000, now)
        seeded(node = AnalysisDag.EMBED_FACES, fp = "fp1")
        ledger.claim(AnalysisDag.EMBED_FACES, 1, now + 60_000, now)
        ledger.complete(
            listOf(
                app.luma.core.ml.scheduler.Completion(
                    ContentFp("fp1"),
                    AnalysisDag.EMBED_FACES,
                    "key",
                    1,
                    "digest",
                )
            )
        )

        // One pass settles every node's orphans; a Done row keeps its evidence.
        assertEquals(1, ledger.releaseOrphanedClaims())
        assertEquals(WorkState.Queued, ledger.get(ContentFp("fp1"), AnalysisDag.EMBED_IMAGE)!!.state)
        assertEquals(WorkState.Done, ledger.get(ContentFp("fp1"), AnalysisDag.EMBED_FACES)!!.state)
    }

    private suspend fun seeded(node: String = AnalysisDag.EMBED_IMAGE, fp: String = "fp1") {
        ledger.upsertAssets(listOf(BulkItem(ref(), 1)))
        ledger.setFingerprint(AssetId(1), 1, ContentFp(fp))
        ledger.seed(listOf(Seed(ContentFp(fp), node, "key", 1)))
    }

    private fun ref() =
        AssetRef(
            AssetId(1),
            "content://1",
            1,
            10,
            0,
            0,
            "image/jpeg",
            null,
            false,
            100,
            100,
            likelyText = false,
        )
}
