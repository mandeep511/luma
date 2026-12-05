package app.luma.core.ml.scheduler

import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.GovernorMode
import app.luma.core.ml.api.IndexPolicy
import app.luma.core.ml.api.InteractiveWork
import app.luma.core.ml.api.UiSignal
import app.luma.core.model.WaitReason

/** Signals the `:ml` process reads itself (section 4.1): thermal, power, memory. */
public sealed interface SystemSignal {
    /** Optional finite thermal forecast, or NaN; live system status >= SEVERE. */
    public data class Thermal(val headroom: Float, val severe: Boolean) : SystemSignal

    public data class Power(
        val charging: Boolean,
        val batteryPercent: Int,
        val powerSave: Boolean,
        val deviceIdle: Boolean,
    ) : SystemSignal

    /** `onTrimMemory(UI_HIDDEN)` / `BACKGROUND` from the `:ml` process. */
    public data class Trim(val level: TrimLevel) : SystemSignal

    public data class FirstIndexDone(val done: Boolean) : SystemSignal
}

public enum class TrimLevel {
    UiHidden,
    Background,
}

/**
 * Battery/charger rule for C3 bulk in every context (D2): the first full index runs only while
 * charging; afterwards also on battery at or above the user's threshold, with battery saver off and
 * thermal status at most moderate.
 */
public object BulkPowerPolicy {
    public fun allows(
        charging: Boolean,
        batteryPercent: Int,
        powerSave: Boolean,
        thermalSevere: Boolean,
        firstIndexDone: Boolean,
        policy: IndexPolicy,
    ): Boolean =
        waitReason(charging, batteryPercent, powerSave, thermalSevere, firstIndexDone, policy) ==
            null

    public fun waitReason(
        charging: Boolean,
        batteryPercent: Int,
        powerSave: Boolean,
        thermalSevere: Boolean,
        firstIndexDone: Boolean,
        policy: IndexPolicy,
    ): WaitReason? =
        when {
            thermalSevere -> WaitReason.Thermal
            powerSave -> WaitReason.PowerSaver
            charging -> null
            !firstIndexDone || policy.onlyWhileCharging -> WaitReason.Charger
            batteryPercent < policy.batteryThresholdPercent -> WaitReason.BatteryLow
            else -> null
        }
}

public class GovernorConfig(
    public val stillAfterFrameNanos: Long = 250 * MS,
    public val stillAfterTouchUpNanos: Long = 150 * MS,
    public val dutyWindowNanos: Long = SEC,
    public val laneShrinkFactor: Float = 0.75f,
    public val laneShrinkNanos: Long = 30 * SEC,
    /**
     * A frame-overrun ban is a short penalty, not a sentence: it expires on its own so a lane can
     * never stay banned for a whole foreground session (the documented Still->Gesture->Still
     * release needs a scroll, so a user who stops touching the screen would never get one).
     */
    public val laneBanNanos: Long = 10 * SEC,
    public val suspectWindowNanos: Long = 10 * SEC,
    public val suspectsToBan: Int = 3,
    public val compiledBatches: IntArray = intArrayOf(1, 4, 8, 16),
    public val speculationShare: Float = 0.15f,
    /** Floor so the very first dwell can speculate before any interactive time accrued. */
    public val speculationFloorNanos: Long = 300 * MS,
    public val speculationWindowNanos: Long = 600 * SEC,
    /**
     * Background/ScreenOff: the lane time one claimed bulk batch may occupy before the loop commits
     * and claims again. There is no frame to protect, and each item's quantum is still admitted
     * individually, so a batch is free to amortise the per-batch costs (one claim query, one
     * transaction, one WAL fsync, one lease acquire) across many items. Sizing a batch by the
     * interactive cap instead would hold every bulk stream at one item per transaction.
     */
    public val backgroundBatchNanos: Long = 15 * SEC,
)

/**
 * Frame-, thermal- and battery-aware governor (section 4). Not thread-safe: only the Conductor's
 * thread calls it. All decisions are O(1) and allocation-free except the overrun ring.
 */
private const val BULK_QUANTUM_CAP_NANOS = 15_000L * 1_000_000
private const val THERMAL_FORECAST_TTL_NANOS = 15 * SEC

