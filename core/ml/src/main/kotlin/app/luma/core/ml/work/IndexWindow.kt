package app.luma.core.ml.work

import app.luma.core.ml.api.BulkPhase
import app.luma.core.ml.api.RuntimeState
import app.luma.core.model.WaitReason

/**
 * How a bulk window ends, and what the next window should be.
 *
 * Completion is a claim, and a claim must come from a durable source: the ledger's pending rows,
 * not a snapshot of the live DAG. `MlRuntime.dagState` is replaced by a pack refresh, and residency
 * can report a model Absent while files are being promoted, which publishes an empty node set for a
 * while. Reading that snapshot as "nothing left" ended a window on 16 November 2026 with ~20.5k
 * `embed.image` rows still queued and coverage at 10%; every row then sat still because WorkManager
 * had been told SUCCEEDED ([RuntimeState.bulkRemaining] is now the durable count for exactly this
 * reason).
 *
 * The same honesty applies to the *wait*: only a governor wait reason may pause a drain. A pause is
 * not a failed attempt, so it must never inherit WorkManager's linear retry backoff — at attempt 89
 * that was `30 s × 89` ≈ 44.5 min between windows on a phone that only needed to cool down.
 *
 * The unique name below is the WorkManager work a window belongs to. One name per kind: repeated
 * triggers cannot run two workers, and a close can only append to the window it came from.
 */
internal enum class IndexWindowKind(val key: String, val uniqueName: String) {
    Charging("charging", "luma-index-charging"),
    Battery("battery", "luma-index-battery"),

    /** A one-shot capture pass (expedited, storage-only): it may not own the drain. */
    Fresh("fresh", "luma-index-fresh");

    /**
     * The chain this window hands its remaining work to when it closes on a gate or a window limit.
     *
     * `Fresh` is the one kind that cannot own the drain: a capture pass is expedited, carries no
     * charging constraint and may be REPLACEd by the next capture, so a successor on its own chain
     * would either run outside policy or be cancelled by the next photo. It hands the corpus to the
     * charging chain instead — the one chain `schedule()` always keeps.
     *
     * This property is the whole fix for 16 November 2026, 09:36. `follow()` used to return early
     * for `Fresh`, so a gate close on a capture pass — or on any work item enqueued by a build that
     * predated [IndexScheduler.KEY_WINDOW], which also maps to `Fresh` — logged `next=successor
     * delayMs=120000` and then never called WorkManager at all. The close line promised a successor
     * the code had already decided not to create, the worker returned success, and the unique chain
     * ended SUCCEEDED with 65,969 rows queued.
     */
    val successor: IndexWindowKind
        get() =
            when (this) {
                Charging -> Charging
                Battery -> Battery
                Fresh -> Charging
            }

    companion object {
        /**
         * An unkeyed request is the charging chain, not a capture pass. Work enqueued by a build
         * that predates successor windows carries no key; it is a full drain window that happens to
         * be unnamed, so it must hand its work to the chain that owns the drain. Treating it as
         * `Fresh` (the previous behaviour) made every pre-upgrade work item the one kind that could
         * end the drain for good — which is exactly what happened after the 09:27 install.
         */
        fun of(key: String?): IndexWindowKind = entries.firstOrNull { it.key == key } ?: Charging
    }
}

/** Why the drain itself must not continue: consent or an explicit user action, not a gate. */
internal enum class StopReason {
    Paused,
    ConsentOff,
}

/** A closed bulk window, in the vocabulary the successor request needs. */
internal sealed interface WindowEnd {
    /** Rows the durable ledger still holds. Never read from the DAG snapshot. */
    val remaining: Int

    /**
     * The durable count was zero for [samples] samples spanning [spanMillis], with at least one
     * enabled space ([phase] is `Complete`) or after the cold-start grace (`Idle`).
     */
    data class Complete(
        override val remaining: Int,
        val phase: BulkPhase,
        val samples: Int,
        val spanMillis: Long,
    ) : WindowEnd

    /** The governor closed a power gate. The device is hot, unplugged or low; nothing failed. */
    data class Gate(val reason: WaitReason, override val remaining: Int) : WindowEnd

    /** Consent went away or the user paused: stay stopped until something asks again. */
    data class Stopped(val reason: StopReason, override val remaining: Int) : WindowEnd

