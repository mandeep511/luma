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
     * Drain priority (the 18 November 2026 stall). The embedding engine is the reason a bulk
     * window exists; a *bulk* climb of a lower-priority model may not evict a higher-priority
     * model that is pinned or has queued bulk work, and in single-heavy mode it may not step one
     * down either — it parks with `NoRoom(reason=drain-priority(…))` instead of starting an
     * eviction war it can never win. Interactive (C0/C1) climbs ignore this: the user always wins.
     *
     * The floor (19 November 2026, owner decision: time-share): protection is bounded. A holder
     * that has kept a lower-priority lane's climb parked for [ResidencyManager]'s
     * `laneShareIntervalNanos` yields one bounded slice — see
     * [ResidencyManager.reserve]'s lane-share lease.
     */
    public val priority: Int = 0,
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

    public fun compute(r: MemoryReading, uiReserve: Long = 200 * MB): Long {
        val dynamic = r.availMem - r.threshold - uiReserve - r.availMem / 10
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
     * The lane-share floor (19 November 2026, owner decision: time-share). A protected drain may
     * keep a lower-priority bulk climb parked only this long; past the floor one waiting climb
     * takes the lane for [laneSliceNanos] while the holder stands down, then the holder re-climbs
     * and owns its windows again. The clock is demand-driven — it starts when a lower-priority
     * climb is first parked behind the holder and restarts on every lease — so the two engines can
     * never ping-pong: at most one slice per interval, no matter how short the windows are.
     */
    private val laneShareIntervalNanos: Long = 15 * 60 * SEC,
    /**
     * One lane slice, leased off the holder while a parked climb runs uncontested: the holder's
     * own bulk climbs park (no pin) for the whole slice, so a 15 s batch cap bounds each claim
     * and the holder returns at the next residency bump after expiry.
     */
    private val laneSliceNanos: Long = 45 * SEC,
) {
    private val descriptors = LinkedHashMap<ModelId, ModelDescriptor>()
    private val level = HashMap<ModelId, ResidencyLevel>()
    private val pins = HashMap<ModelId, MutableList<ModelLease>>()
    private val hintUntil = HashMap<ModelId, Long>()
    private val bulkInterest = HashMap<ModelId, Int>()

    /**
     * Lane-share floor state (19 November 2026): [laneHeldSince] records when a lower-priority
     * bulk climb was first parked behind a protected holder; [laneLeaseUntil] is when an
     * already-granted slice ends. Demand-driven by design — nothing accrues while no climb waits.
     */
    private val laneHeldSince = HashMap<ModelId, Long>()

    private val laneLeaseUntil = HashMap<ModelId, Long>()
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
        if (queued == 0) laneHeldSince.remove(model)
    }

    /** Remaining nanos of the lane slice leased off [model] (0 = its lane is its own again). */
    @Synchronized
    public fun laneLeaseRemainingNanos(model: ModelId, now: Long): Long =
        ((laneLeaseUntil[model] ?: 0L) - now).coerceAtLeast(0L)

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
     * kept some lower-priority climb parked past [laneShareIntervalNanos] leases its lane out for
     * one [laneSliceNanos] slice — its own protection lapses for the slice, its pins are asked to
     * checkpoint, and the runtime parks its next climbs (pre-pin) so the slice runs uncontested.
     * The timer restarts at every lease, so at most one slice per interval and the drain still
     * owns the large majority of every window (owner decision, 19 November 2026: time-share).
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
        val delta = d.bytes(to) - d.bytes(cur)
        if (!interactive && !hintOnly) {
            // My lane is leased out: stand down until the slice ends. The runtime's climb path
            // parks before ever calling this; the line is the honest answer for any other caller.
            if (now < (laneLeaseUntil[model] ?: 0L)) {
                return Reservation.NoRoom(delta, budgetBytes, "lane-shared(${model.value})")
            }
            // The floor lapsed for a protected holder: lease one slice out to this climb.
            descriptors.entries
                .firstOrNull { (id, other) ->
                    id != model &&
                        other.priority > d.priority &&
                        (level[id] ?: ResidencyLevel.Absent).ordinal >
                        ResidencyLevel.Mapped.ordinal &&
                        (!pins[id].isNullOrEmpty() || (bulkInterest[id] ?: 0) > 0) &&
                        now - (laneHeldSince[id] ?: now) >= laneShareIntervalNanos
                }
                ?.key
                ?.let { grantLaneShare(it, model, now) }
            // The yielded holder's revoke has not landed yet (its batch ends at the next item).
            // Ask again and wait on the bump — never burn this climb's park budget on the boundary.
            descriptors.entries
                .firstOrNull { (id, _) ->
                    id != model && now < (laneLeaseUntil[id] ?: 0L) && !pins[id].isNullOrEmpty()
                }
                ?.key
                ?.let { holder ->
                    pins[holder]?.forEach { it.revokeRequested = true }
                    return Reservation.NoRoom(delta, budgetBytes, "pinned(${holder.value})")
                }
        }
        if (singleHeavy && !d.small && to.ordinal > ResidencyLevel.Mapped.ordinal) {
            // At most one heavy model above Mapped.
            for ((id, other) in descriptors) {
                if (id == model || other.small) continue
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
                        val reason =
                            if (other.priority > d.priority && !interactive) {
                                // The floor clock starts at the first park behind this holder.
                                laneHeldSince.putIfAbsent(id, now)
                                "drain-priority(${id.value})"
                            } else {
                                "pinned(${id.value})"
                            }
                        return Reservation.NoRoom(delta, budgetBytes, reason)
                    }
                    if (drainProtected(id, d, interactive, now)) {
                        return Reservation.NoRoom(delta, budgetBytes, "drain-priority(${id.value})")
                    }
                    stepDown(id)
                }
            }
        }
        val myValue = retention(model, now)
        while (usedBytes() + delta > budgetBytes) {
            val victim =
                lowestVictim(model, now, if (hintOnly) myValue else Double.MAX_VALUE, interactive)
            if (victim == null) {
                if (interactive) requestRevokes(model)
                val blocked = protectedBlockers(d, interactive, now)
                if (blocked.isNotEmpty()) {
                    // The floor clock starts at the first park behind each blocker (the victim
                    // scan never sees pinned holders, so record it here, not only in the scan).
                    blocked.forEach { laneHeldSince.putIfAbsent(it, now) }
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
        return Reservation.Granted
    }

    /**
     * One lane slice changes hands: the holder's protection lapses until [laneSliceNanos] pass,
     * its holders are asked to checkpoint, and the starvation clock restarts — the next slice is
     * a full interval away, whoever asks. One line, because the owner asked to see *why* the
     * drain slowed, not just that it did.
     */
    private fun grantLaneShare(holder: ModelId, climber: ModelId, now: Long) {
        val heldMs = (now - (laneHeldSince[holder] ?: now)) / MS
        laneLeaseUntil[holder] = now + laneSliceNanos
        laneHeldSince[holder] = now
        pins[holder]?.forEach { it.revokeRequested = true }
        MlLog.info(
            "drain yields lane holder=${holder.value} climber=${climber.value} heldMs=$heldMs " +
                "sliceMs=${laneSliceNanos / MS} intervalMs=${laneShareIntervalNanos / MS}"
        )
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
                        (level[id] ?: ResidencyLevel.Absent).ordinal >
                        ResidencyLevel.Mapped.ordinal
                }
                .map { it.key }

    /**
     * True when [id] outranks [climber] and is in active use (pinned) or needed by queued bulk
     * work. Such a model is off-limits to a *bulk* climb of a lower-priority model: evicting the
     * drain's engine from under its own window is how the whole 63k-row corpus stood still for two
     * days while two heavy models repeatedly unloaded each other. Off-limits — unless its lane is
     * leased out for a slice (the reserve preamble's floor check fired): then it is a plain
     * victim again. Every `true` advances the demand-driven floor clock.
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
            if (cur.ordinal <= ResidencyLevel.Mapped.ordinal) continue // Mapped is ~free; keep it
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
