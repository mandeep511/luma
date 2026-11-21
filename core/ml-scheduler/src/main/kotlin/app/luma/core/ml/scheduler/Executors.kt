package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.ResidencyLevel

/**
 * What a running job may do. Every bounded step goes through [quantum]; nothing else touches a
 * lane. Implemented by the runtime; task and node executors receive it.
 */
public interface QuantumScope {
    public val jobClass: JobClass

    /** Absolute monotonic deadline (Long.MAX_VALUE if none); executors use it to degrade. */
    public val deadlineNanos: Long

    public val clock: MonoClock

    public val costs: CostModel

    /**
     * Waits for admission on one of [spec]'s lanes, runs [work] there (non-cancellable once
     * started, like a LiteRT invoke), then yields back to the Conductor. If the job was cancelled
     * during the invoke the result is dropped (Abandoned) and this throws.
     */
    public suspend fun <T> quantum(spec: QuantumSpec, work: suspend () -> T): T

    /**
     * Pins [model] and climbs it to [target] via Load quanta, evicting by retention value as
     * needed. Null when the weights are absent (job goes Blocked -> feature shows non-ML state).
     * Close the lease when done.
     */
    public suspend fun acquire(
        model: ModelId,
        target: ResidencyLevel = ResidencyLevel.Hot,
    ): ModelLease?

    /**
     * Coalescing (singleflight) for a sub-result: jobs with the same [key] share one execution; the
     * shared job inherits the most urgent waiter's class (priority inheritance).
     */
    public suspend fun <T> shared(key: ResultKey, compute: suspend QuantumScope.() -> T): T
}

/** Plan derived from a [Hint] by the executor (section 2.5). */
public class HintPlan(
    public val warm: List<Pair<ModelId, ResidencyLevel>> = emptyList(),
    /** C1 for press-down warms that must land before the transition ends; C2 otherwise. */
    public val warmClass: JobClass = JobClass.C2,
    /** Speculative tasks (C2, waste-budgeted); results are cached for the real request. */
    public val speculative: List<MlTask<*>> = emptyList(),
    /** Bulk stream weight multipliers while the lease is open (PeopleOpen: faces x4). */
    public val streamBoost: Map<StreamId, Double> = emptyMap(),
) {
    public companion object {
        public val None: HintPlan = HintPlan()
    }
}

/** Executes [MlTask]s with real (or fake) models. One implementation per process. */
public interface TaskExecutor {
    /** Coalescing key for identical tasks (null = never coalesce). */
    public fun resultKey(task: MlTask<*>): ResultKey? = null

    /** [emit] sends an anytime partial (stage increasing). Return the final result. */
    public suspend fun <R> execute(
        scope: QuantumScope,
        task: MlTask<R>,
        emit: suspend (value: R, stage: Int) -> Unit,
    ): MlResult<R>

    public fun hintPlan(hint: Hint): HintPlan = HintPlan.None

    /** Tombstone vectors of deleted/revoked assets (privacy: immediate). */
    public suspend fun onForget(assets: List<AssetId>) {}

    /** Hide/unhide in every scan (locked, excluded). */
    public suspend fun onHidden(assets: List<AssetId>, hidden: Boolean) {}

    /** Trim notification: drop the segmentation session and other per-image RAM state. */
    public fun onTrim(level: TrimLevel) {}
}

public sealed interface BulkOutcome {
    public val fp: ContentFp

    public data class Done(override val fp: ContentFp, val output: NodeOutput) : BulkOutcome

    public data class Skip(override val fp: ContentFp, val reason: String) : BulkOutcome

    public data class Fail(
        override val fp: ContentFp,
        val crashAttributed: Boolean,
        val message: String?,
    ) : BulkOutcome
}

/**
 * Executes one DAG node for a batch of assets. Must make results durable in WAL order before
 * returning: vectors appended + fsynced once per quantum, then the runtime commits the ledger.
 */
public interface BulkNodeExecutor {
    public val node: String

    /** Image pipelines skip video unless a real frame-based executor explicitly opts in. */
    public val supportsVideo: Boolean
        get() = false

    /** Maximum atomic claim; nodes with expensive per-photo work can publish each photo. */
    public val maxBatch: Int
        get() = Int.MAX_VALUE

    /** Predicted p95 for a batch of [batch] on the node's lane (for batch sizing). */
    public fun predictedNanos(batch: Int): Long

    public suspend fun run(scope: QuantumScope, items: List<ClaimedItem>): List<BulkOutcome>
}

/** Content fingerprint stage (section 3.3); null when the asset can't be read. */
public interface Fingerprinter {
    public suspend fun fingerprint(scope: QuantumScope, asset: AssetRef): ContentFp?
}

/** Tiny persisted runtime flags. */
public interface RuntimePrefs {
    public var firstIndexDone: Boolean
    public var bulkPaused: Boolean
        get() = false
        set(value) {}

    public var indexPolicy: app.luma.core.ml.api.IndexPolicy

    public class InMemory(
        override var firstIndexDone: Boolean = false,
        override var indexPolicy: app.luma.core.ml.api.IndexPolicy =
            app.luma.core.ml.api.IndexPolicy(),
        override var bulkPaused: Boolean = false,
    ) : RuntimePrefs
}
