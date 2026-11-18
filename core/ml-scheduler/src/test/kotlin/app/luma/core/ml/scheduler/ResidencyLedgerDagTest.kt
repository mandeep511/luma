package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.scheduler.fake.Burner
import app.luma.core.ml.scheduler.fake.FakeModelHost
import app.luma.core.ml.scheduler.fake.FakeModels
import app.luma.core.model.IndexSpace
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResidencyManagerTest {
    private val mb = 1024L * 1024L
    private var now = 0L
    private val clock = MonoClock { now }

    private fun manager(budget: Long, singleHeavy: Boolean = false): ResidencyManager {
        val m =
            ResidencyManager(FakeModelHost(Burner.Delay), UsePredictor(clock), budget, singleHeavy)
        m.register(costedDescriptor("a", 500))
        m.register(costedDescriptor("b", 20))
        m.register(costedDescriptor("c", 20))
        return m
    }

    // These models differ in the cost of recreating Hot state, the actual eviction step.
    private fun costedDescriptor(id: String, loadMs: Long): ModelDescriptor {
        val descriptor = FakeModels.descriptor(ModelId(id), 400, Lane.CpuLittle, loadMs)
        descriptor.climbNanos[ResidencyLevel.AccelResident.ordinal] = loadMs * 1_000_000L
        return descriptor
    }

    private fun climb(m: ResidencyManager, id: String) {
        val model = ModelId(id)
        while (m.levelOf(model) != ResidencyLevel.Hot) {
            val next = ResidencyLevel.entries[m.levelOf(model).ordinal + 1]
            assertEquals(
                Reservation.Granted,
                m.reserve(model, next, now, interactive = false, hintOnly = false),
            )
            m.commitUp(model, next)
        }
    }

    @Test
    fun evictsTheCheapestToReloadFirst() {
        val m = manager(900 * mb)
        climb(m, "a")
        climb(m, "b")
        // c needs room: b reloads in 20 ms, a in 500 ms -> b goes first (same P(use), same bytes).
        climb(m, "c")
        assertTrue(m.levelOf(ModelId("b")).ordinal < ResidencyLevel.Hot.ordinal)
        assertEquals(ResidencyLevel.Hot, m.levelOf(ModelId("a")))
        assertTrue(m.usedBytes() <= 900 * mb)
    }

    @Test
    fun pinnedModelsAreNeverEvicted() {
        val m = manager(500 * mb)
        climb(m, "a")
        val lease = m.pin(ModelId("a"))
        val r =
            m.reserve(
                ModelId("b"),
                ResidencyLevel.Mapped,
                now,
                interactive = false,
                hintOnly = false,
            )
        assertEquals(Reservation.Granted, r) // Mapped b fits next to Hot a? 400 + 100 = 500
        m.commitUp(ModelId("b"), ResidencyLevel.Mapped)
        val r2 =
            m.reserve(
                ModelId("b"),
                ResidencyLevel.Prepared,
                now,
                interactive = true,
                hintOnly = false,
            )
        assertTrue(r2 is Reservation.NoRoom)
        assertTrue("C0 asks the holder to checkpoint", lease.revokeRequested)
        assertEquals(ResidencyLevel.Hot, m.levelOf(ModelId("a")))
        lease.close()
        assertEquals(
            Reservation.Granted,
            m.reserve(
                ModelId("b"),
                ResidencyLevel.Prepared,
                now,
                interactive = true,
                hintOnly = false,
            ),
        )
    }

    @Test
    fun hintsNeverForceOverBudget() {
        val m = manager(450 * mb)
        climb(m, "a")
        m.pin(ModelId("a"))
        val r =
            m.reserve(
                ModelId("c"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = true,
            )
        assertTrue(r is Reservation.NoRoom)
    }

    @Test
    fun singleHeavyModeKeepsOneHeavyModelAboveMapped() {
        val m = manager(10_000 * mb, singleHeavy = true)
        climb(m, "a")
        climb(m, "b")
        assertEquals(ResidencyLevel.Mapped, m.levelOf(ModelId("a")))
        assertEquals(ResidencyLevel.Hot, m.levelOf(ModelId("b")))
    }

    // ---------------------------------------------------------------- 18 November 2026 stall

    /** The drain's engine outranks every other bulk model while its work is queued. */
    private fun drainManager(singleHeavy: Boolean): ResidencyManager {
        val m =
            ResidencyManager(FakeModelHost(Burner.Delay), UsePredictor(clock), 500 * mb, singleHeavy)
        m.register(FakeModels.descriptor(ModelId("engine"), 400, Lane.CpuLittle, priority = 1))
        m.register(FakeModels.descriptor(ModelId("face"), 300, Lane.CpuLittle))
        return m
    }

    @Test
    fun bulkClimbParksBehindTheDrainEngineWhileBulkWorkIsQueued() {
        val m = drainManager(singleHeavy = false)
        climb(m, "engine")
        m.setBulkInterest(ModelId("engine"), 5) // queued embed.image rows
        val r =
            m.reserve(
                ModelId("face"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            )
        assertTrue(r is Reservation.NoRoom)
        assertEquals("drain-priority(engine)", (r as Reservation.NoRoom).reason)
        assertEquals(ResidencyLevel.Hot, m.levelOf(ModelId("engine")))
        // The drain finished: no queued work and no pin, so the climb may take the memory.
        m.setBulkInterest(ModelId("engine"), 0)
        assertEquals(
            Reservation.Granted,
            m.reserve(
                ModelId("face"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            ),
        )
        assertTrue(m.levelOf(ModelId("engine")).ordinal < ResidencyLevel.Hot.ordinal)
    }

    @Test
    fun singleHeavyParksALowerPriorityClimbBehindTheDrainEngine() {
        val m = ResidencyManager(
            FakeModelHost(Burner.Delay),
            UsePredictor(clock),
            10_000 * mb,
            singleHeavy = true,
        )
        m.register(FakeModels.descriptor(ModelId("engine"), 400, Lane.CpuLittle, priority = 1))
        m.register(FakeModels.descriptor(ModelId("face"), 300, Lane.CpuLittle))
        climb(m, "engine")
        m.setBulkInterest(ModelId("engine"), 3)
        val r =
            m.reserve(
                ModelId("face"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            )
        assertTrue(r is Reservation.NoRoom)
        assertEquals("drain-priority(engine)", (r as Reservation.NoRoom).reason)
        assertEquals(ResidencyLevel.Hot, m.levelOf(ModelId("engine")))
        m.setBulkInterest(ModelId("engine"), 0)
        assertEquals(
            Reservation.Granted,
            m.reserve(
                ModelId("face"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            ),
        )
        assertEquals(ResidencyLevel.Mapped, m.levelOf(ModelId("engine")))
    }

    @Test
    fun singleHeavyPinnedVictimYieldsToTheHigherPriorityClimb() {
        val m = ResidencyManager(
            FakeModelHost(Burner.Delay),
            UsePredictor(clock),
            10_000 * mb,
            singleHeavy = true,
        )
        m.register(FakeModels.descriptor(ModelId("engine"), 400, Lane.CpuLittle, priority = 1))
        m.register(FakeModels.descriptor(ModelId("objects"), 300, Lane.CpuLittle))
        // The lower-priority model is mid-batch: Hot and pinned.
        climb(m, "objects")
        val holder = m.pin(ModelId("objects"))
        m.setBulkInterest(ModelId("engine"), 9)
        val r =
            m.reserve(
                ModelId("engine"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            )
        // The drain's climb is refused for now, but it asked the holder to checkpoint…
        assertTrue(r is Reservation.NoRoom)
        assertEquals("pinned(objects)", (r as Reservation.NoRoom).reason)
        assertTrue("the drain asks a lower-priority holder to yield", holder.revokeRequested)
        // …and once the holder releases, the climb takes the single heavy slot.
        holder.close()
        assertEquals(
            Reservation.Granted,
            m.reserve(
                ModelId("engine"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            ),
        )
        assertEquals(ResidencyLevel.Mapped, m.levelOf(ModelId("objects")))
    }

    @Test
    fun interactiveClimbsIgnoreDrainPriority() {
        val m = drainManager(singleHeavy = false)
        climb(m, "engine")
        m.setBulkInterest(ModelId("engine"), 5)
        // A query the user is waiting for outranks the drain: it may take the memory.
        assertEquals(
            Reservation.Granted,
            m.reserve(
                ModelId("face"),
                ResidencyLevel.Prepared,
                now,
                interactive = true,
                hintOnly = false,
            ),
        )
        assertTrue(m.levelOf(ModelId("engine")).ordinal < ResidencyLevel.Hot.ordinal)
    }

    @Test
    fun budgetFormula() {
        val r = MemoryReading(totalMem = 12_000 * mb, availMem = 6_000 * mb, threshold = 500 * mb)
        assertEquals(1_800 * mb, MemoryBudget.compute(r))
        val tight =
            MemoryReading(
                totalMem = 4_000 * mb,
                availMem = 900 * mb,
                threshold = 300 * mb,
                lmkPenalty = 0.7f,
            )
        // dynamic = 900 - 300 - 200 - 90 = 310 MB < 320 MB tier cap, x 0.7
        assertEquals((310 * mb * 0.7f).toLong(), MemoryBudget.compute(tight))
    }
}

class LedgerTest {
    private val ledger = InMemoryLedger()

    private suspend fun fingerprinted(id: Long, fp: String): ContentFp {
        ledger.upsertAssets(listOf(app.luma.core.ml.api.BulkItem(Harness.ref(id), id.toInt())))
        val f = ContentFp(fp)
        ledger.setFingerprint(AssetId(id), 1, f)
        return f
    }

    @Test
    fun seedIsIdempotentAndKeyChangeRequeues() = runTest {
        val fp = fingerprinted(1, "aa")
        ledger.seed(listOf(Seed(fp, "embed.image", "k1", 1)))
        val c = ledger.claim("embed.image", 10, 60_000, 0)
        assertEquals(1, c.size)
        ledger.complete(listOf(Completion(fp, "embed.image", "k1", 5, "d")))
        ledger.seed(listOf(Seed(fp, "embed.image", "k1", 1)))
        assertEquals(WorkState.Done, ledger.get(fp, "embed.image")!!.state)
        ledger.seed(listOf(Seed(fp, "embed.image", "k2", 1)))
        assertEquals(WorkState.Queued, ledger.get(fp, "embed.image")!!.state)
    }

    @Test
    fun expiredLeasesAreReclaimed() = runTest {
        val fp = fingerprinted(1, "aa")
        ledger.seed(listOf(Seed(fp, "n", "k", 1)))
        assertEquals(1, ledger.claim("n", 1, leaseUntilMillis = 1_000, nowMillis = 0).size)
        assertEquals(0, ledger.claim("n", 1, 61_000, nowMillis = 500).size)
        assertEquals(1, ledger.claim("n", 1, 61_000, nowMillis = 1_000).size)
    }

    @Test
    fun crashesQuarantineAndAttemptsFail() = runTest {
        val a = fingerprinted(1, "aa")
        val b = fingerprinted(2, "bb")
        ledger.seed(listOf(Seed(a, "n", "k", 1), Seed(b, "n", "k", 2)))
        assertEquals(WorkState.Queued, ledger.fail(a, "n", crashAttributed = true))
        assertEquals(WorkState.Quarantined, ledger.fail(a, "n", crashAttributed = true))
        assertEquals(WorkState.Queued, ledger.fail(b, "n", crashAttributed = false))
        assertEquals(WorkState.Queued, ledger.fail(b, "n", crashAttributed = false))
        assertEquals(WorkState.Failed, ledger.fail(b, "n", crashAttributed = false))
        val cov = ledger.coverage("n")
        assertEquals(2, cov.failed)
        assertEquals(0, ledger.claim("n", 10, 60_000, 0).size)
    }

    @Test
    fun sameBytesTwoPathsShareResults() = runTest {
        val fp = fingerprinted(1, "same")
        fingerprinted(2, "same")
        ledger.seed(listOf(Seed(fp, "n", "k", 1)))
        val c = ledger.claim("n", 10, 60_000, 0).single()
        assertEquals(listOf(1L, 2L), c.assetIds.sorted())
        ledger.complete(listOf(Completion(fp, "n", "k", 1, "d")))
        assertEquals(2, ledger.coverage("n").done)
    }

    @Test
    fun skippedWorkIsResolvedButNeverDone() = runTest {
        val a = fingerprinted(1, "aa")
        val b = fingerprinted(2, "bb")
        ledger.seed(listOf(Seed(a, "n", "k", 1), Seed(b, "n", "k", 2)))
        ledger.complete(listOf(Completion(a, "n", "k", 5, "d")))
        ledger.skip(b, "n", "k", SkipReasons.MODEL_ABSENT)

        val cov = ledger.coverage("n")
        assertEquals(1, cov.done) // only real inference output
        assertEquals(1, cov.skipped) // never counted as done
        assertEquals(0, cov.failed)
        assertEquals(2, cov.total)
        assertEquals(2, cov.resolved)
        assertEquals(1, cov.skippedByReason[SkipReasons.MODEL_ABSENT])
        assertEquals(0, cov.pending)
    }

    @Test
    fun requeueReArmsOnlyModelAbsentSkips() = runTest {
        val a = fingerprinted(1, "aa")
        val b = fingerprinted(2, "bb")
        ledger.seed(listOf(Seed(a, "n", "k", 1), Seed(b, "n", "k", 2)))
        ledger.skip(a, "n", "k", SkipReasons.MODEL_ABSENT)
        ledger.skip(b, "n", "k", SkipReasons.NOT_TEXTY)

        assertEquals(1, ledger.requeueSkipped("n", setOf(SkipReasons.MODEL_ABSENT)))
        assertEquals(WorkState.Queued, ledger.get(a, "n")!!.state)
        assertNull(ledger.get(a, "n")!!.skipReason)
        // An intentional gate skip keeps its reason forever.
        assertEquals(WorkState.Skipped, ledger.get(b, "n")!!.state)
        assertEquals(SkipReasons.NOT_TEXTY, ledger.get(b, "n")!!.skipReason)
    }
}

class DagTest {
    private var faceVersion = "yunet@1"
    private val dag =
        AnalysisDag.standard(
            setOf(AnalysisDag.EMBED_IMAGE, AnalysisDag.DETECT_FACES, AnalysisDag.EMBED_FACES)
        ) { id ->
            if (id.value == "detector.face") faceVersion else "v1"
        }
    private val fp = ContentFp("ff")

    @Test
    fun rootsFollowSpaces() {
        val roots = dag.rootSeeds(fp, 0, setOf(IndexSpace.Faces)).map { it.node }
        assertEquals(listOf(AnalysisDag.DETECT_FACES), roots)
        assertTrue(dag.rootSeeds(fp, 0, setOf(IndexSpace.Text)).isEmpty()) // no OCR executor
    }

    @Test
    fun gateSkipsAndEarlyCutoffKeepsDownstreamKeys() = runTest {
        val none =
            dag.onComplete(
                fp,
                AnalysisDag.DETECT_FACES,
                NodeOutput(null, "d0", mapOf("faces" to 0)),
                0,
            ) { _, _ ->
                null
            }
        assertTrue(none.seeds.isEmpty())
        assertEquals("no_faces", none.skips.single().second)

        val out = NodeOutput(null, "boxes-digest", mapOf("faces" to 2))
        val k1 =
            dag.onComplete(fp, AnalysisDag.DETECT_FACES, out, 0) { _, _ -> null }
                .seeds
                .single()
                .nodeKey
        // Detector upgrade: its own key changes...
        val before = dag.rootSeeds(fp, 0, setOf(IndexSpace.Faces)).single().nodeKey
        faceVersion = "yunet@2"
        val after = dag.rootSeeds(fp, 0, setOf(IndexSpace.Faces)).single().nodeKey
        assertNotEquals(before, after)
        // ...but an identical output digest leaves the face-embedding key (and result) untouched.
        val k2 =
            dag.onComplete(fp, AnalysisDag.DETECT_FACES, out, 0) { _, _ -> null }
                .seeds
                .single()
                .nodeKey
        assertEquals(k1, k2)
    }

    @Test
    fun factsRoundTrip() {
        val o = NodeOutput(3, "abc", mapOf("faces" to 2, "texty" to 1))
        val enc = o.encode()
        assertEquals("abc", NodeOutput.decodeDigest(enc))
        assertEquals(mapOf("faces" to 2, "texty" to 1), NodeOutput.decodeFacts(enc))
        assertNull(NodeOutput.decodeDigest(null))
    }

    @Test
    fun decodeCacheReleasesAfterLastConsumer() {
        val released = ArrayList<String>()
        val cache = DecodeCache<String>(100) { released += it }
        cache.put("a", "bufA", 60, consumers = 2)
        cache.done("a")
        assertTrue(released.isEmpty())
        cache.done("a")
        assertEquals(listOf("bufA"), released)
        assertTrue("no consumers: never held", !cache.put("b", "bufB", 10, consumers = 0))
    }
}
