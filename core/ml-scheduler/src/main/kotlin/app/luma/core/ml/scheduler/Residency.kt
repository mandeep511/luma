package app.luma.core.ml.scheduler

import app.luma.core.ml.api.ModelResidency
import app.luma.core.ml.api.ResidencyLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Declared model costs (section 2): bytes per residency level (PSS + accelerator memory, from
 * calibration or the pack manifest) and the cost to climb from each level to the next. [lane] is
 * the calibrated lane its load quanta run on.
 */
public class ModelDescriptor(
    public val id: ModelId,
    public val version: String,
    /** Bytes held at each [ResidencyLevel] ordinal (Absent/OnDisk count 0 RAM). */
    public val bytesAt: LongArray,
    /** Nanos to go from level i to i+1 (index = from-level ordinal). */
    public val climbNanos: LongArray,
    public val lane: Lane,
    /** Small models (< 30 MB) never count against single-heavy-model mode. */
    public val small: Boolean = false,
    /**
     * Drain priority (the 18 November 2026 stall). The embedding engine is the reason a bulk window
     * exists; a *bulk* climb of a lower-priority model may not evict a higher-priority model that
     * is pinned or has queued bulk work, and in single-heavy mode it may not step one down either —
     * it parks with `NoRoom(reason=drain-priority(…))` instead of starting an eviction war it can
     * never win. Interactive (C0/C1) climbs ignore this: the user always wins.
     *
     * The floor (19 November 2026, owner decision: time-share): protection is bounded. A holder
     * that has kept a lower-priority lane's climb parked for [ResidencyManager]'s
     * `laneShareIntervalNanos` yields one bounded slice — see [ResidencyManager.reserve]'s
     * lane-share lease.
     */
    public val priority: Int = 0,
    /** Dependent stages share backlog depth, but only stages with actual work may claim a slice. */
    public val sharingGroup: String? = null,
    /** Stages that must be pinned together count as one heavy pipeline. Bytes still add up. */
    public val residencyGroup: String? = null,
) {
    init {
        require(bytesAt.size == ResidencyLevel.entries.size)
        require(climbNanos.size == ResidencyLevel.entries.size - 1)
    }

    public fun bytes(level: ResidencyLevel): Long = bytesAt[level.ordinal]

    public fun reloadCost(from: ResidencyLevel, to: ResidencyLevel = ResidencyLevel.Hot): Long {
        var c = 0L
        for (i in from.ordinal until to.ordinal) c += climbNanos[i]
        return c
    }
}

/**
 * Performs real transitions (LiteRT CompiledModel create, GPU upload, warm-up, munmap...). Each
 * call moves exactly one step; implementations must be idempotent and run on the caller's lane
 * thread. Downward steps must be cheap (they run during admission).
 */
public interface ModelHost {
    public suspend fun stepUp(model: ModelId, from: ResidencyLevel)

    public fun stepDown(model: ModelId, from: ResidencyLevel)

    /** Level actually available on disk: Absent if the pack is missing or failed verification. */
    public fun diskLevel(model: ModelId): ResidencyLevel
}

/** Memory budget inputs (section 2.2), sampled <= 1 Hz by the Android side. */
public data class MemoryReading(
    val totalMem: Long,
    val availMem: Long,
    val threshold: Long,
    /** 0.7 for 24 h after an LMK exit while ML was resident, else 1.0. */
    val lmkPenalty: Float = 1f,
    /** Measured private resident bytes of the ML process, excluding swapped memory. */
    val processResidentBytes: Long = 0,
)

public object MemoryBudget {
    private const val MB = 1024L * 1024L

    public fun tierCap(totalMem: Long): Long =
        when {
            totalMem <= 4_500L * MB -> 320 * MB
            totalMem <= 6_500L * MB -> 700 * MB
            totalMem <= 10_000L * MB -> 1_100 * MB
            else -> 1_800 * MB
        }

