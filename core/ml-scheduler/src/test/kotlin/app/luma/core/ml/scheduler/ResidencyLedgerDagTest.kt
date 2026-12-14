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

    @Test
    fun dependentStagesCanClimbTogetherUnderSingleHeavyPolicy() {
        val m = ResidencyManager(FakeModelHost(Burner.Delay), UsePredictor(clock), 120 * mb, true)
        for (name in listOf("det", "rec")) {
            val d = FakeModels.descriptor(ModelId(name), 48, Lane.CpuLittle)
            m.register(ModelDescriptor(d.id, d.version, d.bytesAt, d.climbNanos, d.lane, residencyGroup = "ocr"))
        }
        climb(m, "det")
        val lease = m.pin(ModelId("det"))
        try {
            climb(m, "rec")
            assertEquals(96 * mb, m.usedBytes())
        } finally {
            lease.close()
        }
    }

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
            ResidencyManager(
                FakeModelHost(Burner.Delay),
                UsePredictor(clock),
                500 * mb,
                singleHeavy,
            )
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
        val m =
            ResidencyManager(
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
        val m =
            ResidencyManager(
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

    // ------------------------------------------------------ 19 November 2026 lane share

    /** The drain's engine outranks the face lane, but only for one stated interval at a time. */
    private fun sharedManager(
        intervalNanos: Long,
        singleHeavy: Boolean = false,
    ): ResidencyManager {
        val m =
            ResidencyManager(
                FakeModelHost(Burner.Delay),
                UsePredictor(clock),
                500 * mb,
                singleHeavy,
                laneShareIntervalNanos = intervalNanos,
            )
        m.register(FakeModels.descriptor(ModelId("engine"), 400, Lane.CpuLittle, priority = 1))
        m.register(FakeModels.descriptor(ModelId("face"), 300, Lane.CpuLittle))
        return m
    }

    private fun reserveFace(m: ResidencyManager, interactive: Boolean = false): Reservation =
        m.reserve(
            ModelId("face"),
            ResidencyLevel.Prepared,
            now,
            interactive = interactive,
            hintOnly = false,
        )

    @Test
    fun theDrainYieldsItsLaneOnceTheFloorLapses() {
        val interval = 60 * SEC
        val m = sharedManager(interval)
        climb(m, "engine")
        m.setBulkInterest(ModelId("engine"), 5)
        // The first park starts the floor clock; a minute less is still the drain's lane.
        assertEquals("drain-priority(engine)", (reserveFace(m) as Reservation.NoRoom).reason)
        now += interval - SEC
        assertEquals("drain-priority(engine)", (reserveFace(m) as Reservation.NoRoom).reason)
        assertEquals(ResidencyLevel.Hot, m.levelOf(ModelId("engine")))
        // Past the floor: one slice. The engine becomes a plain victim and steps down.
        now += 2 * SEC
        assertEquals(Reservation.Granted, reserveFace(m))
        assertTrue(m.levelOf(ModelId("engine")).ordinal < ResidencyLevel.Hot.ordinal)
        assertTrue(
            "the slice is leased for a bounded time",
            m.laneLeaseRemainingNanos(ModelId("engine"), now) > 0,
        )
    }

    @Test
    fun theYieldedHolderStandsDownUntilTheSliceExpires() {
        val m = sharedManager(SEC)
        climb(m, "engine")
        m.setBulkInterest(ModelId("engine"), 5)
        assertEquals("drain-priority(engine)", (reserveFace(m) as Reservation.NoRoom).reason)
        now += 2 * SEC
        assertEquals(Reservation.Granted, reserveFace(m))
        m.commitUp(ModelId("face"), ResidencyLevel.Prepared)
        assertTrue(m.levelOf(ModelId("engine")).ordinal < ResidencyLevel.Hot.ordinal)
        assertTrue(m.laneLeaseRemainingNanos(ModelId("engine"), now) > 0)
        // The holder's own bulk climb is refused for the whole slice — the slice is uncontested.
        val r =
            m.reserve(
                ModelId("engine"),
                ResidencyLevel.Hot,
                now,
                interactive = false,
                hintOnly = false,
            )
        assertEquals("lane-shared(engine)", (r as Reservation.NoRoom).reason)
        now += 45 * SEC + 2 * SEC
        assertEquals(
            "the lane returns when the slice ends",
            Reservation.Granted,
            m.reserve(
                ModelId("engine"),
                ResidencyLevel.Hot,
                now,
                interactive = false,
                hintOnly = false,
            ),
        )
    }

    @Test
    fun aYieldRestartsTheFloorSoClimbsCannotPingPong() {
        val interval = 60 * SEC
        val m = sharedManager(interval)
        climb(m, "engine")
        m.setBulkInterest(ModelId("engine"), 5)
        assertEquals("drain-priority(engine)", (reserveFace(m) as Reservation.NoRoom).reason)
        now += interval + SEC
        assertEquals("the first slice is granted", Reservation.Granted, reserveFace(m))
        m.commitUp(ModelId("face"), ResidencyLevel.Prepared)
        now += 45 * SEC + SEC // slice over: the drain re-climbs and re-arms its queued work
        climb(m, "engine")
        m.setBulkInterest(ModelId("engine"), 9)
        assertEquals(
            "no second slice inside one interval",
            "drain-priority(engine)",
            (reserveFace(m) as Reservation.NoRoom).reason,
        )
        now += interval
        assertEquals("the next slice arrives on schedule", Reservation.Granted, reserveFace(m))
    }

    @Test
    fun aPinnedDrainIsAskedToCheckpointWhenTheFloorLapses() {
        val m = sharedManager(SEC)
        climb(m, "engine")
        m.setBulkInterest(ModelId("engine"), 5)
        val holder = m.pin(ModelId("engine"))
        assertEquals("drain-priority(engine)", (reserveFace(m) as Reservation.NoRoom).reason)
        now += 2 * SEC
        // The grant revokes the holder's batch; the climb waits on the boundary, transiently.
        val r = reserveFace(m)
        assertTrue(r is Reservation.NoRoom)
        assertEquals("pinned(engine)", (r as Reservation.NoRoom).reason)
        assertTrue("the yielded holder was asked to checkpoint", holder.revokeRequested)
        assertTrue(m.laneLeaseRemainingNanos(ModelId("engine"), now) > 0)
        holder.close()
        assertEquals(Reservation.Granted, reserveFace(m))
        assertTrue(m.levelOf(ModelId("engine")).ordinal < ResidencyLevel.Hot.ordinal)
    }

    @Test
    fun theFloorIsDemandDrivenItStartsAtTheFirstParkNotAtProtection() {
        val m = sharedManager(SEC)
        climb(m, "engine")
        m.setBulkInterest(ModelId("engine"), 5)
        // The engine has been protected for a long time, but nobody asked for the lane until now.
        now += 10 * 60 * SEC
        assertEquals(
            "protection alone does not grant a slice",
            "drain-priority(engine)",
            (reserveFace(m) as Reservation.NoRoom).reason,
        )
        now += 2 * SEC
        assertEquals(
            "the slice comes one interval after the first park",
            Reservation.Granted,
            reserveFace(m),
        )
    }

    @Test
    fun interactiveClimbsTakeAYieldedLaneAnyway() {
        val m = sharedManager(SEC)
        climb(m, "engine")
        m.setBulkInterest(ModelId("engine"), 5)
        assertEquals("drain-priority(engine)", (reserveFace(m) as Reservation.NoRoom).reason)
        now += 2 * SEC
        assertEquals(Reservation.Granted, reserveFace(m))
        climb(m, "face")
        // A face slice is leased, but the user always wins: C0 is never told to stand down.
        assertEquals(
            Reservation.Granted,
            m.reserve(
                ModelId("engine"),
                ResidencyLevel.Prepared,
                now,
                interactive = true,
                hintOnly = false,
            ),
        )
    }

    @Test
    fun aPinnedLowerPriorityHolderIsNamedNotNoVictim() {
        // The drain's own re-climb against a lower-priority holder mid-slice: the park line must
        // name the holder (a transient wait), not the old dishonest "no-victim".
        val m =
            ResidencyManager(
                FakeModelHost(Burner.Delay),
                UsePredictor(clock),
                400 * mb,
                singleHeavy = false,
            )
        m.register(FakeModels.descriptor(ModelId("engine"), 400, Lane.CpuLittle, priority = 1))
        m.register(FakeModels.descriptor(ModelId("face"), 300, Lane.CpuLittle))
        climb(m, "face")
        val holder = m.pin(ModelId("face"))
        assertEquals(
            Reservation.Granted,
            m.reserve(
                ModelId("engine"),
                ResidencyLevel.Mapped,
                now,
                interactive = false,
                hintOnly = false,
            ),
        )
        m.commitUp(ModelId("engine"), ResidencyLevel.Mapped)
        val r =
            m.reserve(
                ModelId("engine"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            )
        assertTrue(r is Reservation.NoRoom)
        assertEquals("pinned(face)", (r as Reservation.NoRoom).reason)
        assertTrue("the drain asks the holder to end its batch", holder.revokeRequested)
        holder.close()
        assertEquals(
            "once the boundary lands the drain re-climbs",
            Reservation.Granted,
            m.reserve(
                ModelId("engine"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            ),
        )
        assertTrue(m.levelOf(ModelId("face")).ordinal < ResidencyLevel.Hot.ordinal)
    }

    @Test
    fun aSmallClimbRidesAlongWhenProtectionAloneFillsTheBudget() {
        // The measured device state (19 November 2026): the drain's engine climbed while the
        // budget was healthy, then the live budget collapsed to 392 MB below the engine's own
        // declared bytes — usedBytes alone exceeded it, so every further climb, even the 8 MB
        // detector's 1 MB step, found no victim and parked with drain-priority for days.
        val m =
            ResidencyManager(
                FakeModelHost(Burner.Delay),
                UsePredictor(clock),
                900 * mb,
                laneShareIntervalNanos = 15 * 60 * SEC,
            )
        m.register(FakeModels.descriptor(ModelId("engine"), 700, Lane.CpuBig, priority = 1))
        m.register(FakeModels.descriptor(ModelId("detect"), 8, Lane.CpuLittle))
        m.register(FakeModels.descriptor(ModelId("heavy"), 480, Lane.CpuBig))
        climb(m, "engine")
        // The measured collapse: LMK penalty and falling availMem during the drain.
        m.updateBudget(392 * mb)
        m.setBulkInterest(ModelId("engine"), 20_000)
        // A heavy climb still parks: it would have to take the engine's memory.
        val heavy =
            m.reserve(
                ModelId("heavy"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            )
        assertEquals("drain-priority(engine)", (heavy as Reservation.NoRoom).reason)
        // The small detector rides along — no eviction, no park, and no slice spent on it.
        val small =
            m.reserve(
                ModelId("detect"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            )
        assertEquals("the small climb is co-admitted", Reservation.Granted, small)
        assertEquals("the engine keeps its lane", ResidencyLevel.Hot, m.levelOf(ModelId("engine")))
        assertEquals(
            "no slice was granted to anyone",
            0L,
            m.laneLeaseRemainingNanos(ModelId("engine"), now),
        )
    }

    @Test
    fun aClimbThatFitsNeverGrantsASlice() {
        // The preamble stays grant-free: a climb that fits must not consume the lane-share
        // floor, or a small model's routine climb would evict the engine for room it never
        // needed — and every slice would go to whoever claims first, not who was starved.
        val m =
            ResidencyManager(
                FakeModelHost(Burner.Delay),
                UsePredictor(clock),
                500 * mb,
                laneShareIntervalNanos = SEC,
            )
        m.register(FakeModels.descriptor(ModelId("engine"), 400, Lane.CpuBig, priority = 1))
        m.register(FakeModels.descriptor(ModelId("face"), 300, Lane.CpuBig))
        m.register(FakeModels.descriptor(ModelId("detect"), 8, Lane.CpuLittle))
        climb(m, "engine")
        m.setBulkInterest(ModelId("engine"), 5)
        // The face climb parks: 400 + 225 (Prepared) does not fit 500.
        assertEquals(
            "drain-priority(engine)",
            (m.reserve(
                    ModelId("face"),
                    ResidencyLevel.Prepared,
                    now,
                    interactive = false,
                    hintOnly = false,
                ) as Reservation.NoRoom)
                .reason,
        )
        now += 60 * SEC // the floor has long lapsed for the parked face climb
        // The small detector fits outright; it must neither park nor trigger a slice.
        assertEquals(
            Reservation.Granted,
            m.reserve(
                ModelId("detect"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            ),
        )
        assertEquals("the engine keeps its lane", ResidencyLevel.Hot, m.levelOf(ModelId("engine")))
        assertEquals("no slice was granted", 0L, m.laneLeaseRemainingNanos(ModelId("engine"), now))
    }

    // ------------------------------------------- the majority regime (owner, 19 Nov)

    /**
     * engine=2 (the drain), people=1, objects=0 — the shipped ranking. Climbs under a healthy
     * budget, then collapses it to the measured 392 MB so protection, not arithmetic, owns it.
     */
    private fun rankedManager(
        intervalNanos: Long,
        drainFloorNanos: Long,
        majoritySliceNanos: Long,
        majorityPendingRows: Int = 100,
    ): ResidencyManager {
        val m =
            ResidencyManager(
                FakeModelHost(Burner.Delay),
                UsePredictor(clock),
                900 * mb,
                laneShareIntervalNanos = intervalNanos,
                laneSliceNanos = SEC,
                drainFloorNanos = drainFloorNanos,
                majoritySliceNanos = majoritySliceNanos,
                majorityPendingRows = majorityPendingRows,
            )
        m.register(FakeModels.descriptor(ModelId("engine"), 700, Lane.CpuBig, priority = 2))
        m.register(FakeModels.descriptor(ModelId("people"), 480, Lane.CpuBig, priority = 1))
        m.register(FakeModels.descriptor(ModelId("objects"), 448, Lane.CpuBig, priority = 0))
        climb(m, "engine")
        m.updateBudget(614 * mb)
        m.setBulkInterest(ModelId("engine"), 20_000)
        return m
    }

    @Test
    fun aDeepFaceLaneGetsMajoritySlicesPerDrainFrame() {
        val m = rankedManager(SEC, drainFloorNanos = 3 * SEC, majoritySliceNanos = 7 * SEC)
        m.setBulkInterest(ModelId("people"), 500)
        // The people climb parks (drain-priority) and starts the frame clock.
        assertEquals(
            "drain-priority(engine)",
            (m.reserve(
                    ModelId("people"),
                    ResidencyLevel.Prepared,
                    now,
                    interactive = false,
                    hintOnly = false,
                ) as Reservation.NoRoom)
                .reason,
        )
        now += 4 * SEC // past the 3 s drain floor
        assertEquals(
            "the deep lane takes its majority slice",
            Reservation.Granted,
            m.reserve(
                ModelId("people"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            ),
        )
        assertTrue(m.levelOf(ModelId("engine")).ordinal < ResidencyLevel.Hot.ordinal)
        assertEquals(
            "the slice is the stated majority length, not the starvation floor",
            7 * SEC,
            m.laneLeaseRemainingNanos(ModelId("engine"), now),
        )
        // The drain's re-climb parks for the whole majority slice — its frame is the guarantee,
        // and the frame restarts only when the slice ends.
        assertEquals(
            "lane-shared(engine)",
            (m.reserve(
                    ModelId("engine"),
                    ResidencyLevel.Hot,
                    now,
                    interactive = false,
                    hintOnly = false,
                ) as Reservation.NoRoom)
                .reason,
        )
        now += 7 * SEC
        assertEquals(
            "the lane returns to the drain after the slice",
            Reservation.Granted,
            m.reserve(
                ModelId("engine"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            ),
        )
    }

    @Test
    fun yieldedTimeDoesNotConsumeTheNextImageWindow() {
        val m = rankedManager(SEC, drainFloorNanos = 3 * SEC, majoritySliceNanos = 7 * SEC)
        val people = ModelId("people")
        m.setBulkInterest(people, 500)
        fun request() = m.reserve(people, ResidencyLevel.Prepared, now, false, false)
        assertTrue(request() is Reservation.NoRoom)
        now += 4 * SEC
        assertEquals(Reservation.Granted, request())
        m.commitUp(people, ResidencyLevel.Prepared)
        now += 7 * SEC
        m.updateBudget(800 * mb)
        climb(m, "engine")
        assertTrue(request() is Reservation.NoRoom)
    }

    @Test
    fun aDeepLaneBelowPeopleWaitsForItsMajorityTurn() {
        val m = rankedManager(SEC, drainFloorNanos = 3 * SEC, majoritySliceNanos = 7 * SEC)
        m.setBulkInterest(ModelId("people"), 500)
        m.setBulkInterest(ModelId("objects"), 500)
        // The people climb parks once (starting the frame clock)…
        m.reserve(
            ModelId("people"),
            ResidencyLevel.Prepared,
            now,
            interactive = false,
            hintOnly = false,
        )
        now += 4 * SEC
        // …so an equally deep but lower-ranked lane must NOT take the majority frame: its
        // refusal stays the honest park until the lane above it is done entirely.
        assertEquals(
            "drain-priority(engine)",
            (m.reserve(
                    ModelId("objects"),
                    ResidencyLevel.Prepared,
                    now,
                    interactive = false,
                    hintOnly = false,
                ) as Reservation.NoRoom)
                .reason,
        )
        assertEquals(
            "no slice leaked to the lower lane",
            0L,
            m.laneLeaseRemainingNanos(ModelId("engine"), now),
        )
        // The people lane takes the frame instead…
        assertEquals(
            Reservation.Granted,
            m.reserve(
                ModelId("people"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            ),
        )
        // …and only when people are finished does the objects lane earn its turn.
        m.setBulkInterest(ModelId("people"), 0)
        now += 7 * SEC + 4 * SEC
        assertEquals(
            "the next-deepest lane earns its turn",
            Reservation.Granted,
            m.reserve(
                ModelId("objects"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            ),
        )
    }

    @Test
    fun lowerPriorityDemandGetsAShortTurnEvenWithDeepPeopleDemand() {
        val m = rankedManager(15 * SEC, drainFloorNanos = 3 * SEC, majoritySliceNanos = 7 * SEC)
        val engine = ModelId("engine")
        val objects = ModelId("objects")
        m.setBulkInterest(ModelId("people"), 500)
        m.setBulkInterest(objects, 500)
        fun reserveObjects() =
            m.reserve(
                objects,
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            )
        assertEquals("drain-priority(engine)", (reserveObjects() as Reservation.NoRoom).reason)
        now += 14 * SEC
        assertEquals("drain-priority(engine)", (reserveObjects() as Reservation.NoRoom).reason)
        now += SEC
        assertEquals(Reservation.Granted, reserveObjects())
        assertEquals(SEC, m.laneLeaseRemainingNanos(engine, now))
    }

    @Test
    fun aShallowLaneKeepsTheStarvationFloorNotTheMajority() {
        val m = rankedManager(SEC, drainFloorNanos = 3 * SEC, majoritySliceNanos = 7 * SEC)
        m.setBulkInterest(ModelId("people"), 99) // below the 100-row majority threshold
        assertEquals(
            "drain-priority(engine)",
            (m.reserve(
                    ModelId("people"),
                    ResidencyLevel.Prepared,
                    now,
                    interactive = false,
                    hintOnly = false,
                ) as Reservation.NoRoom)
                .reason,
        )
        now += 4 * SEC // past the 3 s drain floor, but the lane is shallow
        assertEquals(
            "the shallow lane is granted only its starvation slice",
            Reservation.Granted,
            m.reserve(
                ModelId("people"),
                ResidencyLevel.Prepared,
                now,
                interactive = false,
                hintOnly = false,
            ),
        )
        assertEquals(
            "the slice is the 1 s starvation floor, not the 7 s majority",
            SEC,
            m.laneLeaseRemainingNanos(ModelId("engine"), now),
        )
    }

    @Test
    fun residentMemoryDoesNotGetChargedAgainAsMissingFreeMemory() {
        val cold = MemoryReading(12_000 * mb, 1_400 * mb, 300 * mb)
        val loaded = cold.copy(availMem = 900 * mb, processResidentBytes = 500 * mb)
        val coldBudget = MemoryBudget.compute(cold)
        val loadedBudget = MemoryBudget.compute(loaded, residentModelBytes = 500 * mb)
        assertTrue(loadedBudget >= coldBudget)
        assertTrue(loadedBudget >= 500 * mb)
        // An arena declaration alone is not evidence of resident pages.
        assertEquals(
            MemoryBudget.compute(loaded.copy(processResidentBytes = 0)),
            MemoryBudget.compute(
                loaded.copy(processResidentBytes = 0),
                residentModelBytes = 900 * mb,
            ),
        )
        // External pressure still forces reclamation below current model use.
        assertTrue(
            MemoryBudget.compute(loaded.copy(availMem = 300 * mb), residentModelBytes = 500 * mb) <
                500 * mb
        )
    }

    @Test
    fun smallEmbeddingQueueInheritsDeepUpstreamPeopleDemand() {
        val m = ResidencyManager(FakeModelHost(Burner.Delay), UsePredictor(clock), 110 * mb)
        fun register(id: String, size: Long, priority: Int, group: String? = null) {
            val d = FakeModels.descriptor(ModelId(id), size, Lane.CpuBig, priority = priority)
            m.register(
                ModelDescriptor(
                    d.id,
                    d.version,
                    d.bytesAt,
                    d.climbNanos,
                    d.lane,
                    d.small,
                    d.priority,
                    group,
                )
            )
        }
        register("engine", 100, 2)
        register("face", 100, 1, "people")
        register("detect", 8, 1, "people")
        register("object", 8, 0)
        m.commitUp(ModelId("engine"), ResidencyLevel.Hot)
        m.setBulkInterest(ModelId("engine"), 20_000)
        m.setBulkInterest(ModelId("face"), 305)
        m.setBulkInterest(ModelId("detect"), 22_000)
        assertTrue(
            m.reserve(
                ModelId("face"),
                ResidencyLevel.Prepared,
                0,
                interactive = false,
                hintOnly = false,
            ) is Reservation.NoRoom
        )
        assertEquals(
            Reservation.Granted,
            m.reserve(
                ModelId("face"),
                ResidencyLevel.Prepared,
                181 * SEC,
                interactive = false,
                hintOnly = false,
            ),
        )
        assertEquals(420 * SEC, m.laneLeaseRemainingNanos(ModelId("engine"), 181 * SEC))
        assertEquals(
            "lower-priority CPU work cannot steal the face slice",
            420 * SEC,
            m.laneLeaseRemainingNanos(ModelId("object"), 181 * SEC),
        )
        assertEquals(0L, m.laneLeaseRemainingNanos(ModelId("face"), 181 * SEC))
    }

    @Test
    fun anImpossibleHintDoesNotEvictAWorkingDetector() {
        val m = ResidencyManager(FakeModelHost(Burner.Delay), UsePredictor(clock), 300 * mb)
        m.register(FakeModels.descriptor(FakeModels.Text, 400, Lane.CpuBig))
        m.register(FakeModels.descriptor(FakeModels.Detector, 20, Lane.CpuLittle))
        m.commitUp(FakeModels.Text, ResidencyLevel.Prepared)
        m.commitUp(FakeModels.Detector, ResidencyLevel.Hot)
        m.hint(FakeModels.Text, now + SEC)
        assertTrue(
            m.reserve(FakeModels.Text, ResidencyLevel.Hot, now, false, true) is Reservation.NoRoom
        )
        assertEquals(
            "a hint that cannot fit must leave the detector warm",
            ResidencyLevel.Hot,
            m.levelOf(FakeModels.Detector),
        )
    }

    @Test
    fun concurrentLoadsCannotSpendTheSameHeadroom() {
        val m = manager(350 * mb)
        val a = ModelId("a")
        val b = ModelId("b")
        m.commitUp(a, ResidencyLevel.Mapped)
        m.commitUp(b, ResidencyLevel.Mapped)
        val pinA = m.pin(a)
        val pinB = m.pin(b)
        try {
            assertEquals(
                Reservation.Granted,
                m.reserve(a, ResidencyLevel.Prepared, now, false, false),
            )
            assertTrue(
                "the first uncommitted load already owns that memory",
                m.reserve(b, ResidencyLevel.Prepared, now, false, false) is Reservation.NoRoom,
            )
            m.cancelReservation(a, ResidencyLevel.Prepared)
            assertEquals(
                Reservation.Granted,
                m.reserve(b, ResidencyLevel.Prepared, now, false, false),
            )
            m.commitUp(b, ResidencyLevel.Prepared)
            assertTrue(m.usedBytes() <= 350 * mb)
        } finally {
            pinA.close()
            pinB.close()
        }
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
