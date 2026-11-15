package app.luma.core.ml.scheduler

import app.luma.core.ml.api.SupersessionKey
import app.luma.core.ml.api.UiSignal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/** One job (task execution or bulk batch). Mutable fields are written only through the runtime. */
internal class MlJob(
    val id: Long,
    val baseClass: JobClass,
    /** Absolute monotonic deadline, or Long.MAX_VALUE. EDF within C0. */
    val deadlineNanos: Long,
    val supersession: SupersessionKey?,
    val stream: StreamId?,
    /** Started by a hint: its model loads never evict anything worth more (never over budget). */
    val hinted: Boolean = false,
) {
    @Volatile
    var effectiveClass: JobClass = baseClass
        private set

    /** C1 ordering: distance from the settled viewport (smaller first). */
    @Volatile var viewportDistance: Int = Int.MAX_VALUE

    @Volatile var coroutine: Job? = null

    /** Priority inheritance / promotion: only ever raises. Returns true if it changed. */
    fun raiseTo(cls: JobClass): Boolean {
        val next = JobClass.min(effectiveClass, cls)
        if (next == effectiveClass) return false
        effectiveClass = next
        return true
    }
}

internal class AdmitRequest(val job: MlJob, val spec: QuantumSpec, val seq: Long) {
    val grant = CompletableDeferred<Lane>()
    // Conductor thread only.
    var grantedLane: Lane? = null
    var startNanos: Long = 0L
    var released: Boolean = false
    var cookie: Int = 0
}

internal sealed interface ConductorEvent {
    class Submit(val request: AdmitRequest) : ConductorEvent

    /** Quantum finished, abandoned, or withdrawn before grant. Idempotent. */
    class Release(val request: AdmitRequest, val measuredNanos: Long, val abandoned: Boolean) :
        ConductorEvent

    class Ui(val signal: UiSignal) : ConductorEvent

    class Sys(val signal: SystemSignal) : ConductorEvent

    /** Runs [block] on the Conductor thread with exclusive access to governor and queues. */
    class Exec(val block: Conductor.() -> Unit) : ConductorEvent

    data object Kick : ConductorEvent
}

/**
 * The Conductor (section 1.1): a single-threaded actor that makes every admission decision. Lanes
 * never choose work; when a lane is idle the Conductor grants it the best admissible pending
 * quantum:
 * - between classes: strict priority (bulk deliberately has no aging);
 * - C0: earliest deadline first; C1: smallest viewport distance; C3: EEVDF-style virtual deadline
 *   across streams; C2/C4: FIFO.
 *
 * The pending set stays small by construction (bulk keeps one request per stream; the backlog lives
 * in the ledger), so selection is a linear scan with no allocation.
 */