    public fun compute(
        r: MemoryReading,
        uiReserve: Long = 200 * MB,
        residentModelBytes: Long = 0,
    ): Long {
        // availMem is additional headroom: resident allocations have already reduced it.
        // Credit is bounded by both declared model usage and measured resident private pages;
        // virtual arenas/swapped pages cannot manufacture capacity. Negative headroom must
        // still shrink the budget under real external pressure.
        val credit =
            minOf(residentModelBytes.coerceAtLeast(0), r.processResidentBytes.coerceAtLeast(0))
        val dynamic = credit + r.availMem - r.threshold - uiReserve - r.availMem / 10
        return (minOf(tierCap(r.totalMem), dynamic.coerceAtLeast(0)) * r.lmkPenalty).toLong()
    }

    /** 4 GB devices run single-heavy-model mode (section 9). */
    public fun singleHeavy(totalMem: Long): Boolean = totalMem <= 4_500L * MB
}

/**
 * Screen-transition Markov predictor (section 2.3): local counts of screen -> next screen and of
 * "model needed within 5 s of entering screen S". A few KB; user habits produce the numbers.
 */
public class UsePredictor(private val clock: MonoClock, private val windowNanos: Long = 5 * SEC) {
    private val screens = HashMap<String, Int>()
    private val transitions = Array(MAX) { IntArray(MAX) }
    private val enters = IntArray(MAX)
    private val needs = HashMap<ModelId, IntArray>()
    private var current = -1
    private var enteredAt = 0L

    private fun idx(screen: String): Int = screens.getOrPut(screen) { minOf(screens.size, MAX - 1) }

    @Synchronized
    public fun onScreen(screen: String) {
        val next = idx(screen)
        if (current >= 0) transitions[current][next]++
        enters[next]++
        current = next
        enteredAt = clock.nanos()
    }

    @Synchronized
    public fun onModelUsed(model: ModelId) {
        if (current < 0 || clock.nanos() - enteredAt > windowNanos) return
        needs.getOrPut(model) { IntArray(MAX) }[current]++
    }

    /** P(model used soon | current screen) via one Markov step. */
    @Synchronized
    public fun probability(model: ModelId): Double {
        val n = needs[model] ?: return 0.0
        if (current < 0) return 0.0
        fun pNeed(s: Int): Double = if (enters[s] == 0) 0.0 else n[s].toDouble() / enters[s]
        val row = transitions[current]
        val total = row.sum()
        var p = pNeed(current)
        if (total > 0)
            for (s in row.indices) if (row[s] > 0) p += row[s].toDouble() / total * pNeed(s)
        return p.coerceIn(0.0, 1.0)
    }

    private companion object {
        const val MAX = 32
    }
}

/** A pin on a model: P(use) = 1 while held; never evicted. */
public class ModelLease
internal constructor(
    public val model: ModelId,
    private val manager: ResidencyManager,
    internal val exclusive: Boolean,
) : AutoCloseable {
    @Volatile private var closed = false

    /** Runtime bookkeeping hook (forget the lease in the job that holds it). */
    @Volatile internal var onClose: (() -> Unit)? = null

    /** Set when a C0 job needs this lease's memory: the holder should checkpoint and release. */
    @Volatile
    public var revokeRequested: Boolean = false
        internal set

    override fun close() {
        if (closed) return
        closed = true
        manager.unpin(this)
        onClose?.invoke()
    }
}

public sealed interface Reservation {
    /** Fits now (after the listed evictions were performed). */
    public data object Granted : Reservation

    /** Doesn't fit even after evicting everything unpinned and permitted. */
    public data class NoRoom(
        val neededBytes: Long,
        val budgetBytes: Long,
        /**
         * The one word the park log names: `budget`, `pinned(<model>)`, `no-victim`,
         * `drain-priority(<model>)`, `lane-shared(<model>)`.
         */
        val reason: String = "budget",
    ) : Reservation

    /** Weights are not on disk (download pending or failed). */
    public data object Absent : Reservation
}

/**
 * Residency manager (section 2): budget admission and cost-aware predictive eviction, stepping down
 * one level at a time. Decisions are synchronized and O(models); actual upward transitions run as
 * Load quanta on the model's lane (see [QuantumScope.acquire]).
 */