public class Governor(
    private val clock: MonoClock,
    public val config: GovernorConfig = GovernorConfig(),
) {
    // Interaction inputs.
    private var touching = false
    private var scrolling = false
    private var lastTouchUpAt = Long.MIN_VALUE / 2
    private var lastFrameAt = Long.MIN_VALUE / 2
    private var appVisible = true
    private var screenOn = true
    private var vsyncNanos = 16_666_667L
    private var lastGpuNanos = 0L

    // System inputs.
    private var lastThermalHeadroom = Float.NaN
    private var lastThermalHeadroomAt = Long.MIN_VALUE / 2

    /** NaN means no recent forecast; the live severe-status gate still applies independently. */
    public val thermalHeadroom: Float
        get() =
            if (clock.nanos() - lastThermalHeadroomAt < THERMAL_FORECAST_TTL_NANOS)
                lastThermalHeadroom
            else Float.NaN

    public var thermalSevere: Boolean = false
        private set

    public var charging: Boolean = false
        private set

    public var batteryPercent: Int = 100
        private set

    public var powerSave: Boolean = false
        private set

    public var firstIndexDone: Boolean = false
        private set

    public var policy: IndexPolicy = IndexPolicy()
        private set

    public var bulkPaused: Boolean = false

    /** When the last thermal sample arrived, so a frozen monitor is visible instead of silent. */
    public var thermalSampledAtNanos: Long = Long.MIN_VALUE / 2
        private set

    private val windows = IntArray(BulkContext.entries.size)

    public val finishingNow: Boolean
        get() = windows[BulkContext.FinishNow.ordinal] > 0

    private val bulkWindowOpen: Boolean
        get() = windows.any { it > 0 }

    // Duty cycle per lane.
    private val dutyWindowStart = LongArray(Lane.entries.size)
    private val dutyUsed = LongArray(Lane.entries.size)

    // Feedback (section 4.3).
    private val laneShrinkUntil = LongArray(Lane.entries.size)
    private val laneBanUntil = LongArray(Lane.entries.size)
    private var banCyclePhase = 0
    private val suspectTimes = Array(Lane.entries.size) { LongArray(config.suspectsToBan) }
    private val suspectCursor = IntArray(Lane.entries.size)
    private val runningStart = LongArray(Lane.entries.size) { -1 }
    private val runningClass = arrayOfNulls<JobClass>(Lane.entries.size)
    private val runningStream = arrayOfNulls<StreamId>(Lane.entries.size)
    private val runningBlamed = BooleanArray(Lane.entries.size)
    private val recent = RecentQuanta(64)
    private val batchLimit = HashMap<StreamId, Int>()

    // Speculation waste budget (section 10.9): 10 s buckets over 10 min.
    private val specBuckets = 60
    private val interactiveNanos = LongArray(specBuckets)
    private val speculativeNanos = LongArray(specBuckets)
    private var specBucketIndex = 0L

    private var lastMode = GovernorMode.Still

    public fun onUi(signal: UiSignal) {
        when (signal) {
            is UiSignal.TouchDown -> touching = true
            is UiSignal.TouchUp -> {
                touching = false
                lastTouchUpAt = signal.atNanos
            }
            is UiSignal.ScrollStarted -> scrolling = true
            is UiSignal.ScrollSettled -> {
                scrolling = false
                lastTouchUpAt = maxOf(lastTouchUpAt, signal.atNanos)
            }
            is UiSignal.FrameActivity -> lastFrameAt = maxOf(lastFrameAt, signal.lastFrameNanos)
            is UiSignal.FrameOverrun -> onFrameOverrun(signal.startNanos, signal.endNanos)
            is UiSignal.FrameGpu -> {
                vsyncNanos = signal.vsyncPeriodNanos
                lastGpuNanos = signal.lastGpuNanos
            }
            is UiSignal.AppVisible -> {
                appVisible = signal.visible
                if (!signal.visible) {
                    touching = false
                    scrolling = false
                }
            }
            is UiSignal.ScreenOn -> screenOn = signal.on
            is UiSignal.ScreenEntered -> Unit
        }
    }

    public fun onSystem(signal: SystemSignal) {
        when (signal) {
            is SystemSignal.Thermal -> {
                // Android can return NaN indefinitely (unsupported or temporarily unavailable).
                // Retain a valid forecast briefly, never as a permanent thermal latch.
                if (signal.headroom.isFinite() && signal.headroom >= 0f) {
                    lastThermalHeadroom = signal.headroom
                    lastThermalHeadroomAt = clock.nanos()
                }
                thermalSevere = signal.severe
                thermalSampledAtNanos = clock.nanos()
            }
            is SystemSignal.Power -> {
                charging = signal.charging
                batteryPercent = signal.batteryPercent
                powerSave = signal.powerSave
            }
            is SystemSignal.Trim -> Unit
            is SystemSignal.FirstIndexDone -> firstIndexDone = signal.done
        }
    }

    public fun setPolicy(policy: IndexPolicy) {
        this.policy = policy
    }

    public fun openWindow(context: BulkContext) {
        windows[context.ordinal]++
    }

    public fun closeWindow(context: BulkContext) {
        if (windows[context.ordinal] > 0) windows[context.ordinal]--
    }

    public fun mode(now: Long = clock.nanos()): GovernorMode {
        val m =
            when {
                !screenOn -> GovernorMode.ScreenOff
                !appVisible -> GovernorMode.Background
                touching || scrolling -> GovernorMode.Gesture
                now - lastFrameAt < config.stillAfterFrameNanos ||
                    now - lastTouchUpAt < config.stillAfterTouchUpNanos -> GovernorMode.Animating
                else -> GovernorMode.Still
            }
        observe(m)
        return m
    }

    /** Ban release: a Still -> Gesture -> Still cycle after the ban (section 4.3). */
    private fun observe(m: GovernorMode) {
        if (m == lastMode) return
        lastMode = m
        // Frame protection only makes sense while frames are being drawn. With the app hidden or
        // the screen off, no Gesture ever arrives, so the documented release cycle could never
        // run: a lane banned during one scroll stayed banned for the whole background session and
        // silently starved that node (observed: embed.image never claimed while faces progressed).
        if (m == GovernorMode.Background || m == GovernorMode.ScreenOff) {
            relaxForBackground()
            return
        }
        if (laneBanUntil.none { it > clock.nanos() }) return
        if (banCyclePhase == 0 && m == GovernorMode.Gesture) banCyclePhase = 1
        else if (banCyclePhase == 1 && m == GovernorMode.Still) {
            laneBanUntil.fill(0L)
            banCyclePhase = 0
        }
    }

    /**
     * Background windows exist to make progress, not to protect a frame rate nobody is watching.
     * Drop lane bans, stale overrun suspicions, temporary lane shrink and the AIMD batch shrink
     * (which otherwise only halves, never recovers) so a long index does not degrade to one item
     * per quantum after a single bad overrun.
     */
    private fun relaxForBackground() {
        laneBanUntil.fill(0L)
        banCyclePhase = 0
        for (ring in suspectTimes) ring.fill(0L)
        suspectCursor.fill(0)
        laneShrinkUntil.fill(0L)
        batchLimit.clear()
    }

    public fun quantumCapNanos(mode: GovernorMode): Long =
        when (mode) {
            GovernorMode.Gesture -> 0L
            GovernorMode.Animating -> 8 * MS
            GovernorMode.Still -> 30 * MS
            GovernorMode.Background -> 250 * MS
            GovernorMode.ScreenOff -> 1000 * MS
        }

    public fun laneCapNanos(lane: Lane, mode: GovernorMode, now: Long): Long {
        val cap = quantumCapNanos(mode)
        return if (now < laneShrinkUntil[lane.ordinal]) (cap * config.laneShrinkFactor).toLong()
        else cap
    }

    /**
     * The cap a bulk loop uses to size its next claim ([bulkBatch]).
     *
     * A batch is not one quantum: bulk executors issue one bounded quantum *per item* (one decode,
     * one invoke), and the governor admits each of those separately against [laneCapNanos]. So this
     * cap only decides how much lane time one claim may occupy before the results are committed.
     * Foreground keeps the interactive cap (a Still window is duty-cycle budgeted anyway and a
     * gesture must be able to stop bulk at the next item). Background/ScreenOff use
     * [GovernorConfig.backgroundBatchNanos], because there is no frame to protect and the per-item
     * admission still bounds every quantum.
     */
    public fun bulkBatchCapNanos(lane: Lane, mode: GovernorMode, now: Long): Long =
        when (mode) {
            GovernorMode.Gesture,
            GovernorMode.Animating -> quantumCapNanos(GovernorMode.Still)
            GovernorMode.Still -> laneCapNanos(lane, mode, now)
            GovernorMode.Background,
            GovernorMode.ScreenOff -> config.backgroundBatchNanos
        }

    private val thermalReadyAt = LongArray(Lane.entries.size)

    private fun bulkHeatBlocked(): Boolean = thermalSevere || thermalHeadroom >= 1f

    private fun forecastFraction(): Float {
        val forecast = thermalHeadroom
        return if (forecast.isFinite()) (1f - (forecast - 0.5f) / 0.5f).coerceIn(0.1f, 1f) else 1f
    }

    private fun thermalPacing(lane: Lane, now: Long): Boolean =
        thermalHeadroom > 0.85f &&
            lane != Lane.Net &&
            lane != Lane.Decode &&
            now < thermalReadyAt[lane.ordinal]

    /** Foreground bulk duty cycle d (section 4.2). */
    public fun dutyCycle(): Float {
        if (powerSave || thermalSevere) return 0f
        if (bulkWindowOpenNow() && (finishingNow || !visible))
            return if (bulkHeatBlocked()) 0f else forecastFraction()
        val headroom = thermalHeadroom
        // An unavailable optional forecast is not a measured zero. Report NaN above and use
        // live system status for admission; keep the normal duty budget finite here.
        val thermal =
            if (headroom.isFinite()) (1f - (headroom - 0.5f) / 0.35f).coerceIn(0f, 1f) else 1f
        return thermal * if (charging) 1f else 0.5f
    }

    private val lowBattery: Boolean
        get() = batteryPercent < 20 && !charging

    private val visible: Boolean
        get() = appVisible && screenOn

    /** A user-selected pause while Gallery is closed; never changes the explicit pause flag. */
    public val backgroundPaused: Boolean
        get() = !appVisible && !policy.backgroundEnabled && !finishingNow

    /** Why bulk is not running right now, or null if it may run. */
    public fun bulkWaitReason(
        now: Long = clock.nanos(),
        interactiveWaiting: Boolean = false,
    ): WaitReason? {
        if (!policy.understandingEnabled) return WaitReason.Consent
        BulkPowerPolicy.waitReason(
                charging,
                batteryPercent,
                powerSave,
                bulkHeatBlocked(),
                firstIndexDone,
                policy,
            )
            ?.let {
                return it
            }
        val m = mode(now)
        // An explicit Finish-now / foreground-index window is allowed to work while the UI is
        // being used; only real power/thermal limits above may stop it. A user-visible C0 request
        // (search, a query encode) also owns the phone: indexing waits until it is served.
        if (
            !finishingNow &&
                (interactiveWaiting || m == GovernorMode.Gesture || m == GovernorMode.Animating)
        )
            return WaitReason.DeviceInUse
        return null
    }

    /**
     * The admission predicate (sections 1.4, 2.4, 4.2, 4.5). C0 is always admissible on CPU/NPU;
     * everything else must fit the lane's quantum cap in the current mode.
     */
    public fun bulkWindowOpenNow(): Boolean = windows.any { it > 0 }

    /**
     * Model loading is infrastructure, not a user-visible quantum: bulk loads require an open work
     * window and thermal clearance, independent of the 30 ms interactive cap. Otherwise a load
     * request submitted just before a window opens can sit forever and starve the queue.
     *
     * A load that a user-visible request needs is also infrastructure *outside* a window. Search on
     * a foreground phone opens no bulk window, so gating every load on one meant the text encoder
     * could never be loaded: the SearchLikely warm stayed on disk and a text query waited for a
     * model that was only admitted while indexing, until its deadline cancelled it. Interactive
     * (C0), visible (C1) and hinted loads are admitted on their own; bulk loads still wait for a
     * window, so background work cannot pull models in whenever it likes.
     */
    public fun admitsLoad(
        lane: Lane,
        cls: JobClass = JobClass.C3,
        hinted: Boolean = false,
    ): Boolean = loadRefusal(lane, cls, hinted) == null

    /**
     * Why a model load on [lane] is refused right now, or null if it is admitted. Pure and
     * allocation-free apart from the diagnostic string, which callers only build when they are
     * already about to log. [admitsLoad] is exactly this predicate, so a logged refusal can never
     * disagree with the decision the Conductor took.
     */
    public fun loadRefusal(lane: Lane, cls: JobClass, hinted: Boolean): String? =
        when {
            cls.ordinal >= JobClass.C3.ordinal && backgroundPaused -> "background-disabled"
            lane != Lane.Net &&
                lane != Lane.Decode &&
                !finishingNow &&
                isLaneBanned(lane, clock.nanos()) -> "laneBanned(${lane.trackName})"
            thermalSevere -> "thermalSevere"
            cls != JobClass.C0 &&
                (thermalHeadroom >= 1f || (thermalHeadroom > 0.85f && cls != JobClass.C3)) ->
                "thermalForecast"
            cls == JobClass.C3 && thermalPacing(lane, clock.nanos()) -> "thermalPacing"
            bulkWindowOpenNow() -> null
            !visible && cls.ordinal < JobClass.C3.ordinal -> null
            hinted || cls.ordinal <= JobClass.C1.ordinal -> null
            else -> "noBulkWindow(cls=${cls.name})"
        }

    /** Banned lanes for one diagnostic line, e.g. `ml/cpu-big,ml/npu` or `none`. */
    public fun bannedLanes(): String {
        val now = clock.nanos()
        return Lane.entries
            .filter { now < laneBanUntil[it.ordinal] }
            .joinToString(",") { it.trackName }
            .ifEmpty { "none" }
    }

    /** One-line decision state for admission diagnostics; Conductor thread only. */
    public fun describe(now: Long): String =
        "mode=${mode(now)} window=${bulkWindowOpenNow()} visible=$visible " +
            "thermalSevere=$thermalSevere headroom=$thermalHeadroom " +
            "thermalAgeMs=${(now - thermalSampledAtNanos) / MS} bannedLanes=${bannedLanes()}"

    public fun admits(
        cls: JobClass,
        lane: Lane,
        predictedNanos: Long,
        gpuNanos: Long,
        now: Long,
    ): Boolean {
        if (
            cls.ordinal >= JobClass.C3.ordinal && (!policy.understandingEnabled || backgroundPaused)
        )
            return false
        val m = mode(now)
        val hot = thermalSevere || thermalHeadroom > 0.85f
        if (cls == JobClass.C0) {
            if (
                lane == Lane.Gpu &&
                    visible &&
                    (m == GovernorMode.Gesture ||
                        (m == GovernorMode.Animating && !InteractiveWork.isActive))
            ) {
                // Frame-gap slotting: only if the GPU work fits the gap this frame leaves. A
                // user-visible search (InteractiveWork) is exempt during Animating: its own
                // loading sparkle/timer can keep the UI in Animating forever, and a ~200 ms encode
                // can never fit a frame gap. Gestures keep the strict rule; no finger waits.
                return gpuNanos <= vsyncNanos - lastGpuNanos - 2 * MS
            }
            return true
        }
        if (lane != Lane.Net && lane != Lane.Decode && !finishingNow && isLaneBanned(lane, now))
            return false
        // Thermal emergency or headroom > 0.85: only C0 runs (sections 4.2, 9).
        if (hot && cls != JobClass.C3) return false
        if (cls == JobClass.C3 && thermalPacing(lane, now)) return false
        // Background/ScreenOff bulk has no frame to protect: a cold first invoke can legitimately
        // exceed the 250 ms/1 s interactive cap. Use the same generous bulk cap as Finish now so a
        // single slow sample cannot veto all later work.
        val bulkBackground =
            cls.ordinal >= JobClass.C3.ordinal &&
                (m == GovernorMode.Background || m == GovernorMode.ScreenOff) &&
                bulkWindowOpen
        val cap =
            if (finishingNow || bulkBackground)
                maxOf(laneCapNanos(lane, m, now), BULK_QUANTUM_CAP_NANOS)
            else laneCapNanos(lane, m, now)
        if (predictedNanos > cap && lane != Lane.Net) return false
        return when (cls) {
            JobClass.C0 -> true
            JobClass.C1 ->
                when (m) {
                    GovernorMode.Gesture -> false
                    GovernorMode.Animating ->
                        lane == Lane.Npu || lane == Lane.CpuLittle || lane == Lane.Decode
                    else -> true
                }
            JobClass.C2 -> {
                if (!policy.speculationEnabled || powerSave || lowBattery) return false
                if (m != GovernorMode.Still) return false
                if (lane == Lane.Gpu || lane == Lane.CpuBig) return false
                speculationAllowed(now, predictedNanos)
            }
            JobClass.C3 -> {
                if (bulkPaused || powerSave || lowBattery) return false
                if (
                    !BulkPowerPolicy.allows(
                        charging,
                        batteryPercent,
                        powerSave,
                        bulkHeatBlocked(),
                        firstIndexDone,
                        policy,
                    )
                )
                    return false
                when (m) {
                    GovernorMode.Gesture,
                    GovernorMode.Animating -> false
                    GovernorMode.Still ->
                        if (finishingNow) true
                        else
                            (lane == Lane.CpuLittle || lane == Lane.Npu || lane == Lane.Decode) &&
                                dutyFits(lane, predictedNanos, now)
                    GovernorMode.Background,
                    GovernorMode.ScreenOff -> bulkWindowOpen
                }
            }
            JobClass.C4 ->
                !bulkPaused &&
                    charging &&
                    (!visible) &&
                    thermalHeadroom < 0.5f &&
                    !thermalSevere &&
                    bulkWindowOpen
        }
    }

    private fun dutyFits(lane: Lane, predicted: Long, now: Long): Boolean {
        val i = lane.ordinal
        if (now - dutyWindowStart[i] >= config.dutyWindowNanos) {
            dutyWindowStart[i] = now
            dutyUsed[i] = 0
        }
        val budget = (dutyCycle() * config.dutyWindowNanos).toLong()
        return dutyUsed[i] + predicted <= budget
    }

    /** Earliest time an admission decision can change without a new event (timer wake-up). */
    public fun nextWakeAt(now: Long): Long {
        var t = Long.MAX_VALUE
        if (thermalHeadroom > 0.85f) {
            for (ready in thermalReadyAt) if (ready > now) t = minOf(t, ready)
        }
        val forecastExpiresAt = lastThermalHeadroomAt + THERMAL_FORECAST_TTL_NANOS
        if (lastThermalHeadroom.isFinite() && forecastExpiresAt > now)
            t = minOf(t, forecastExpiresAt)
        val stillAt =
            maxOf(
                lastFrameAt + config.stillAfterFrameNanos,
                lastTouchUpAt + config.stillAfterTouchUpNanos,
            )
        if (stillAt > now) t = minOf(t, stillAt)
        for (i in dutyWindowStart.indices) {
            val end = dutyWindowStart[i] + config.dutyWindowNanos
            if (end > now) t = minOf(t, end)
            val shrink = laneShrinkUntil[i]
            if (shrink > now) t = minOf(t, shrink)
            val ban = laneBanUntil[i]
            if (ban > now) t = minOf(t, ban)
        }
        return t
    }

    public fun onQuantumStart(lane: Lane, cls: JobClass, stream: StreamId?, now: Long) {
        runningStart[lane.ordinal] = now
        runningClass[lane.ordinal] = cls
        runningStream[lane.ordinal] = stream
        runningBlamed[lane.ordinal] = false
    }

    /** Accounting after each quantum: duty cycle, waste budget, AIMD additive increase. */
    public fun onQuantumEnd(lane: Lane, cls: JobClass, stream: StreamId?, start: Long, end: Long) {
        val i = lane.ordinal
        runningStart[i] = -1
        runningClass[i] = null
        runningStream[i] = null
        val dur = end - start
        if (
            cls == JobClass.C3 &&
                thermalHeadroom > 0.85f &&
                !bulkHeatBlocked() &&
                lane != Lane.Net &&
                lane != Lane.Decode
        ) {
            val rest = (dur.coerceAtLeast(0) * (1.0 / forecastFraction() - 1.0)).toLong()
            thermalReadyAt[i] = end + rest.coerceAtMost(60 * SEC)
        }
        if (cls == JobClass.C3 || cls == JobClass.C4) dutyUsed[i] += dur
        rollSpec(end)
        val b = (specBucketIndex % specBuckets).toInt()
        when (cls) {
            JobClass.C0,
            JobClass.C1 -> interactiveNanos[b] += dur
            JobClass.C2 -> speculativeNanos[b] += dur
            else -> Unit
        }
        if (cls != JobClass.C0) recent.add(lane, cls, stream, start, end)
        val blamed = runningBlamed[i]
        runningBlamed[i] = false
        if (stream != null && cls >= JobClass.C3 && !blamed) {
            val limit = batchLimit[stream] ?: config.compiledBatches.last()
            if (limit < config.compiledBatches.last()) batchLimit[stream] = limit + 1
        }
    }

    private fun rollSpec(now: Long) {
        val idx = now / (config.speculationWindowNanos / specBuckets)
        while (specBucketIndex < idx) {
            specBucketIndex++
            val b = (specBucketIndex % specBuckets).toInt()
            interactiveNanos[b] = 0
            speculativeNanos[b] = 0
            if (idx - specBucketIndex > specBuckets) specBucketIndex = idx - specBuckets
        }
    }

    private fun speculationAllowed(now: Long, predicted: Long): Boolean {
        rollSpec(now)
        val inter = interactiveNanos.sum()
        val spec = speculativeNanos.sum()
        val allowance =
            maxOf((inter * config.speculationShare).toLong(), config.speculationFloorNanos)
        return spec + predicted <= allowance
    }

    /** Feedback (section 4.3): blame the overlapping non-C0 quanta. */
    private fun onFrameOverrun(start: Long, end: Long) {
        val now = clock.nanos()
        // Currently running quanta overlap if they started before the frame ended.
        for (i in runningStart.indices) {
            val s = runningStart[i]
            val c = runningClass[i] ?: continue
            if (s in 0..end && c != JobClass.C0 && !runningBlamed[i]) {
                runningBlamed[i] = true
                blame(Lane.entries[i], runningStream[i], now)
            }
        }
        recent.forEachOverlapping(start, end) { lane, stream -> blame(lane, stream, now) }
    }

    private fun blame(lane: Lane, stream: StreamId?, now: Long) {
        if (stream != null) {
            val limit = batchLimit[stream] ?: config.compiledBatches.last()
            batchLimit[stream] = maxOf(1, limit / 2)
        }
        val i = lane.ordinal
        laneShrinkUntil[i] = now + config.laneShrinkNanos
        val ring = suspectTimes[i]
        ring[suspectCursor[i]] = now
        suspectCursor[i] = (suspectCursor[i] + 1) % ring.size
        if (ring.all { it != 0L && now - it <= config.suspectWindowNanos }) {
            laneBanUntil[i] = now + config.laneBanNanos
            banCyclePhase = 0
            ring.fill(0L)
            MlLog.info("lane banned ${lane.trackName} for ${config.laneBanNanos / MS}ms")
        }
    }

    /**
     * Batch for the next bulk quantum (section 5): the largest compiled shape <= the AIMD limit
     * whose predicted p95 fits the cap.
     */
    public fun bulkBatch(stream: StreamId, cap: Long, predictedForBatch: (Int) -> Long): Int {
        val limit = batchLimit[stream] ?: config.compiledBatches.last()
        var best = 1
        for (b in config.compiledBatches) {
            if (b > limit) break
            if (predictedForBatch(b) <= cap) best = b
        }
        return best
    }

    public fun batchLimit(stream: StreamId): Int =
        batchLimit[stream] ?: config.compiledBatches.last()

    public fun isLaneBanned(lane: Lane, now: Long = clock.nanos()): Boolean =
        now < laneBanUntil[lane.ordinal]

    /** Ring of recently finished non-C0 quanta for overrun attribution. */
    private class RecentQuanta(size: Int) {
        private val lanes = arrayOfNulls<Lane>(size)
        private val streams = arrayOfNulls<StreamId>(size)
        private val starts = LongArray(size)
        private val ends = LongArray(size)
        private var cursor = 0

        fun add(lane: Lane, cls: JobClass, stream: StreamId?, start: Long, end: Long) {
            lanes[cursor] = lane
            streams[cursor] = stream
            starts[cursor] = start
            ends[cursor] = end
            cursor = (cursor + 1) % lanes.size
        }

        inline fun forEachOverlapping(start: Long, end: Long, block: (Lane, StreamId?) -> Unit) {
            for (i in lanes.indices) {
                val lane = lanes[i] ?: continue
                if (starts[i] < end && ends[i] > start) {
                    block(lane, streams[i])
                    lanes[i] = null // blame once
                }
            }
        }
    }
}