    /** The ~9 min window ended with work left and the gate open. */
    data class Continue(override val remaining: Int, val delayMillis: Long = 0L) : WindowEnd

    /** The runtime is not answering (the `:ml` binder died). A genuine failure. */
    data class Unreachable(override val remaining: Int) : WindowEnd
}

/** What the worker does after a window closes. */
internal sealed interface WindowPlan {
    /** The drain is finished or must stay stopped. No successor, no retry. */
    data object Finish : WindowPlan

    /** A genuine failure: WorkManager's own linear backoff, never a fresh successor. */
    data object Retry : WindowPlan

    /**
     * A fresh request for [target], [delayMillis] from now. A fresh request, not `Result.retry()`,
     * so a pause never multiplies the delay by the number of times the phone has been hot. [streak]
     * counts consecutive gate closes inside this chain, capped by [gateDelayMillis].
     */
    data class Follow(
        val target: IndexWindowKind,
        val delayMillis: Long,
        val streak: Int,
    ) : WindowPlan
}

/** Three samples at least this far apart, ~10 s of `Complete`, before completion is believed. */
internal const val BULK_SAMPLE_GAP_MILLIS: Long = 5_000L

internal const val BULK_REQUIRED_SAMPLES: Int = 3

/**
 * A cold-start grace: a just-bound runtime publishes Idle/Complete before it has claimed anything.
 */
internal const val BULK_GRACE_MILLIS: Long = 20_000L

/** A dead binder is a failure, not a slow window. */
internal const val BULK_UNREACHABLE_MILLIS: Long = 45_000L

/** The first successor after a gate: two minutes. */
internal const val GATE_FIRST_DELAY_MILLIS: Long = 120_000L

/** The second: four minutes (a phone that is still hot two minutes later needs longer). */
internal const val GATE_SECOND_DELAY_MILLIS: Long = 240_000L

/** The floor once a gate has closed twice: five minutes. Never `30 s × attempt_count`. */
internal const val GATE_MAX_DELAY_MILLIS: Long = 300_000L

/** Delay before the next window after [streak] consecutive gate closes: 2, 4, then 5 minutes. */
internal fun gateDelayMillis(streak: Int): Long =
    when {
        streak <= 0 -> GATE_FIRST_DELAY_MILLIS
        streak == 1 -> GATE_SECOND_DELAY_MILLIS
        else -> GATE_MAX_DELAY_MILLIS
    }

/**
 * The next window for a closed one. A gate pause or a window-limit continuation is a success-shaped
 * chain (a fresh request on the same unique work); only [WindowEnd.Unreachable] is a failure and
 * keeps WorkManager's backoff.
 */
internal fun planWindow(
    end: WindowEnd,
    window: IndexWindowKind,
    gateStreak: Int,
): WindowPlan =
    when (end) {
        is WindowEnd.Complete,
        is WindowEnd.Stopped -> WindowPlan.Finish
        is WindowEnd.Unreachable -> WindowPlan.Retry
        // Work is left and the gate is open: the next window starts at once unless the last window
        // only ended because the user was holding the phone (then it waits like a gate). The ~9 min
        // window was the pacing, not a pause, so it adds no delay of its own.
        is WindowEnd.Continue -> WindowPlan.Follow(window.successor, end.delayMillis, streak = 0)
        is WindowEnd.Gate ->
            // A battery window cannot satisfy a charger gate. The app's own schedule() owns that
            // decision ("Only while charging" turned on); appending another window would keep the
            // battery chain alive against the user's setting.
            if (window == IndexWindowKind.Battery && end.reason == WaitReason.Charger) {
                WindowPlan.Finish
            } else {
                WindowPlan.Follow(window.successor, gateDelayMillis(gateStreak), gateStreak + 1)
            }
    }

/**
 * The one owner of "is this bulk window over?". Fed the coarse [RuntimeState] (~4 Hz) and the
 * window's elapsed time, it answers `null` (still open) or a [WindowEnd].
 *
 * Completion needs all three of: the durable count is zero, the phase is `Complete` or `Idle`, and
 * that zero held for three samples at least five seconds apart. `Complete` is only published with a
 * supported space (`total > 0`), i.e. with a stream that can claim work, so a `Complete` sample is
 * itself evidence the bulk loops are up; `Idle` can also mean "the graph is rebuilding", which is
 * why it waits for the grace and the sustained samples.
 */