internal class Conductor(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val clock: MonoClock,
    val governor: Governor,
    private val costs: CostModel,
    private val tracer: MlTracer,
    lanes: Set<Lane>,
) {
    private val events = Channel<ConductorEvent>(Channel.UNLIMITED)
    private val pending = ArrayList<AdmitRequest>()
    private val running = arrayOfNulls<AdmitRequest>(Lane.entries.size)
    private val laneOrder: Array<Lane> = Lane.entries.filter { it in lanes }.toTypedArray()
    val fairness = StreamFairness()
    private var wakeJob: Job? = null
    private var wakeAt = Long.MAX_VALUE
    private var cookieSeq = 0

    // Counters for the overlay (Conductor thread).
    var abandonedQuanta: Long = 0
        private set

    var wastedNanos: Long = 0
        private set

    var lastPreemptNanos: Long = 0
        private set

    fun start(): Job =
        scope.launch(dispatcher) {
            for (e in events) {
                handle(e)
                while (true) {
                    val next = events.tryReceive().getOrNull() ?: break
                    handle(next)
                }
                // Exec replies can resume a stream to submit its next quantum. Give that
                // producer one control turn before choosing among bulk streams; otherwise
                // a waiting stream always wins the lane and weights collapse to round-robin.
                yield()
                while (true) {
                    val next = events.tryReceive().getOrNull() ?: break
                    handle(next)
                }
                schedule()
            }
        }

    fun post(event: ConductorEvent) {
        events.trySend(event)
    }

    fun close() {
        events.close()
        wakeJob?.cancel()
    }

    private fun handle(e: ConductorEvent) {
        when (e) {
            is ConductorEvent.Submit -> {
                if (!e.request.released) pending.add(e.request)
            }
            is ConductorEvent.Release -> release(e.request, e.measuredNanos, e.abandoned)
            is ConductorEvent.Ui -> {
                if (e.signal is UiSignal.TouchDown) markPreemption()
                governor.onUi(e.signal)
            }
            is ConductorEvent.Sys -> governor.onSystem(e.signal)
            is ConductorEvent.Exec -> e.block(this)
            ConductorEvent.Kick -> Unit
        }
    }

    /** Touch-down: record how long the longest in-flight non-C0 quantum has left (I2 metric). */
    private fun markPreemption() {
        val now = clock.nanos()
        var worst = 0L
        for (r in running) {
            if (r == null || r.job.effectiveClass == JobClass.C0) continue
            val lane = r.grantedLane ?: continue
            val remaining = r.startNanos + r.spec.predictedOn(lane) - now
            if (remaining > worst) worst = remaining
        }
        lastPreemptNanos = worst
    }

    private fun schedule() {
        val now = clock.nanos()
        // Repeat until a pass grants nothing: a request skipped on lane A because its preferred
        // lane B was idle must still get A if B then took something else.
        var granted = true
        while (granted) {
            granted = false
            for (lane in laneOrder) {
                if (running[lane.ordinal] != null) continue
                val r = pick(lane, now) ?: continue
                grant(r, lane, now)
                granted = true
            }
        }
        if (pending.isNotEmpty()) arm(governor.nextWakeAt(now), now)
    }

    private fun pick(lane: Lane, now: Long): AdmitRequest? {
        var best: AdmitRequest? = null
        var bestClass = JobClass.C4
        for (i in pending.indices) {
            val r = pending[i]
            if (!r.spec.allows(lane)) continue
            val cls = r.job.effectiveClass
            if (best != null && cls.ordinal > bestClass.ordinal) continue
            if (!admissible(r, cls, lane, now)) continue
            if (prefersAnotherIdleLane(r, cls, lane, now)) continue
            if (best == null || cls.ordinal < bestClass.ordinal || better(r, best, cls)) {
                best = r
                bestClass = cls
            }
        }
        return best
    }

    private fun admissible(r: AdmitRequest, cls: JobClass, lane: Lane, now: Long): Boolean =
        // Bulk loads may exceed an interactive quantum cap while a window is open. Interactive
        // loads must still use their class admission: gating every Load on a bulk window leaves
        // visible C0 search and C1 warmup requests permanently unprepared.
        if (r.spec.kind == QuantumKind.Load)
            governor.admitsLoad(lane, cls, hinted = r.job.hinted)
        else governor.admits(cls, lane, r.spec.predictedOn(lane), r.spec.gpuNanos, now)

    /** A request listing a more-preferred lane that is idle and admits it waits for that lane. */
    private fun prefersAnotherIdleLane(
        r: AdmitRequest,
        cls: JobClass,
        lane: Lane,
        now: Long,
    ): Boolean {
        for (c in r.spec.lanes) {
            if (c.lane == lane) return false
            if (c.lane !in laneOrder) continue
            if (running[c.lane.ordinal] == null && admissible(r, cls, c.lane, now)) return true
        }
        return false
    }

    private fun better(a: AdmitRequest, b: AdmitRequest, cls: JobClass): Boolean =
        when (cls) {
            JobClass.C0 ->
                a.job.deadlineNanos < b.job.deadlineNanos ||
                    (a.job.deadlineNanos == b.job.deadlineNanos && a.seq < b.seq)
            JobClass.C1 ->
                a.job.viewportDistance < b.job.viewportDistance ||
                    (a.job.viewportDistance == b.job.viewportDistance && a.seq < b.seq)
            JobClass.C3 -> {
                val va = fairness.virtualDeadline(a.job.stream, a.spec.lanes[0].predictedNanos)
                val vb = fairness.virtualDeadline(b.job.stream, b.spec.lanes[0].predictedNanos)
                va < vb || (va == vb && a.seq < b.seq)
            }
            else -> a.seq < b.seq
        }

    private fun grant(r: AdmitRequest, lane: Lane, now: Long) {
        pending.remove(r)
        r.grantedLane = lane
        r.startNanos = now
        r.cookie = ++cookieSeq
        running[lane.ordinal] = r
        val cls = r.job.effectiveClass
        governor.onQuantumStart(lane, cls, r.job.stream, now)
        tracer.beginQuantum(lane, cls, r.spec.label, r.cookie)
        r.grant.complete(lane)
    }

    private fun release(r: AdmitRequest, measured: Long, abandoned: Boolean) {
        if (r.released) return
        r.released = true
        val lane = r.grantedLane
        if (lane == null) {
            pending.remove(r)
            return
        }
        if (running[lane.ordinal] === r) running[lane.ordinal] = null
        val now = clock.nanos()
        val cls = r.job.effectiveClass
        governor.onQuantumEnd(lane, cls, r.job.stream, r.startNanos, now)
        tracer.endQuantum(lane, cls, r.spec.label, r.cookie)
        val predicted = r.spec.predictedOn(lane)
        r.spec.costKey?.let { if (measured > 0) costs.record(it, measured, predicted) }
        if (cls.ordinal >= JobClass.C3.ordinal) fairness.charge(r.job.stream, measured)
        if (abandoned) {
            abandonedQuanta++
            wastedNanos += measured
        }
    }

    private fun arm(at: Long, now: Long) {
        if (at == Long.MAX_VALUE) return
        if (wakeJob?.isActive == true && wakeAt <= at) return
        wakeJob?.cancel()
        wakeAt = at
        val delayMs = ((at - now) / MS).coerceAtLeast(0) + 1
        wakeJob =
            scope.launch(dispatcher) {
                delay(delayMs)
                wakeAt = Long.MAX_VALUE
                post(ConductorEvent.Kick)
            }
    }

    /**
     * Pending count per class (call on the Conductor thread, e.g. inside [ConductorEvent.Exec]).
     */
    fun queueDepths(): List<Int> {
        val counts = IntArray(JobClass.entries.size)
        for (r in pending) counts[r.job.effectiveClass.ordinal]++
        return counts.toList()
    }

    fun runningCount(): Int = running.count { it != null }
}