public class ResidencyManager(
    internal val host: ModelHost,
    private val predictor: UsePredictor,
    initialBudget: Long,
    private val singleHeavy: Boolean = false,
    /**
     * The lane-share floor (19 November 2026, owner decision: time-share, then the same day:
     * *people over the embeddings*). A protected drain may keep a lower-priority bulk climb parked
     * only this long; past the floor one waiting climb takes the lane while the holder stands down,
     * then the holder re-climbs. The clock is demand-driven — it starts when a lower-priority climb
     * is first parked behind the holder and restarts on every lease — so the two engines can never
     * ping-pong: at most one slice per interval, no matter how short the windows are.
     */
    private val laneShareIntervalNanos: Long = 15 * 60 * SEC,
    /**
     * One lane slice, leased off the holder while a *shallow* climb runs uncontested: the holder's
     * own bulk climbs park (no pin) for the whole slice, so a 15 s batch cap bounds each claim and
     * the holder returns at the next residency bump after expiry.
     */
    private val laneSliceNanos: Long = 45 * SEC,
    /**
     * The majority regime (owner, 19 November 2026: "more time will be given to people… not even a
     * single person is indexed yet"). While a lower-priority lane holds at least this many
     * claimable rows it no longer gets the 45 s starvation floor — it gets the *majority* of
     * scheduled lane time, and the drain is guaranteed [drainFloorNanos] instead. The device queue
     * that decided this: `detect.face` 22,467 queued / 0 done, `face.embed` empty until detection
     * moves.
     */
    private val majorityPendingRows: Int = 2_000,
    /**
     * One majority slice: 7 of every 10 minutes while the deep lane drains (70 %), against the
     * [drainFloorNanos] guarantee. Big on purpose: every alternation costs seconds of checkpoint +
     * re-climb, so two switches per frame beat a fine-grained ping-pong the conductor would spend
     * the whole window servicing.
     */
    private val majoritySliceNanos: Long = 7 * 60 * SEC,
    /**
     * The drain's guaranteed frame between majority slices: never less than 3 of every 10 minutes
     * while a deep lane runs — the embeddings never go to zero (owner's words), and the rate line
     * the owner reads says so.
     */
    private val drainFloorNanos: Long = 3 * 60 * SEC,
) {
    private val descriptors = LinkedHashMap<ModelId, ModelDescriptor>()
    private val level = HashMap<ModelId, ResidencyLevel>()
    private val reservedUp = HashMap<ModelId, ResidencyLevel>()
    private val pins = HashMap<ModelId, MutableList<ModelLease>>()
    private val hintUntil = HashMap<ModelId, Long>()
    private val bulkInterest = HashMap<ModelId, Int>()

    /**
     * Lane-share floor state (19 November 2026): [laneHeldSince] records when a lower-priority bulk
     * climb was first parked behind a protected holder; [laneLeaseUntil] is when an already-granted
     * slice ends. Demand-driven by design — nothing accrues while no climb waits.
     */
    private val laneHeldSince = HashMap<ModelId, Long>()
    private val lowerLaneWaitSince = HashMap<ModelId, Long>()

    private val laneLeaseUntil = HashMap<ModelId, Long>()
    private val laneLeaseOwner = HashMap<ModelId, ModelId>()
    private var exclusiveHolder: ModelLease? = null
    private val changes = MutableStateFlow(0L)

    @Volatile
    public var budgetBytes: Long = initialBudget
        private set

    /** Bumps on every change; waiters for memory or a model collect it. */
    public val changed: StateFlow<Long> = changes.asStateFlow()

    @Synchronized
    public fun register(d: ModelDescriptor) {
        descriptors[d.id] = d
        level.putIfAbsent(d.id, host.diskLevel(d.id))
        bump()
    }

    @Synchronized public fun descriptor(id: ModelId): ModelDescriptor? = descriptors[id]

    @Synchronized
    public fun levelOf(id: ModelId): ResidencyLevel = level[id] ?: ResidencyLevel.Absent

    /** Pack downloaded/verified or deleted: refresh the disk level. */
    @Synchronized
    public fun refreshDisk(id: ModelId) {
        val disk = host.diskLevel(id)
        val cur = level[id] ?: ResidencyLevel.Absent
        if (disk == ResidencyLevel.Absent || cur.ordinal < disk.ordinal) level[id] = disk
        bump()
    }

    @Synchronized
    public fun usedBytes(): Long {
        var s = 0L
        for ((id, d) in descriptors) s += d.bytes(level[id] ?: ResidencyLevel.Absent)
        return s
    }

    private fun occupiedBytes(): Long =
        descriptors.entries.sumOf { (id, descriptor) ->
            val current = level[id] ?: ResidencyLevel.Absent
            descriptor.bytes(maxOf(current, reservedUp[id] ?: current))
        }

    @Synchronized public fun pendingBytes(): Long = occupiedBytes() - usedBytes()

    @Synchronized
    public fun cancelReservation(model: ModelId, target: ResidencyLevel) {
        if (reservedUp[model] == target) {
            reservedUp.remove(model)
            bump()
        }
    }

    @Synchronized
    internal fun diagnostic(): String =
        "levels=$level reserved=$reservedUp pins=" +
            pins.mapValues { (_, list) ->
                list.map { "revoke=${it.revokeRequested},returned=${it.onClose != null}" }
            }

    @Synchronized
    public fun updateBudget(bytes: Long) {
        budgetBytes = bytes
        bump()
    }

    @Synchronized
    public fun pin(model: ModelId, exclusive: Boolean = false): ModelLease {
        val lease = ModelLease(model, this, exclusive)
        pins.getOrPut(model) { ArrayList(2) }.add(lease)
        if (exclusive) exclusiveHolder = lease
        predictor.onModelUsed(model)
        return lease
    }

    @Synchronized
    internal fun unpin(lease: ModelLease) {
        pins[lease.model]?.remove(lease)
        if (exclusiveHolder === lease) exclusiveHolder = null
        bump()
    }

    @Synchronized public fun exclusiveActive(): Boolean = exclusiveHolder != null

    /** A hint raises P(use) until [untilNanos]. */
    @Synchronized
    public fun hint(model: ModelId, untilNanos: Long) {
        hintUntil[model] = maxOf(hintUntil[model] ?: 0L, untilNanos)
    }

    /** Queued, admissible bulk work for [model] adds P(use) (section 2.3 item 3). */
    @Synchronized
    public fun setBulkInterest(model: ModelId, queued: Int) {
        bulkInterest[model] = queued
        // The drain finished: no queued work, so no lane to hold. A floor that outlived the
        // protection it measured would grant a stale slice to the very first later climb.
        if (queued == 0) {
            laneHeldSince.remove(model)
            lowerLaneWaitSince.remove(model)
        }
    }

    /** Remaining nanos of the lane slice leased off [model] (0 = its lane is its own again). */
    @Synchronized
    public fun laneLeaseRemainingNanos(model: ModelId, now: Long): Long {
        var until = laneLeaseUntil[model] ?: 0L
        val descriptor = descriptors[model]
        for ((holder, owner) in laneLeaseOwner) {
            val ownerDescriptor = descriptors[owner] ?: continue
            if (
                descriptor != null &&
                    model != owner &&
                    descriptor.lane == ownerDescriptor.lane &&
                    descriptor.priority < ownerDescriptor.priority
            )
                until = maxOf(until, laneLeaseUntil[holder] ?: 0L)
        }
        return (until - now).coerceAtLeast(0L)
    }

    private fun pUse(model: ModelId, now: Long): Double {
        if (!pins[model].isNullOrEmpty()) return 1.0
        // Small floor so reload cost and size still rank models nobody is predicted to use.
        var p = maxOf(predictor.probability(model), 0.01)
        if ((hintUntil[model] ?: 0L) > now) p = maxOf(p, 0.9)
        if ((bulkInterest[model] ?: 0) > 0) p = maxOf(p, 0.5)
        return p
    }

    /** GreedyDual-Size-Frequency with a predictive probability. */
    private fun retention(id: ModelId, now: Long): Double {
        val d = descriptors[id] ?: return 0.0
        val cur = level[id] ?: return 0.0
        val bytes = d.bytes(cur).coerceAtLeast(1)
        return pUse(id, now) * d.reloadCost(cur.prev()).toDouble() / bytes
    }

    /**
     * Admission for moving [model] one level up to [to]. Evicts lowest-retention unpinned models
     * one step at a time until it fits. [mayEvictValue]: a hint-driven load only evicts models
     * worth less than the hinted model (it never forces over budget); a C0 load may also ask pinned
     * bulk holders to checkpoint ([revokeRequested]).
     *
     * Bulk (non-interactive) climbs first apply the lane-share floor: a protected holder that has
     * kept some lower-priority climb *refused* past its floor leases its lane out for one slice —
     * its own protection lapses for the slice, its pins are asked to checkpoint, and the runtime
     * parks its next climbs (pre-pin) so the slice runs uncontested. Which floor and which slice
     * depend on the climber's depth ([yieldLane]): a deep lane gets the majority regime, a shallow
     * one the starvation floor. The grant happens only at a refusal, never in the preamble: a climb
     * that fits (the 8 MB face detector beside a healthy budget) must not evict the engine for room
     * it does not need. The clock restarts at every lease, so alternation is bounded and the drain
     * keeps its stated share of every frame (owner decision, 19 November 2026: time-share,
     * faces-majority while the face queue is deep).
     *
     * The small-climb co-admission (same decision): when the protected set alone exceeds the whole
     * budget — measured on device, 19 November 2026: `budgetMb=392` with the drain's engine
     * declaring 525 MB at Prepared — a `small` climb parks behind a bookkeeping overflow it cannot
     * fix, and `detector.face` (needMb=1) committed zero for days while 22,467 rows waited. A small
     * model may share the over-budget state with the protected holder instead: protection owns the
     * budget, and the budget owns everyone else's arithmetic. Heavy climbers are never co-admitted;
     * they keep parking, and they are the ones the slices exist for.
     */
    @Synchronized
    public fun reserve(
        model: ModelId,
        to: ResidencyLevel,
        now: Long,
        interactive: Boolean,
        hintOnly: Boolean,
    ): Reservation {
        val d = descriptors[model] ?: return Reservation.Absent
        val cur = level[model] ?: ResidencyLevel.Absent
        if (cur == ResidencyLevel.Absent) return Reservation.Absent
        if (to.ordinal <= cur.ordinal) return Reservation.Granted
        reservedUp.remove(model)
        val delta = d.bytes(to) - d.bytes(cur)
        // A speculative climb that cannot fit even by itself must not destroy useful caches.
        if (hintOnly && d.bytes(to) > budgetBytes)
            return Reservation.NoRoom(delta, budgetBytes, "budget")
        if (!interactive && !hintOnly) {
            // My lane is leased out: stand down until the slice ends. The runtime's climb path
            // parks before ever calling this; the line is the honest answer for any other caller.
            if (now < (laneLeaseUntil[model] ?: 0L)) {
                return Reservation.NoRoom(delta, budgetBytes, "lane-shared(${model.value})")
            }
        }
        if (singleHeavy && !d.small && to.ordinal > ResidencyLevel.Mapped.ordinal) {
            // At most one heavy model above Mapped.
            for ((id, other) in descriptors) {
                if (id == model || other.small) continue
                if (d.residencyGroup != null && d.residencyGroup == other.residencyGroup) continue
                while (
                    (level[id] ?: ResidencyLevel.Absent).ordinal > ResidencyLevel.Mapped.ordinal
                ) {
                    if (!pins[id].isNullOrEmpty()) {
                        // A holder that outranks this climb keeps its memory (the climb parks). A
                        // holder the climb outranks — the drain's engine behind a lower-priority
                        // model's long batch — is asked to checkpoint at its next item instead:
                        // without this, the drain queued behind the holder's claim/pin churn for
                        // whole windows on 18 November. Interactive loads always ask.
                        if (interactive || d.priority > other.priority) {
                            pins[id]?.forEach { it.revokeRequested = true }
                        }
                        if (other.priority > d.priority && !interactive) {
                            // The floor clock starts at the first park behind this holder; past
                            // the floor, one slice changes hands (owner decision, 19 November
                            // 2026: time-share). The grant already asked the holder to checkpoint,
                            // so the answer is the transient wait, not a counted park.
                            if (yieldLane(id, model, now)) {
                                return Reservation.NoRoom(delta, budgetBytes, "pinned(${id.value})")
                            }
                            laneHeldSince.putIfAbsent(id, now)
                            return Reservation.NoRoom(
                                delta,
                                budgetBytes,
                                "drain-priority(${id.value})",
                            )
                        }
                        return Reservation.NoRoom(delta, budgetBytes, "pinned(${id.value})")
                    }
                    if (drainProtected(id, d, interactive, now)) {
                        // Unpinned but off-limits — unless the floor lapsed for it: then this
                        // climb leases its lane and the holder becomes a plain victim below.
                        if (!interactive && yieldLane(id, model, now)) continue
                        return Reservation.NoRoom(delta, budgetBytes, "drain-priority(${id.value})")
                    }
                    stepDown(id)
                }
            }
        }
        val myValue = retention(model, now)
        admission@ while (occupiedBytes() + delta > budgetBytes) {
            val victim =
                lowestVictim(model, now, if (hintOnly) myValue else Double.MAX_VALUE, interactive)
            if (victim == null) {
                if (interactive) requestRevokes(model)
                // Small-climb co-admission: the protected set alone fills the budget, so no
                // eviction this climb could win would change the real memory picture — the engine
                // is resident regardless, and 8 MB beside 525 MB over a 392 MB budget is rounding
                // error, not a new eviction war. Heavy climbers never take this path.
                if (!interactive && d.small && blockedBytes(d, interactive, now) >= budgetBytes) {
                    reservedUp[model] = to
                    return Reservation.Granted
                }
                val blocked = protectedBlockers(d, interactive, now)
                if (blocked.isNotEmpty()) {
                    // The floor clock starts at the first park behind each blocker (the victim
                    // scan never sees pinned holders, so record it here, not only in the scan).
                    blocked.forEach { laneHeldSince.putIfAbsent(it, now) }
                    // Past the floor, one slice changes hands — to this climb, the one actually
                    // refused. A pinned holder answers transiently (its revoke is already asked);
                    // an unpinned one becomes a plain victim when the scan re-runs.
                    if (!interactive) {
                        for (id in blocked) {
                            if (!yieldLane(id, model, now)) continue
                            if (!pins[id].isNullOrEmpty()) {
                                return Reservation.NoRoom(delta, budgetBytes, "pinned(${id.value})")
                            }
                            continue@admission
                        }
                    }
                    return Reservation.NoRoom(
                        delta,
                        budgetBytes,
                        "drain-priority(${blocked.joinToString(",") { it.value }})",
                    )
                }
                // A pinned holder this climb outranks is a transient wait, not "no victim": the
                // revoke above has already asked it to end its batch at the next item, and the
                // park line names it, so the holder's return never burns park budget either.
                val pinned =
                    descriptors.entries
                        .filter { (id, other) ->
                            id != model &&
                                other.priority < d.priority &&
                                !pins[id].isNullOrEmpty() &&
                                (level[id] ?: ResidencyLevel.Absent).ordinal >
                                    ResidencyLevel.Mapped.ordinal
                        }
                        .map { it.key }
                if (pinned.isNotEmpty()) {
                    pinned.forEach { id -> pins[id]?.forEach { it.revokeRequested = true } }
                    return Reservation.NoRoom(
                        delta,
                        budgetBytes,
                        "pinned(${pinned.joinToString(",") { it.value }})",
                    )
                }
                return Reservation.NoRoom(delta, budgetBytes, "no-victim")
            }
            stepDown(victim)
        }
        reservedUp[model] = to
        return Reservation.Granted
    }

    /**
     * One lane slice changes hands: [holder] has kept [climber] refused past the floor, so its
     * protection lapses for the slice, its holders are asked to checkpoint, and the starvation
     * clock restarts — the next slice is a full interval away, whoever asks. Which regime the slice
     * belongs to is the owner's 19 November allocation, stated as constants, not vibes: a *deep*
     * lane ([majorityWorthy]) takes a [majoritySliceNanos] majority slice once per
     * [drainFloorNanos] frame; a shallow one keeps the [laneSliceNanos] starvation floor once per
     * [laneShareIntervalNanos]. One line either way, because the owner asked to see *why* the drain
     * slowed, not just that it did.
     */
    private fun yieldLane(holder: ModelId, climber: ModelId, now: Long): Boolean {
        val d = descriptors[climber] ?: return false
        val holderPriority = descriptors[holder]?.priority ?: return false
        val higherDemand = descriptors.any { (id, other) ->
            id != climber &&
                id != holder &&
                other.priority > d.priority &&
                other.priority < holderPriority &&
                sharingDemand(id) >= majorityPendingRows
        }
        val majority = !higherDemand && majorityWorthy(holder, d)
        val interval = if (majority) drainFloorNanos else laneShareIntervalNanos
        // A face majority slice resets the holder's clock, but must not reset a lower queue's
        // wait. Give that queue a short turn after its own starvation floor has elapsed.
        val since =
            if (higherDemand) lowerLaneWaitSince.getOrPut(climber) { now }
            else laneHeldSince[holder] ?: now
        if (now - since < interval) return false
        val slice = if (majority) majoritySliceNanos else laneSliceNanos
        val heldMs = (now - since) / MS
        lowerLaneWaitSince.remove(climber)
        laneLeaseUntil[holder] = now + slice
        laneLeaseOwner[holder] = climber
        for ((id, descriptor) in descriptors) {
            if (id != climber && descriptor.lane == d.lane && descriptor.priority < d.priority)
                pins[id]?.forEach { it.revokeRequested = true }
        }
        // Time spent yielding cannot count as time spent draining. Otherwise a seven-minute
        // loan exhausts the three-minute floor before the image engine can run again.
        laneHeldSince[holder] = now + slice
        pins[holder]?.forEach { it.revokeRequested = true }
        MlLog.info(
            "drain yields lane holder=${holder.value} climber=${climber.value} heldMs=$heldMs " +
                "sliceMs=${slice / MS} share=${if (majority) "majority" else "starvation"} " +
                "pending=${bulkInterest[climber] ?: 0}"
        )
        return true
    }

    /**
     * True when [climber] runs in the majority regime: its own queue is at least
     * [majorityPendingRows] deep, and no lane ranked between it and the holder is as deep — the
     * frame belongs to the most starved *highest* lane first (owner, 19 November 2026: people over
     * the embeddings, and over every other lower lane too while people are this far behind). A deep
     * lane that is outranked keeps parking with its honest reason and gets its turn when the lane
     * above it drains below the threshold.
     */
    private fun sharingDemand(id: ModelId): Int {
        val own = bulkInterest[id] ?: 0
        if (own <= 0) return 0
        val group = descriptors[id]?.sharingGroup ?: return own
        var depth = own
        for ((otherId, descriptor) in descriptors) {
            if (descriptor.sharingGroup == group) depth = maxOf(depth, bulkInterest[otherId] ?: 0)
        }
        return depth
    }

    private fun majorityWorthy(holder: ModelId, climber: ModelDescriptor): Boolean {
        if (sharingDemand(climber.id) < majorityPendingRows) return false
        val holderPriority = descriptors[holder]?.priority ?: return false
        for ((id, other) in descriptors) {
            if (id == climber.id || id == holder) continue
            if (other.priority <= climber.priority || other.priority >= holderPriority) continue
            if (sharingDemand(id) >= majorityPendingRows) return false
        }
        return true
    }

    /**
     * Bytes held right now by the models this bulk climb may not evict (see [protectedBlockers]).
     */
    private fun blockedBytes(climber: ModelDescriptor, interactive: Boolean, now: Long): Long =
        protectedBlockers(climber, interactive, now).sumOf { id ->
            descriptors[id]?.bytes(level[id] ?: ResidencyLevel.Absent) ?: 0L
        }

    /**
     * Higher-priority models that hold memory this bulk climb may not take: pinned or needed by
     * queued work. Named in the [Reservation.NoRoom] reason so the park log says *why*, not just
     * "no room" — the 18 November stall spent two days printing nothing at all. A holder whose lane
     * is leased out is not a blocker: it has already yielded this slice.
     */
    private fun protectedBlockers(
        climber: ModelDescriptor,
        interactive: Boolean,
        now: Long,
    ): List<ModelId> =
        if (interactive) emptyList()
        else
            descriptors.entries
                .filter { (id, d) ->
                    d.priority > climber.priority &&
                        now >= (laneLeaseUntil[id] ?: 0L) &&
                        ((bulkInterest[id] ?: 0) > 0 || !pins[id].isNullOrEmpty()) &&
                        (level[id] ?: ResidencyLevel.Absent).ordinal >=
                            ResidencyLevel.Mapped.ordinal
                }
                .map { it.key }

    /**
     * True when [id] outranks [climber] and is in active use (pinned) or needed by queued bulk
     * work. Such a model is off-limits to a *bulk* climb of a lower-priority model: evicting the
     * drain's engine from under its own window is how the whole 63k-row corpus stood still for two
     * days while two heavy models repeatedly unloaded each other. Off-limits — unless its lane is
     * leased out for a slice (the reserve preamble's floor check fired): then it is a plain victim
     * again. Every `true` advances the demand-driven floor clock.
     */
    private fun drainProtected(
        id: ModelId,
        climber: ModelDescriptor,
        interactive: Boolean,
        now: Long,
    ): Boolean {
        if (interactive) return false
        if (now < (laneLeaseUntil[id] ?: 0L)) return false
        if ((descriptors[id]?.priority ?: 0) <= climber.priority) return false
        if (!pins[id].isNullOrEmpty() || (bulkInterest[id] ?: 0) > 0) {
            // The demand-driven floor clock: starts at the first park, restarts at every lease.
            laneHeldSince.putIfAbsent(id, now)
            return true
        }
        return false
    }

    private fun lowestVictim(
        except: ModelId,
        now: Long,
        below: Double,
        interactive: Boolean,
    ): ModelId? {
        val climber = descriptors[except]
        var best: ModelId? = null
        var bestValue = Double.MAX_VALUE
        for (id in descriptors.keys) {
            if (id == except) continue
            if (!pins[id].isNullOrEmpty()) continue
            if (climber != null && drainProtected(id, climber, interactive, now)) continue
            val cur = level[id] ?: continue
            // Mapped caches still have declared bytes. They must be reclaimable when
            // those bytes prevent the other engine from entering its scheduled slice.
            if (cur.ordinal <= ResidencyLevel.OnDisk.ordinal) continue
            val v = retention(id, now)
            if (v < bestValue && v < below) {
                best = id
                bestValue = v
            }
        }
        return best
    }

    private fun requestRevokes(except: ModelId) {
        for ((id, list) in pins) {
            if (id == except) continue
            for (lease in list) if (!lease.exclusive) lease.revokeRequested = true
        }
    }

    private fun stepDown(id: ModelId) {
        val cur = level[id] ?: return
        if (cur.ordinal <= ResidencyLevel.OnDisk.ordinal) return
        host.stepDown(id, cur)
        level[id] = cur.prev()
        bump()
    }

    /** Called after a successful Load quantum. */
    @Synchronized
    public fun commitUp(model: ModelId, to: ResidencyLevel) {
        reservedUp.remove(model)
        val cur = level[model] ?: ResidencyLevel.Absent
        if (to.ordinal > cur.ordinal) level[model] = to
        bump()
    }

    /**
     * Memory reclaim (section 9): UI_HIDDEN drops arenas and accelerator memory of idle models;
     * BACKGROUND takes every unpinned model to Mapped.
     */
    @Synchronized
    public fun trim(levelCap: ResidencyLevel) {
        for (id in descriptors.keys) {
            if (!pins[id].isNullOrEmpty()) continue
            while ((level[id] ?: ResidencyLevel.Absent).ordinal > levelCap.ordinal) stepDown(id)
        }
    }

    @Synchronized
    public fun snapshot(): List<ModelResidency> =
        descriptors.values.map { d ->
            val l = level[d.id] ?: ResidencyLevel.Absent
            ModelResidency(d.id.value, l, d.bytes(l))
        }

    private fun bump() {
        changes.value = changes.value + 1
    }
}

internal fun ResidencyLevel.next(): ResidencyLevel =
    ResidencyLevel.entries[minOf(ordinal + 1, ResidencyLevel.entries.size - 1)]

internal fun ResidencyLevel.prev(): ResidencyLevel = ResidencyLevel.entries[maxOf(ordinal - 1, 0)]