internal class BulkWindowWatch(
    private val graceMillis: Long = BULK_GRACE_MILLIS,
    private val sampleGapMillis: Long = BULK_SAMPLE_GAP_MILLIS,
    private val requiredSamples: Int = BULK_REQUIRED_SAMPLES,
    private val unreachableMillis: Long = BULK_UNREACHABLE_MILLIS,
) {
    private var samples = 0
    private var firstSampleAt = Long.MIN_VALUE
    private var lastSampleAt = Long.MIN_VALUE

    fun observe(elapsedMillis: Long, state: RuntimeState): WindowEnd? {
        if (!state.connected) {
            // A dead binder tells us nothing about the ledger, so it cannot confirm a zero.
            reset()
            return if (elapsedMillis >= unreachableMillis) {
                WindowEnd.Unreachable(state.bulkRemaining)
            } else {
                null
            }
        }
        if (!state.understandingEnabled) {
            return WindowEnd.Stopped(StopReason.ConsentOff, state.bulkRemaining)
        }
        if (state.bulkPhase == BulkPhase.Paused) {
            return WindowEnd.Stopped(StopReason.Paused, state.bulkRemaining)
        }
        // The app is being used. Interactive work has the phone; keep the window and let the
        // governor lift this as soon as the app rests, rather than churning successors.
        if (state.waitingFor == WaitReason.DeviceInUse) {
            reset()
            return null
        }
        if (state.waitingFor == WaitReason.Consent) {
            return WindowEnd.Stopped(StopReason.ConsentOff, state.bulkRemaining)
        }
        state.waitingFor?.let {
            return WindowEnd.Gate(it, state.bulkRemaining)
        }

        if (state.bulkRemaining > 0) {
            reset()
            return null
        }
        // A zero count is only a completion claim if the runtime can also tell us there is an
        // enabled space; `Running` with a zero count is a contradiction, not a finished drain.
        if (state.bulkPhase != BulkPhase.Complete && state.bulkPhase != BulkPhase.Idle) {
            reset()
            return null
        }
        if (elapsedMillis < graceMillis) return null
        if (lastSampleAt != Long.MIN_VALUE && elapsedMillis - lastSampleAt < sampleGapMillis) {
            return null
        }
        if (samples == 0) firstSampleAt = elapsedMillis
        samples++
        lastSampleAt = elapsedMillis
        if (samples < requiredSamples) return null
        val span = elapsedMillis - firstSampleAt
        val phase = state.bulkPhase
        val sampleCount = samples
        reset()
        return WindowEnd.Complete(state.bulkRemaining, phase, sampleCount, span)
    }

    private fun reset() {
        samples = 0
        firstSampleAt = Long.MIN_VALUE
        lastSampleAt = Long.MIN_VALUE
    }
}

/**
 * The window-end evidence line. It names the source of the count (`durable-ledger`), the confidence
 * (`measured` when the runtime reported the predicate, `inferred` for the window-limit decision),
 * and what the successor request is — so the next reader can tell a real completion from a snapshot
 * that happened to read zero.
 */
internal fun WindowEnd.describe(
    window: IndexWindowKind,
    plan: WindowPlan,
    elapsedMillis: Long,
): String {
    val head =
        "bulk window end window=${window.key} elapsedMs=$elapsedMillis remaining=$remaining " +
            "source=durable-ledger"
    return when (this) {
        is WindowEnd.Complete ->
            "$head decision=complete phase=$phase confidence=measured samples=$samples " +
                "spanMs=$spanMillis ${plan.describe()}"
        is WindowEnd.Gate ->
            "$head decision=gate reason=$reason confidence=measured ${plan.describe()}"
        is WindowEnd.Stopped ->
            "$head decision=stopped reason=$reason confidence=measured ${plan.describe()}"
        is WindowEnd.Continue ->
            "$head decision=continue reason=window-limit confidence=inferred ${plan.describe()}"
        is WindowEnd.Unreachable ->
            "$head decision=unreachable reason=binder-dead confidence=measured ${plan.describe()}"
    }
}

private fun WindowPlan.describe(): String =
    when (this) {
        WindowPlan.Finish -> "next=none"
        WindowPlan.Retry -> "next=retry backoff=workmanager-linear"
        is WindowPlan.Follow ->
            "next=successor target=${target.key} delayMs=$delayMillis streak=$streak attempt=0"
    }