/**
 * EEVDF-style fairness across bulk streams (section 1.2): each stream's virtual runtime advances by
 * `measured / weight`; selection takes the earliest virtual deadline `vruntime + expected /
 * weight`. A stream joining late starts at the current minimum so it can't monopolise lanes with a
 * stale low vruntime. Conductor thread only.
 */
internal class StreamFairness {
    private val vruntime = HashMap<StreamId, Double>()
    private val weight = HashMap<StreamId, Double>()

    fun setWeight(stream: StreamId, w: Double) {
        weight[stream] = w.coerceAtLeast(0.01)
    }

    fun weightOf(stream: StreamId): Double = weight[stream] ?: 1.0

    fun virtualDeadline(stream: StreamId?, expectedNanos: Long): Double {
        if (stream == null) return expectedNanos.toDouble()
        val v = vruntime.getOrPut(stream) { vruntime.values.minOrNull() ?: 0.0 }
        return v + expectedNanos / weightOf(stream)
    }

    fun charge(stream: StreamId?, measuredNanos: Long) {
        if (stream == null) return
        val v = vruntime.getOrPut(stream) { vruntime.values.minOrNull() ?: 0.0 }
        vruntime[stream] = v + measuredNanos / weightOf(stream)
    }

    fun vruntimeOf(stream: StreamId): Double = vruntime[stream] ?: 0.0
}
