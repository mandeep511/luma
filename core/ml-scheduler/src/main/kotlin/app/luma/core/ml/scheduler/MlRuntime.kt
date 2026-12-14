package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.BulkOrigin
import app.luma.core.ml.api.BulkPhase
import app.luma.core.ml.api.BulkPlan
import app.luma.core.ml.api.Coverage
import app.luma.core.ml.api.GovernorMode
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.HintLease
import app.luma.core.ml.api.IndexPolicy
import app.luma.core.ml.api.InteractiveWork
import app.luma.core.ml.api.Ml
import app.luma.core.ml.api.MlControl
import app.luma.core.ml.api.MlError
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.ModelPresence
import app.luma.core.ml.api.Partial
import app.luma.core.ml.api.Priority
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.api.RuntimeState
import app.luma.core.ml.api.SupersessionKey
import app.luma.core.ml.api.UiSignal
import app.luma.core.ml.api.UnavailableReason
import app.luma.core.model.IndexSpace
import app.luma.core.model.WaitReason
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/** Thrown inside a bulk job when a C0 load needs its model's memory (section 1.3 item 4). */
/**
 * Release the claimed batch without burning an attempt. [backoffMillis] is how long the bulk loop
 * waits before claiming again: the default is one scheduling turn (50 ms), a load that had to park
 * (no room, lane busy) asks for far longer so it cannot re-enter the admission queue every turn.
 */
public class CheckpointRequested(val backoffMillis: Long = 50L) :
    CancellationException("checkpoint requested")

/**
 * The runtime: [Ml] + [MlControl] over the Conductor. Hosted in the `:ml` process by :core:ml (and
 * in-process for tests and the single-process fallback). One instance per process.
 *
 * Threads: the Conductor runs on [conductorDispatcher] (single thread); job control flow runs on
 * [control]; quanta run on [lanes]. Nothing here ever runs on the caller's thread beyond enqueuing
 * a message, so every member is main-safe.
 */
public class MlRuntime(
    private val scope: CoroutineScope,
    private val control: CoroutineDispatcher,
    conductorDispatcher: CoroutineDispatcher,
    private val lanes: LaneDispatchers,
    enabledLanes: Set<Lane>,
    private val clock: MonoClock,
    private val wall: WallClock,
    private val executor: TaskExecutor,
    bulkExecutors: List<BulkNodeExecutor>,
    private val fingerprinter: Fingerprinter?,
    private val ledger: WorkLedger,
    public val residency: ResidencyManager,
    private val predictor: UsePredictor,
    public val costs: CostModel = CostModel(),
    private val prefs: RuntimePrefs = RuntimePrefs.InMemory(),
    tracer: MlTracer = MlTracer.None,
    governorConfig: GovernorConfig = GovernorConfig(),
    private val versionOf: (ModelId) -> String? = { residency.descriptor(it)?.version },
    /** Spaces seeded when no plan has named any yet (Faces needs consent, so it is not here). */
    defaultSpaces: Set<IndexSpace> = setOf(IndexSpace.Visual, IndexSpace.Objects),
    private val publishIntervalMillis: Long = 250,
    /**
     * Called after a bulk batch's completions are durably committed (the vector WAL is already
     * fsynced). The space migration cursor advances here so the cursor and the vectors become
     * durable in the same step; a crash before this call replays the batch instead of skipping it.
     */
    private val onBulkCommitted: ((node: String, items: Int) -> Unit)? = null,
) : Ml, MlControl {
    private val governor = Governor(clock, governorConfig)
    internal val conductor =
        Conductor(scope, conductorDispatcher, clock, governor, costs, tracer, enabledLanes)

    /** Every registered executor, before the on-disk filter. */
    private val executorsByNode: Map<String, BulkNodeExecutor> = bulkExecutors.associateBy {
        it.node
    }

    /**
     * Only nodes whose model is actually on disk. A registered executor is not evidence that its
     * weights exist: scheduling an absent model just spins through skipped rows and starves the
     * spaces that can run (observed on device: detector.face absent, embed.image starved).
     */
    private val declaredNodes: AnalysisDag = AnalysisDag.standard(executorsByNode.keys, versionOf)

    /**
     * The live graph and the executors it enables. Replaced by [rebuildDag] when a pack is verified
     * or removed while `:ml` stays alive; readers always see one consistent snapshot.
     */
    private class DagState(
        val dag: AnalysisDag,
        val bulk: Map<String, BulkNodeExecutor>,
    ) {
        val nodes: Set<String> = bulk.keys
    }

    @Volatile private var dagState: DagState = buildDagState()

    public val dag: AnalysisDag
        get() = dagState.dag

    private val bulk: Map<String, BulkNodeExecutor>
        get() = dagState.bulk

    private fun buildDagState(): DagState {
        val available = declaredNodes.availableNodeIds { residency.levelOf(it) }
        val next = AnalysisDag.standard(available, versionOf)
        return DagState(next, executorsByNode.filterKeys { it in next.nodes })
    }

    private val jobSeq = AtomicLong()
    private val requestSeq = AtomicLong()
    private val lock = Any()
    private val supersessions = HashMap<SupersessionKey, Job>()
    private val flights = HashMap<ResultKey, Flight>()
    private val loadLocks = ConcurrentHashMap<ModelId, Mutex>()
    private val speculated = SpeculationCache(clock)
    private val windowTokens = ConcurrentHashMap<Long, BulkContext>()
    private val tokenSeq = AtomicLong()
    /** One running bulk loop per enabled node; maintained by [syncBulkLoops]. */
    private val bulkLoops = ConcurrentHashMap<String, Job>()

    @Volatile private var activeSpaces: Set<IndexSpace> = defaultSpaces
    @Volatile private var policy: IndexPolicy = IndexPolicy()
    @Volatile private var bulkPausedFlag: Boolean = false
    private val bulkJobs = ConcurrentHashMap<String, Job>()

    private fun consentAllows(node: String): Boolean =
        policy.understandingEnabled &&
            (policy.facesEnabled ||
                (node != AnalysisDag.DETECT_FACES && node != AnalysisDag.EMBED_FACES))

    private val wake = MutableStateFlow(0L)
    private val dirty = MutableStateFlow(0L)

    /** `blockedOnMissingModel` is rate-limited: see its doc. */
    @Volatile private var blockedCheckedAt = Long.MIN_VALUE
    @Volatile private var blockedCached = false
    private val coverageFlows: Map<IndexSpace, MutableStateFlow<Coverage>> =
        IndexSpace.entries.associateWith { MutableStateFlow(Coverage.empty(it)) }
    private val stateFlow = MutableStateFlow(RuntimeState.Disconnected)

    private class Flight(val job: MlJob, val deferred: Deferred<Any?>) {
        var waiters = 0
    }

    // ---------------------------------------------------------------- lifecycle

    /** Starts the Conductor, the bulk streams and the (throttled) state publisher. */
    public fun start() {
        // Android host calls start on IO after recovery, so reading persisted policy never
        // waits for SharedPreferences disk loading on the service/main thread.
        policy = prefs.indexPolicy
        bulkPausedFlag = prefs.bulkPaused
        governor.bulkPaused = bulkPausedFlag
        governor.setPolicy(policy)
        conductor.start()
        governor.onSystem(SystemSignal.FirstIndexDone(prefs.firstIndexDone))
        conductor.post(
            ConductorEvent.Exec {
                for (n in dag.nodes.values) fairness.setWeight(StreamId(n.id), n.streamWeight)
            }
        )
        scope.launch(control) {
            val reclassified =
                ledger.skipUnsupportedMedia(
                    executorsByNode.values.filter { !it.supportsVideo }.mapTo(HashSet()) { it.node }
                )
            if (reclassified > 0) {
                MlLog.info("image-only work reclassified=$reclassified reason=unsupported_media")
                countsChanged()
                wake.value++
            }
        }
        syncBulkLoops()
        if (fingerprinter != null) scope.launch(control) { fingerprintLoop() }
        scope.launch(control) { publishLoop() }
        // A pack verified before this process started never got a download callback: re-arm now.
        scope.launch(control) { rearmSkippedWork() }
    }

    public fun close() {
        conductor.close()
    }

    /**
     * Rebuilds the graph from the slots' current disk levels. `MlHost.refreshModels()` calls this
     * after a pack is downloaded, verified or deleted: an executor registered at construction is
     * not evidence that its weights existed then, so a pack that arrives while `:ml` is alive must
     * arm its nodes without restarting the process. Nodes whose model is still Absent stay out of
     * the graph (the on-disk-only rule), so an absent pack never starves the streams that can run.
     *
     * Safe under concurrency: the swap is one volatile write of an immutable snapshot, it runs on
     * the control dispatcher, and loops for removed nodes are cancelled while everyone else keeps
     * its process-wide executor. Callers re-arm skipped rows separately ([rearmSkippedWork]).
     *
     * @return true when the enabled node set changed.
     */
    public suspend fun rebuildDag(): Boolean {
        var previous: Set<String> = emptySet()
        var next: Set<String> = emptySet()
        val changed =
            withContext(control) {
                val before = dagState.nodes
                dagState = buildDagState()
                val after = dagState
                syncBulkLoops()
                conductor.post(
                    ConductorEvent.Exec {
                        for (n in after.dag.nodes.values) fairness.setWeight(
                            StreamId(n.id),
                            n.streamWeight,
                        )
                    }
                )
                countsChanged()
                // The set of declared-but-not-enabled nodes just changed; do not let a cached
                // "blocked on a model" answer outlive the rebuild that fixed it.
                blockedCheckedAt = Long.MIN_VALUE
                if (before != after.nodes) {
                    previous = before
                    next = after.nodes
                    wake.value++
                    true
                } else {
                    false
                }
            }
        // Evidence, outside the Conductor: a rebuild that loses nodes while durable rows remain is
        // exactly the shape that produced a false "remaining=0" window end on device. The count is
        // read from the ledger here, so this line cannot agree with a stale snapshot.
        if (changed) logRebuild(previous, next)
        return changed
    }

    /**
     * One line per node-set change that could make a window decision lie, and only when durable
     * rows remain: a graph that lost nodes while the ledger still holds work. Quiet otherwise — a
     * build without an optional pack keeps a smaller graph all day and must not log on every
     * refresh.
     */
    private suspend fun logRebuild(previous: Set<String>, next: Set<String>) {
        val durable = bulkRemaining()
        if (durable == 0) return
        val lost = (previous - next).sorted()
        val verdict =
            if (next.isEmpty()) " winner=durable (the window decision ignores this snapshot)"
            else ""
        MlLog.info(
            "dag rebuild nodes=${next.size}/${declaredNodes.nodes.size} lost=$lost " +
                "durableRemaining=$durable source=durable-ledger$verdict"
        )
    }

    /** Starts a loop for every enabled node and stops loops whose node left the graph. */
    private fun syncBulkLoops() { // `start()` and `refreshModels()` can race (a pack finishing
        // while the process starts):
        // serialize so a node never ends up with two loops.
        synchronized(bulkLoops) {
            val wanted = dagState.nodes
            for ((node, loop) in bulkLoops) {
                if (node in wanted) continue
                bulkLoops.remove(node)
                loop.cancel()
            }
            for (node in wanted) {
                if (bulkLoops.containsKey(node)) continue
                val loop = scope.launch(control) { bulkLoop(node) }
                bulkLoops[node] = loop
                loop.invokeOnCompletion { bulkLoops.remove(node, loop) }
            }
        }
    }

    /**
     * New durable rows exist (a backfill after a pack arrived, or a plan spread over batches): wake
     * the bulk loops instead of letting them wait for the lease-expiry poll.
     */
    public fun notifyWorkQueued() {
        wake.value++
        countsChanged()
    }

    // ---------------------------------------------------------------- Ml

    override suspend fun <R> run(
        task: MlTask<R>,
        priority: Priority,
        deadline: Duration?,
        supersede: SupersessionKey?,
    ): MlResult<R> {
        speculated.take(task)?.let {
            @Suppress("UNCHECKED_CAST")
            return it as MlResult<R>
        }
        val cls = JobClass.of(priority)
        // A C0 request is the user waiting on this phone. Announce it before submission so the
        // bulk loop stops claiming and the executor yields at the next item boundary. The batch is
        // not hard-cancelled: a native invoke is never safe to kill, and the executor already
        // commits completed items and releases the rest back to their original rank. This is what
        // keeps a search from retrying behind 16-item indexing batches without disturbing the queue.
        val interactive = cls == JobClass.C0
        val interactiveAt = System.nanoTime()
        if (interactive) {
            InteractiveWork.enter()
            wake.value++
            MlLog.info("interactive enter task=${task::class.simpleName} class=C0")
        }
        return try {
            val dl = deadline?.let { clock.nanos() + it.inWholeNanoseconds } ?: Long.MAX_VALUE
            val key = executor.resultKey(task)
            val submission: Deferred<MlResult<R>> =
                scope.async(control, start = CoroutineStart.LAZY) {
                    if (key != null) {
                        sharedFlight(key, cls, dl) { executeTask(this, task) }
                    } else {
                        val job = newJob(cls, dl, supersede, null)
                        job.coroutine = currentCoroutineContext()[Job]
                        executeTask(ScopeImpl(job), task)
                    }
                }
            register(supersede, submission)
            submission.start()
            dirty.value++
            try {
                submission.await()
            } catch (e: CancellationException) {
                if (!currentCoroutineContext().isActive) {
                    // Caller cancelled: cancel without joining (an in-flight invoke finishes alone).
                    submission.cancel()
                    throw e
                }
                MlResult.Unavailable(UnavailableReason.Superseded)
            } finally {
                unregister(supersede, submission)
            }
        } finally {
            if (interactive) {
                InteractiveWork.exit()
                MlLog.info(
                    "interactive exit task=${task::class.simpleName} " +
                        "ms=${(System.nanoTime() - interactiveAt) / 1_000_000}"
                )
            }
        }
    }

    override fun <R> stream(
        task: MlTask<R>,
        priority: Priority,
        supersede: SupersessionKey?,
    ): Flow<Partial<R>> = channelFlow {
        val cls = JobClass.of(priority)
        var lastStage = 0
        val submission: Deferred<MlResult<R>> =
            scope.async(control, start = CoroutineStart.LAZY) {
                val job = newJob(cls, Long.MAX_VALUE, supersede, null)
                job.coroutine = currentCoroutineContext()[Job]
                try {
                    executor.execute(ScopeImpl(job), task) { value, stage ->
                        lastStage = stage
                        send(Partial.Value(value, stage, isFinal = false))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    MlResult.Failed(MlError(MlError.Code.Internal, t.message))
                }
            }
        register(supersede, submission)
        submission.start()
        val result =
            try {
                submission.await()
            } catch (e: CancellationException) {
                if (!isActive) {
                    submission.cancel()
                    throw e
                }
                send(Partial.Unavailable(UnavailableReason.Superseded))
                return@channelFlow
            } finally {
                unregister(supersede, submission)
            }
        when (result) {
            is MlResult.Ok ->
                send(
                    Partial.Value(
                        result.value,
                        lastStage + 1,
                        isFinal = true,
                        degraded = result.degraded,
                    )
                )
            is MlResult.Unavailable -> send(Partial.Unavailable(result.reason))
            is MlResult.Failed -> send(Partial.Failed(result.error))
        }
    }

    override fun hint(hint: Hint, ttl: Duration): HintLease {
        if (!policy.speculationEnabled) return NoopLease
        val plan = executor.hintPlan(hint)
        return HintLeaseImpl(hint::class.simpleName ?: "hint", plan, ttl).also { it.open() }
    }

    override suspend fun enqueueBulk(plan: BulkPlan) {
        withContext(control) {
            if (!policy.understandingEnabled) return@withContext
            if (plan.spaces.isNotEmpty() && plan.origin != BulkOrigin.Viewport)
                activeSpaces = plan.spaces
            val items =
                if (plan.origin == BulkOrigin.Viewport)
                    plan.items.map { it.copy(rank = it.rank - VIEWPORT_RANK_OFFSET) }
                else plan.items
            for (chunk in items.chunked(500)) {
                ledger.upsertAssets(chunk)
                // Already-fingerprinted assets: seed roots for (possibly new) spaces. Idempotent.
                val seeds = ArrayList<Seed>()
                for (b in chunk) {
                    val fp = ledger.fingerprintOf(b.asset.id) ?: continue
                    seeds += dag.rootSeeds(fp, b.rank, activeSpaces)
                }
                if (seeds.isNotEmpty()) ledger.seed(seeds)
            }
            wake.value++
            countsChanged()
        }
    }

    override fun coverage(space: IndexSpace): StateFlow<Coverage> =
        coverageFlows.getValue(space).asStateFlow()

    override val state: StateFlow<RuntimeState> = stateFlow.asStateFlow()

    // ---------------------------------------------------------------- MlControl

    override fun signal(signal: UiSignal) {
        if (signal is UiSignal.ScreenEntered) predictor.onScreen(signal.screen)
        if (signal is UiSignal.AppVisible && !signal.visible) executor.onTrim(TrimLevel.UiHidden)
        conductor.post(ConductorEvent.Ui(signal))
        if (signal !is UiSignal.FrameActivity && signal !is UiSignal.FrameGpu) dirty.value++
    }

    /** Signals the hosting process reads itself (thermal, power, trim). */
    public fun onSystem(signal: SystemSignal) {
        if (signal is SystemSignal.Trim) {
            residency.trim(
                if (signal.level == TrimLevel.UiHidden) ResidencyLevel.Prepared
                else ResidencyLevel.Mapped
            )
            executor.onTrim(signal.level)
        }
        conductor.post(ConductorEvent.Sys(signal))
        dirty.value++
    }

    private var lastMemoryBucket = Long.MIN_VALUE

    public fun updateMemory(reading: MemoryReading) {
        val used = residency.usedBytes()
        val budget = MemoryBudget.compute(reading, residentModelBytes = used)
        residency.updateBudget(budget)
        val bucket = budget / (32 * MIB)
        if (bucket != lastMemoryBucket) {
            lastMemoryBucket = bucket
            MlLog.info(
                "memory budgetMb=${budget / MIB} declaredMb=${used / MIB} " +
                    "residentPrivateMb=${reading.processResidentBytes / MIB} " +
                    "availableMb=${reading.availMem / MIB} thresholdMb=${reading.threshold / MIB}"
            )
        }
    }

    override suspend fun assetIdsAfter(after: Long, limit: Int): List<AssetId> {
        require(after >= 0 && limit in 1..512)
        return withContext(control) { ledger.assetIdsAfter(after, limit).map(::AssetId) }
    }

    override suspend fun forget(assets: List<AssetId>) {
        withContext(control) {
            // Checkpoint current bulk claims before tombstoning: their late append must not
            // resurrect an asset whose source was removed.
            for (job in bulkJobs.values) job.cancel()
            executor.onForget(assets)
            ledger.forget(assets)
            countsChanged()
        }
    }

    override suspend fun setHidden(assets: List<AssetId>, hidden: Boolean) {
        withContext(control) { executor.onHidden(assets, hidden) }
    }

    override suspend fun setBulkPaused(paused: Boolean) {
        withContext(control) {
            prefs.bulkPaused = paused
            bulkPausedFlag = paused
        }
        onConductor { governor.bulkPaused = paused }
        dirty.value++
        // A pause must reach the running batches, not just future admissions: the loop keeps
        // claiming while paused (consent is not the pause), the governor then refuses every
        // quantum, and the batch sits on its claimed rows indefinitely — the rows stay Running,
        // which is exactly what the certification's quiesce wait refuses on, and what a user
        // pressing "pause indexing" used to get too. Cancel the jobs; the in-flight invoke
        // finishes (it is non-cancellable), every claimed row is released back to Queued, and
        // no attempt is burned.
        for ((node, job) in bulkJobs) if (paused || !consentAllows(node)) job.cancel()
        // A command ACK is also a phase boundary. FinishNowService subscribes immediately
        // after Resume; the throttled publisher may still hold Paused and end that new run.
        withContext(control) { publishOnce() }
        wake.value++
        dirty.value++
    }

    override suspend fun setIndexPolicy(policy: IndexPolicy) {
        this.policy = policy
        withContext(control) { prefs.indexPolicy = policy }
        onConductor { governor.setPolicy(policy) }
        for ((node, job) in bulkJobs) if (!consentAllows(node)) job.cancel()
        // A consent/policy change can unblock rows skipped while the slot was unavailable.
        rearmSkippedWork()
        wake.value++
        countsChanged()
    }

    override suspend fun openBulkWindow(context: BulkContext): Long {
        val token = tokenSeq.incrementAndGet()
        windowTokens[token] = context
        onConductor { governor.openWindow(context) }
        wake.value++
        dirty.value++
        return token
    }

    override suspend fun closeBulkWindow(token: Long) {
        val context = windowTokens.remove(token) ?: return
        onConductor { governor.closeWindow(context) }
        dirty.value++
    }

    /** Debug/diagnostics: one line of governor decision state, read on the Conductor thread. */
    public suspend fun governorState(): String = onConductor { governor.describe(clock.nanos()) }

    /**
     * True when the governor would admit C3 bulk right now: charge/battery/thermal gates pass and
     * the thermal duty cycle has not collapsed to zero. Automatic space adoption asks this before
     * starting a drain, so a hot or unplugged device is left alone and re-checked later.
     */
    public suspend fun bulkEligibleNow(): Boolean = onConductor {
        val now = clock.nanos()
        !governor.bulkPaused &&
            !governor.backgroundPaused &&
            governor.bulkWaitReason(now, InteractiveWork.isActive) == null &&
            governor.dutyCycle() > 0f
    }

    /**
     * Remaining bulk items across streams (fingerprinting included).
     *
     * The count is **durable**: unfingerprinted assets plus the ledger's pending rows for every
     * node this build declares. It deliberately does not read [dagState] — that snapshot is
     * replaced by a pack refresh, and `residency.refreshDisk` can report a model Absent while files
     * are being promoted, which publishes an empty node set for a while. Reading that as
     * "remaining=0" ended a bulk window on 16 November 2026 with ~20.5k `embed.image` rows still
     * queued. Rows can only exist for declared nodes, so the declared set cannot under-count them.
     */
    public suspend fun bulkRemaining(): Int {
        var n = ledger.unfingerprintedCount()
        for (node in declaredNodes.nodes.keys) {
            if (!countsAsRemaining(node)) continue
            n += ledger.pendingCount(node)
        }
        return n
    }

    /**
     * Faces are a consent-gated space: their rows are not "remaining" while the user has them off.
     */
    private fun countsAsRemaining(node: String): Boolean =
        policy.facesEnabled || (node != AnalysisDag.DETECT_FACES && node != AnalysisDag.EMBED_FACES)

    /**
     * True when durable rows wait on a node the live graph does not enable (its model is absent or
     * downloading). Without this the runtime can only say "Running" with rows it cannot claim, and
     * the honest state — [WaitReason.Model] — would never reach the worker or the notice.
     *
     * Cached until the ledger moves ([countsChanged]) with a 30 s safety recheck: a build without
     * an optional pack keeps one declared-but-absent node all day, and answering this costs a
     * pending count over the whole work table per absent node.
     */
    private suspend fun blockedOnMissingModel(): Boolean {
        val now = wall.millis()
        if (blockedCheckedAt != Long.MIN_VALUE && now - blockedCheckedAt < BLOCKED_RECHECK_MILLIS) {
            return blockedCached
        }
        val live = dagState.nodes
        var blocked = false
        for (node in declaredNodes.nodes.keys) {
            if (node in live || !countsAsRemaining(node)) continue
            if (ledger.pendingCount(node) > 0) {
                blocked = true
                break
            }
        }
        blockedCheckedAt = now
        blockedCached = blocked
        return blocked
    }

    /**
     * Re-arms work that was skipped because a slot's weights were absent. Runs when the runtime
     * starts, when a model pack is verified (download worker) and when policy changes. Each node's
     * disk level is re-read first, so a `.part` or a missing marker still reads
     * [ResidencyLevel.Absent] and nothing is re-armed.
     *
     * Only [SkipReasons.MODEL_ABSENT] rows are touched. Intentional gates (`not_texty`, `no_faces`)
     * and unreadable assets keep their reason forever.
     *
     * @return how many rows returned to Queued.
     */
    public suspend fun rearmSkippedWork(): Int =
        withContext(control) {
            var requeued = 0
            val reasons = setOf(SkipReasons.MODEL_ABSENT)
            for (node in bulk.keys) {
                val model = dag.node(node).model
                if (model != null) {
                    residency.refreshDisk(model)
                    if (residency.levelOf(model).ordinal < ResidencyLevel.OnDisk.ordinal) continue
                }
                requeued += ledger.requeueSkipped(node, reasons)
            }
            // Also republish: the model's presence changed even when no row needed re-arming.
            countsChanged()
            if (requeued > 0) wake.value++
            requeued
        }

    // ---------------------------------------------------------------- jobs

    private fun newJob(
        cls: JobClass,
        deadline: Long,
        key: SupersessionKey?,
        stream: StreamId?,
        hinted: Boolean = false,
    ) = MlJob(jobSeq.incrementAndGet(), cls, deadline, key, stream, hinted)

    private suspend fun <R> executeTask(scope: QuantumScope, task: MlTask<R>): MlResult<R> =
        try {
            executor.execute(scope, task) { _, _ -> }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // Never swallow the cause: the gateway used to see only `Failed` and report contention.
            // The class and message travel to the UI process inside the error, and land in logcat.
            MlLog.error(
                "task failed ${task.javaClass.simpleName}: " + "${t.javaClass.name}: ${t.message}",
                t,
            )
            MlResult.Failed(
                MlError(MlError.Code.Internal, "${t.javaClass.simpleName}: ${t.message}")
            )
        }

    private fun register(key: SupersessionKey?, job: Job) {
        if (key == null) return
        val old = synchronized(lock) { supersessions.put(key, job) }
        old?.cancel()
    }

    private fun unregister(key: SupersessionKey?, job: Job) {
        if (key == null) return
        synchronized(lock) { if (supersessions[key] === job) supersessions.remove(key) }
    }

    private suspend fun <T> sharedFlight(
        key: ResultKey,
        cls: JobClass,
        deadline: Long,
        compute: suspend QuantumScope.() -> T,
    ): T {
        val flight =
            synchronized(lock) {
                val existing = flights[key]
                val f =
                    existing
                        ?: run {
                            val job = newJob(cls, deadline, null, null)
                            val d =
                                scope.async(control, start = CoroutineStart.LAZY) {
                                    job.coroutine = currentCoroutineContext()[Job]
                                    ScopeImpl(job).compute()
                                }
                            Flight(job, d).also { created ->
                                flights[key] = created
                                d.invokeOnCompletion {
                                    synchronized(lock) {
                                        if (flights[key] === created) flights.remove(key)
                                    }
                                }
                            }
                        }
                f.waiters++
                f
            }
        // Priority inheritance: the shared job runs at the most urgent waiter's class.
        if (flight.job.raiseTo(cls)) conductor.post(ConductorEvent.Kick)
        flight.deferred.start()
        try {
            @Suppress("UNCHECKED_CAST")
            return flight.deferred.await() as T
        } finally {
            synchronized(lock) {
                flight.waiters--
                if (flight.waiters == 0 && !flight.deferred.isCompleted) {
                    flight.deferred.cancel()
                    if (flights[key] === flight) flights.remove(key)
                }
            }
        }
    }

    private suspend fun <T> onConductor(block: Conductor.() -> T): T {
        val d = CompletableDeferred<T>()
        conductor.post(
            ConductorEvent.Exec {
                try {
                    d.complete(block())
                } catch (t: Throwable) {
                    d.completeExceptionally(t)
                }
            }
        )
        return d.await()
    }

    private inner class ScopeImpl(private val job: MlJob) : QuantumScope {
        private val leases = ArrayList<ModelLease>(2)

        override val jobClass: JobClass
            get() = job.effectiveClass

        override val deadlineNanos: Long
            get() = job.deadlineNanos

        override val clock: MonoClock
            get() = this@MlRuntime.clock

        override val costs: CostModel
            get() = this@MlRuntime.costs

        override suspend fun <T> quantum(spec: QuantumSpec, work: suspend () -> T): T =
            quantumWithin(spec, admissionTimeoutMillis = null, work)

        /**
         * [admissionTimeoutMillis] bounds only the wait for Conductor admission, never [work]: a
         * load that an operator cannot admit must release the model's load lock instead of parking
         * on it (which starved every interactive load of that model behind a bulk window wait).
         */
        private suspend fun <T> quantumWithin(
            spec: QuantumSpec,
            admissionTimeoutMillis: Long?,
            work: suspend () -> T,
        ): T {
            job.stream?.let {
                if (!consentAllows(it.value) || bulkPausedFlag) throw CheckpointRequested()
            }
            checkpointRevokedLeases()
            val req = AdmitRequest(job, spec, requestSeq.incrementAndGet())
            conductor.post(ConductorEvent.Submit(req))
            // A refused admission must never be silent: without this, a model load held back by a
            // lane ban or a thermal latch looks exactly like a slow load, and the caller reports a
            // generic busy state. One line per stuck request, with the governor's own predicate.
            val watchdog =
                if (spec.kind != QuantumKind.Load) null
                else
                    scope.launch(control) {
                        for (waitMs in ADMISSION_LOG_DELAYS_MILLIS) {
                            delay(waitMs.toLong())
                            if (req.grant.isCompleted) return@launch
                            val why = onConductor {
                                val lane = spec.lanes[0].lane
                                "label=${spec.label} kind=${spec.kind} " +
                                    "model=${spec.model?.value} class=${job.effectiveClass} " +
                                    "hinted=${job.hinted} lane=${lane.trackName} " +
                                    "refusal=" +
                                    (governor.loadRefusal(
                                        lane,
                                        job.effectiveClass,
                                        job.hinted,
                                    ) ?: "none") +
                                    " " +
                                    governor.describe(clock.nanos())
                            }
                            MlLog.info("admission pending ${waitMs / 1000}s $why")
                        }
                    }
            val lane =
                try {
                    if (admissionTimeoutMillis != null) {
                        withTimeout(admissionTimeoutMillis) { req.grant.await() }
                    } else if (job.baseClass.ordinal >= JobClass.C3.ordinal) {
                        // A queued quantum has not entered native work yet. Re-check retained
                        // leases while thermal/window admission is paused so C0 can reclaim them.
                        var granted: Lane? = null
                        while (granted == null) {
                            granted = withTimeoutOrNull(200) { req.grant.await() }
                            if (granted == null) checkpointRevokedLeases()
                        }
                        granted
                    } else req.grant.await()
                } catch (e: TimeoutCancellationException) {
                    conductor.post(ConductorEvent.Release(req, 0, abandoned = true))
                    throw LoadAdmissionDeferred()
                } catch (e: CancellationException) {
                    conductor.post(ConductorEvent.Release(req, 0, abandoned = true))
                    throw e
                } finally {
                    watchdog?.cancel()
                }
            val start = clock.nanos()
            val result =
                try {
                    // An invoke can't be interrupted: run it to the end, decide afterwards.
                    withContext(NonCancellable + lanes.dispatcherFor(lane)) { work() }
                } catch (t: Throwable) {
                    conductor.post(
                        ConductorEvent.Release(req, clock.nanos() - start, abandoned = true)
                    )
                    throw t
                }
            val active = currentCoroutineContext().isActive
            conductor.post(ConductorEvent.Release(req, clock.nanos() - start, abandoned = !active))
            currentCoroutineContext().ensureActive() // superseded mid-invoke: drop the result
            job.stream?.let {
                if (!consentAllows(it.value) || bulkPausedFlag) throw CheckpointRequested()
            }
            return result
        }

        /** A multi-model job may park between quanta while retaining earlier leases. */
        private fun checkpointRevokedLeases() {
            if (job.baseClass.ordinal >= JobClass.C3.ordinal) {
                synchronized(leases) {
                    if (leases.any { it.revokeRequested })
                        throw CheckpointRequested(BULK_LOAD_RETRY_MILLIS + 50)
                }
            }
        }

        override suspend fun acquire(model: ModelId, target: ResidencyLevel): ModelLease? {
            checkpointRevokedLeases()
            val desc = residency.descriptor(model) ?: return null
            // Bulk work must never hold this model's load lock while it waits for a bulk window: a
            // window that the governor refuses (thermal, no window on a visible phone) then turns
            // into an interactive outage, because the C0 load a query needs queues behind a climb
            // that cannot happen. Park here instead — no pin, no lock — until the governor would
            // admit this job's load, and then climb. Bulk rows stay leased; the bulk loop retries.
            val bulkClimb = job.stream != null && job.effectiveClass.ordinal >= JobClass.C2.ordinal
            if (bulkClimb) {
                val level = residency.levelOf(model)
                if (level == ResidencyLevel.Absent) {
                    MlLog.info("acquire absent model=${model.value} class=${job.effectiveClass}")
                    return null
                }
                if (level.ordinal < target.ordinal) awaitLoadAdmissible(model, desc.lane)
                // The lane-share lease (19 November 2026): while a lower-priority lane runs the
                // slice this model's holder yielded, its own bulk climbs stand down — parked here,
                // before any pin, so the slice is uncontested instead of a claim/pin race the
                // holder would win on rank alone (it outranks every other bulk climb).
                awaitLaneShareClear(model)
            }
            // A parked climb re-pins on every retry: the pin is dropped while waiting (see the
            // deferral catches below) so a climber that sleeps never makes eviction impossible for
            // everyone else — holding the pin through the park froze the whole residency system on
            // 18 November 2026, silently, for whole windows.
            var lease = residency.pin(model)
            var noRoomLogged = false
            var deferrals = 0
            var loggedReservationWait = false
            try {
                // Fast path: the level is already enough. Taking the model lock here would put an
                // interactive encode behind a bulk climb waiting for a higher level (Hot warm-up)
                // that the current memory budget may never allow.
                while (residency.levelOf(model).ordinal < target.ordinal) {
                    if (bulkClimb && lease.revokeRequested)
                        throw CheckpointRequested(BULK_LOAD_RETRY_MILLIS + 50)
                    checkpointRevokedLeases()
                    try {
                        loadLocks
                            .getOrPut(model) { Mutex() }
                            .withLock {
                                while (true) {
                                    val cur = residency.levelOf(model)
                                    if (cur == ResidencyLevel.Absent) {
                                        MlLog.info(
                                            "acquire absent model=${model.value} " +
                                                "class=${job.effectiveClass}"
                                        )
                                        lease.close()
                                        return null
                                    }
                                    if (cur.ordinal >= target.ordinal) break
                                    val next = cur.next()
                                    val reservation =
                                        residency.reserve(
                                            model,
                                            next,
                                            clock.nanos(),
                                            interactive = job.effectiveClass == JobClass.C0,
                                            hintOnly = job.hinted,
                                        )
                                    when (reservation) {
                                        Reservation.Granted -> {
                                            val cost =
                                                costs.p95(
                                                    "${model.value}@load@${cur.name}",
                                                    desc.climbNanos[cur.ordinal],
                                                )
                                            MlLog.info(
                                                "load start model=${model.value} " +
                                                    "${cur.name}->${next.name} " +
                                                    "class=${job.effectiveClass} " +
                                                    "hinted=${job.hinted}"
                                            )
                                            try {
                                                quantumWithin(
                                                    QuantumSpec.single(
                                                        QuantumKind.Load,
                                                        desc.lane,
                                                        cost,
                                                        "load",
                                                        costKey = "${model.value}@load@${cur.name}",
                                                        model = model,
                                                    ),
                                                    admissionTimeoutMillis =
                                                        if (bulkClimb) BULK_LOAD_ADMISSION_MILLIS
                                                        else null,
                                                ) {
                                                    residencyHost(model, cur)
                                                }
                                            } catch (failure: Throwable) {
                                                residency.cancelReservation(model, next)
                                                throw failure
                                            }
                                            residency.commitUp(model, next)
                                            MlLog.info(
                                                "load committed model=${model.value} " +
                                                    "level=${next.name} " +
                                                    "class=${job.effectiveClass}"
                                            )
                                            // Residency is part of RuntimeState: publish the level
                                            // change so a gateway can tell a ready encoder from a
                                            // loading one without unrelated work dirtying state.
                                            dirty.value++
                                        }
                                        Reservation.Absent -> {
                                            MlLog.info("acquire not-on-disk model=${model.value}")
                                            lease.close()
                                            return null
                                        }
                                        is Reservation.NoRoom -> {
                                            if (job.hinted) {
                                                // A hint never forces a load over budget.
                                                MlLog.info(
                                                    "acquire no-room model=${model.value} " +
                                                        "needMb=${reservation.neededBytes / MIB} " +
                                                        "budgetMb=" +
                                                        "${reservation.budgetBytes / MIB} " +
                                                        "hinted=true -> give up"
                                                )
                                                lease.close()
                                                return null
                                            }
                                            if (!noRoomLogged) {
                                                noRoomLogged = true
                                                MlLog.info(
                                                    "acquire no-room model=${model.value} " +
                                                        "needMb=" +
                                                        "${reservation.neededBytes / MIB} " +
                                                        "budgetMb=" +
                                                        "${reservation.budgetBytes / MIB} " +
                                                        "target=${target.name} usedMb=${residency.usedBytes() / MIB} " +
                                                        "reservedMb=${residency.pendingBytes() / MIB} " +
                                                        "reason=${reservation.reason} -> waiting"
                                                )
                                            }
                                            // A holder we just asked to checkpoint is transient:
                                            // its batch ends at the next item boundary, and this
                                            // climb must not burn its park budget (or park for
                                            // 60 s) on it — that includes a lane-share lease
                                            // (`lane-shared(…)`): the slice is bounded by
                                            // construction, and the yielded holder re-climbs the
                                            // moment it expires.
                                            val transient =
                                                reservation.reason.startsWith("pinned(") ||
                                                    reservation.reason.startsWith("lane-shared(") ||
                                                    reservation.reason.startsWith("drain-priority(")

                                            // Wait outside the lock: another job may need only a
                                            // lower level of the same model, and must not queue
                                            // behind this one's climb.
                                            throw LoadReservationDeferred(counted = !transient)
                                        }
                                    }
                                }
                            }
                        break
                    } catch (_: LoadAdmissionDeferred) {
                        // The window admits this load but the Conductor has not granted its lane —
                        // typically the drain's engine is opening on the same big-core lane, which
                        // takes seconds. Retrying every BULK_LOAD_ADMISSION_MILLIS from every
                        // waiting stream was the 1.5 s spin of the 18 November stall: park here,
                        // once per attempt, with the reason on the line, and cap how long one batch
                        // may spend climbing before it releases its rows to the stream that can
                        // actually run. (Bulk only: an admission timeout is a bulk concept; an
                        // interactive load waits for its grant as long as it must.)
                        if (++deferrals >= BULK_LOAD_DEFER_LIMIT) {
                            MlLog.info(
                                "load parked model=${model.value} lane=${desc.lane.trackName} " +
                                    "class=${job.effectiveClass} deferrals=$deferrals " +
                                    "-> release batch, retry in ${LOAD_PARK_BACKOFF_MILLIS / 1000}s"
                            )
                            throw CheckpointRequested(LOAD_PARK_BACKOFF_MILLIS)
                        }
                        MlLog.info(
                            "load deferred model=${model.value} lane=${desc.lane.trackName} " +
                                "class=${job.effectiveClass} deferrals=$deferrals " +
                                "retryMs=$BULK_LOAD_RETRY_MILLIS (admission timeout: lane busy)"
                        )
                        lease.close()
                        delay(BULK_LOAD_RETRY_MILLIS)
                        // The window closed between the backoff and the grant: drop the lock and
                        // park again, so an interactive load of the same model can overtake.
                        awaitLoadAdmissible(model, desc.lane)
                        // A lane slice may have been granted while this climb slept; never
                        // re-enter the reservation war against the slice's holder.
                        awaitLaneShareClear(model)
                        lease = residency.pin(model)
                    } catch (deferred: LoadReservationDeferred) {
                        if (bulkClimb && !loggedReservationWait) {
                            loggedReservationWait = true
                            MlLog.info(
                                "load parked model=${model.value} class=${job.effectiveClass} " +
                                    "reason=reservation holdingStage=${synchronized(leases) { leases.isNotEmpty() }}"
                            )
                        }
                        // A multi-stage task can itself be the holder blocking this climb.
                        val holdingStage = synchronized(leases) { leases.isNotEmpty() }
                        if (
                            bulkClimb && (deferred.counted || holdingStage) &&
                                ++deferrals >= BULK_LOAD_DEFER_LIMIT
                        ) {
                            MlLog.info(
                                "load parked model=${model.value} class=${job.effectiveClass} " +
                                    "deferrals=$deferrals -> release batch, " +
                                    "retry in ${LOAD_PARK_BACKOFF_MILLIS / 1000}s"
                            )
                            throw CheckpointRequested(LOAD_PARK_BACKOFF_MILLIS)
                        }
                        // Drop the pin while parked: a climber that sleeps on the reservation with
                        // its pin held makes every other eviction impossible, and the residency
                        // system froze exactly this way (silent for minutes: no log, no work).
                        lease.close()
                        // Two parked bulk climbers can wake each other with their pin/unpin
                        // bumps forever at one instant. Background retries need real time to
                        // pass, independent of those bookkeeping notifications. The pin is
                        // already released, so interactive work can still take the model now.
                        if (bulkClimb) {
                            delay(BULK_LOAD_RETRY_MILLIS)
                        } else {
                            val afterClose = residency.changed.value
                            withTimeoutOrNull(BULK_LOAD_RETRY_MILLIS) {
                                residency.changed.first { it != afterClose }
                            }
                        }
                        lease = residency.pin(model)
                    }
                }
            } catch (t: Throwable) {
                lease.close()
                throw t
            }
            synchronized(leases) { leases += lease }
            lease.onClose = { synchronized(leases) { leases.remove(lease) } }
            return lease
        }

        /**
         * Wait, without holding the model lock, until the governor would admit this job's load of
         * [model]. Polls the Conductor (the governor's own predicate) at a bounded rate; every
         * governor input (window, thermal sample, visibility, policy) is re-read, so this can never
         * latch: it returns as soon as the decision changes.
         */
        private suspend fun awaitLoadAdmissible(model: ModelId, lane: Lane) {
            var logged = false
            while (true) {
                currentCoroutineContext().ensureActive()
                checkpointRevokedLeases()
                val refusal = onConductor {
                    governor.loadRefusal(lane, job.effectiveClass, job.hinted)
                }
                if (refusal == null) {
                    if (logged) {
                        MlLog.info("load admitted model=${model.value} class=${job.effectiveClass}")
                    }
                    return
                }
                if (!logged) {
                    logged = true
                    MlLog.info(
                        "load parked model=${model.value} lane=${lane.trackName} " +
                            "class=${job.effectiveClass} refusal=$refusal"
                    )
                }
                delay(LOAD_PARK_POLL_MILLIS)
            }
        }

        /**
         * The lane-share lease: while [model]'s holder yielded its lane to a lower-priority climb,
         * this job (a bulk climb of the holder) parks — no pin, no claim — until the slice ends.
         * Same shape as [awaitLoadAdmissible]: one line when it parks, one when the lane returns,
         * re-read every poll so it can never outlive the lease by more than one poll.
         */
        private suspend fun awaitLaneShareClear(model: ModelId) {
            var logged = false
            while (true) {
                currentCoroutineContext().ensureActive()
                checkpointRevokedLeases()
                val remainingMs = residency.laneLeaseRemainingNanos(model, clock.nanos()) / MS
                if (remainingMs <= 0) {
                    if (logged) {
                        MlLog.info(
                            "lane share resumed model=${model.value} class=${job.effectiveClass}"
                        )
                    }
                    return
                }
                if (!logged) {
                    logged = true
                    MlLog.info(
                        "load parked model=${model.value} class=${job.effectiveClass} " +
                            "reason=lane-shared remainingMs=$remainingMs"
                    )
                }
                delay(LOAD_PARK_POLL_MILLIS)
            }
        }

        override suspend fun <T> shared(key: ResultKey, compute: suspend QuantumScope.() -> T): T =
            sharedFlight(key, job.effectiveClass, job.deadlineNanos, compute)
    }

    private suspend fun residencyHost(model: ModelId, from: ResidencyLevel) {
        residency.host.stepUp(model, from)
    }

    // ---------------------------------------------------------------- bulk

    private suspend fun bulkLoop(node: String) {
        val exec = dagState.bulk[node] ?: return
        val stream = StreamId(node)
        val def = dagState.dag.node(node)
        val lane = def.model?.let { residency.descriptor(it)?.lane } ?: Lane.CpuLittle
        MlLog.info("bulk loop start $node lane=$lane")
        var lastIdleLog = 0L
        var interactivePausedLogged = false
        // Stage-trace windows (no-op unless CpuStages.enabled): items/min and per-batch overhead.
        var windowStart = -1L
        var windowItems = 0
        while (currentCoroutineContext().isActive) {
            try {
                // A C0 user request owns the phone. Do not claim the next batch while it is
                // waiting; the current batch was cancelled at submission and yields at its item
                // boundary, then indexing resumes after the query.
                if (InteractiveWork.isActive) {
                    if (!interactivePausedLogged) {
                        interactivePausedLogged = true
                        MlLog.info("bulk interactive pause node=$node")
                    }
                    delay(20)
                    continue
                }
                interactivePausedLogged = false
                val seen = wake.value
                if (!consentAllows(node) || bulkPausedFlag) {
                    wake.first { it != seen }
                    continue
                }
                val batch = onConductor {
                    val now = clock.nanos()
                    val cap = governor.bulkBatchCapNanos(lane, governor.mode(now), now)
                    governor
                        .bulkBatch(stream, cap) { exec.predictedNanos(it) }
                        .coerceAtMost(exec.maxBatch.coerceAtLeast(1))
                }
                val now = wall.millis()
                val claimStart = System.nanoTime()
                val items = ledger.claim(node, batch, now + LedgerPolicy.LEASE_MILLIS, now)
                CpuStages.record("bulk.$node.claim", System.nanoTime() - claimStart)
                // The *depth*, not the claimed batch: the lane-share regime reads this number
                // (a 2,000-row backlog earns the majority slice; 16 claimed rows never would),
                // and the claim just scanned the same predicate, so one extra COUNT is honest
                // and cheap. Zero when the node drains — which is also the floor-clearing signal.
                def.model?.let { residency.setBulkInterest(it, ledger.pendingCount(node)) }
                if (items.isEmpty()) {
                    val nowMs = wall.millis()
                    if (nowMs - lastIdleLog >= 30_000) {
                        lastIdleLog = nowMs
                        MlLog.info(
                            "bulk idle $node batch=$batch consent=${consentAllows(node)} " +
                                "pending=${ledger.pendingCount(node)}"
                        )
                    }
                    awaitWorkOrLeaseExpiry(seen)
                    continue
                }
                val cls = if (items[0].rank < 0) JobClass.C1 else JobClass.C3
                val job = newJob(cls, Long.MAX_VALUE, null, stream)
                val runStart = System.nanoTime()
                val outcomes: List<BulkOutcome> =
                    try {
                        coroutineScope {
                            job.coroutine = currentCoroutineContext()[Job]
                            bulkJobs[node] = currentCoroutineContext()[Job]!!
                            try {
                                if (!consentAllows(node) || bulkPausedFlag) {
                                    throw CheckpointRequested()
                                }
                                val unsupported =
                                    if (exec.supportsVideo) emptyList()
                                    else
                                        items.filter {
                                            it.asset.mimeType?.startsWith("video/", true) == true
                                        }
                                val supported =
                                    if (unsupported.isEmpty()) items
                                    else items - unsupported.toSet()
                                val outcomes =
                                    if (supported.isEmpty()) emptyList()
                                    else exec.run(ScopeImpl(job), supported)
                                outcomes +
                                    unsupported.map {
                                        BulkOutcome.Skip(it.fp, SkipReasons.UNSUPPORTED_MEDIA)
                                    }
                            } finally {
                                bulkJobs.remove(node)
                            }
                        }
                    } catch (e: CheckpointRequested) {
                        withContext(NonCancellable) {
                            for (it in items) ledger.release(it.fp, node)
                        }
                        // Let the C0 load take the memory before trying again; a climb that had to
                        // park (no room, lane busy) asks for its own, far longer backoff.
                        delay(e.backoffMillis)
                        continue
                    } catch (e: CancellationException) {
                        withContext(NonCancellable) {
                            for (it in items) ledger.release(it.fp, node)
                        }
                        if (currentCoroutineContext().isActive) continue
                        throw e
                    } catch (t: OutOfMemoryError) {
                        for (it in items) ledger.release(it.fp, node)
                        MlLog.info("bulk resource wait node=$node reason=out-of-memory")
                        delay(30_000)
                        continue
                    } catch (t: Throwable) {
                        // An exception outside per-item isolation belongs to the executor/model,
                        // not all photos in its claim. Preserve attempts and retry infrastructure.
                        MlLog.error("bulk execution retry node=$node", t)
                        for (it in items) ledger.release(it.fp, node)
                        delay(30_000)
                        continue
                    }
                CpuStages.record("bulk.$node.run", System.nanoTime() - runStart)
                if (!consentAllows(node) || bulkPausedFlag) {
                    for (item in items) ledger.release(item.fp, node)
                    continue
                }
                val commitStart = System.nanoTime()
                commit(node, items, outcomes)
                CpuStages.record("bulk.$node.commit", System.nanoTime() - commitStart)
                countsChanged()
                if (CpuStages.enabled) {
                    if (windowStart < 0) windowStart = wall.millis()
                    windowItems += items.size
                    val nowMs = wall.millis()
                    val elapsed = nowMs - windowStart
                    if (elapsed >= PERF_WINDOW_MILLIS) {
                        val perMin = if (elapsed > 0) windowItems * 60_000L / elapsed else 0L
                        CpuStages.logSummary(
                            "bulk node=$node items=$windowItems windowMs=$elapsed " +
                                "perMin=$perMin batch=$batch"
                        )
                        windowStart = nowMs
                        windowItems = 0
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                // One stream must never die silently: a dead bulk loop looked exactly like a
                // finished index (no claims, no logs) while thousands of rows stayed queued.
                MlLog.error("bulk loop $node failed", t)
                delay(1_000)
            }
        }
    }

    private suspend fun commit(
        node: String,
        items: List<ClaimedItem>,
        outcomes: List<BulkOutcome>,
    ) {
        val byFp = items.associateBy { it.fp }
        val completions = ArrayList<Completion>(outcomes.size)
        val handled = HashSet<ContentFp>()
        val failures = HashMap<String, Int>()
        for (o in outcomes) {
            val item = byFp[o.fp] ?: continue
            handled += o.fp
            when (o) {
                is BulkOutcome.Done ->
                    completions +=
                        Completion(o.fp, node, item.nodeKey, o.output.payloadRef, o.output.encode())
                is BulkOutcome.Skip -> ledger.skip(o.fp, node, item.nodeKey, o.reason)
                is BulkOutcome.Fail -> {
                    val code =
                        o.message?.takeIf {
                            it.length <= 64 && it.all { c -> c.isLetterOrDigit() || c in "_.-" }
                        } ?: "unclassified"
                    failures[code] = (failures[code] ?: 0) + 1
                    ledger.fail(o.fp, node, o.crashAttributed)
                }
            }
        }
        if (failures.isNotEmpty()) MlLog.info("bulk failures node=$node reasons=$failures")
        if (completions.isNotEmpty()) {
            ledger.complete(completions)
            onBulkCommitted?.invoke(node, completions.size)
        }
        var seeded = false
        for (o in outcomes) {
            if (o !is BulkOutcome.Done) continue
            val item = byFp[o.fp] ?: continue
            val step =
                dag.onComplete(o.fp, node, o.output, item.rank) { fp, n -> ledger.get(fp, n) }
            if (step.seeds.isNotEmpty()) {
                ledger.seed(step.seeds)
                seeded = true
            }
            for ((seed, reason) in step.skips) ledger.skip(seed.fp, seed.node, seed.nodeKey, reason)
        }
        for (it in items) if (it.fp !in handled) ledger.release(it.fp, node)
        if (seeded) wake.value++
    }

    // A killed runner may leave only leased work. No new enqueue event is guaranteed,
    // so retry after the lease horizon instead of sleeping forever on the wake flow.
    private suspend fun awaitWorkOrLeaseExpiry(seen: Long) {
        withTimeoutOrNull(LedgerPolicy.LEASE_MILLIS) { wake.first { it != seen } }
    }

    private suspend fun fingerprintLoop() {
        val fpr = fingerprinter ?: return
        val stream = StreamId("fingerprint")
        while (currentCoroutineContext().isActive) {
            val seen = wake.value
            if (!consentAllows("fingerprint") || bulkPausedFlag) {
                wake.first { it != seen }
                continue
            }
            val now = wall.millis()
            val batch =
                ledger.claimUnfingerprinted(FINGERPRINT_BATCH, now + LedgerPolicy.LEASE_MILLIS, now)
            if (batch.isEmpty()) {
                awaitWorkOrLeaseExpiry(seen)
                continue
            }
            val seeds = ArrayList<Seed>()
            for (b in batch) {
                while (!consentAllows("fingerprint") || bulkPausedFlag) {
                    val observed = wake.value
                    if (!consentAllows("fingerprint") || bulkPausedFlag)
                        wake.first { it != observed }
                }
                val job =
                    newJob(
                        if (b.rank < 0) JobClass.C1 else JobClass.C3,
                        Long.MAX_VALUE,
                        null,
                        stream,
                    )
                val fp =
                    try {
                        fingerprintWithConsent(fpr, job, b.asset)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        null
                    }
                if (fp == null) {
                    // Unreadable: mark every root skipped so coverage can still complete.
                    val bad = ContentFp("unreadable-${b.asset.id.value}")
                    ledger.setFingerprint(b.asset.id, b.asset.revision, bad)
                    for (s in dag.rootSeeds(bad, b.rank, activeSpaces)) ledger.skip(
                        bad,
                        s.node,
                        s.nodeKey,
                        SkipReasons.UNREADABLE,
                    )
                    continue
                }
                ledger.setFingerprint(b.asset.id, b.asset.revision, fp)
                seeds += dag.rootSeeds(fp, b.rank, activeSpaces)
            }
            if (seeds.isNotEmpty()) ledger.seed(seeds)
            wake.value++
            countsChanged()
        }
    }

    private suspend fun fingerprintWithConsent(
        fpr: Fingerprinter,
        job: MlJob,
        asset: app.luma.core.ml.api.AssetRef,
    ): ContentFp? {
        while (currentCoroutineContext().isActive) {
            val observed = wake.value
            if (!consentAllows("fingerprint") || bulkPausedFlag) {
                wake.first { it != observed }
                continue
            }
            try {
                return fpr.fingerprint(ScopeImpl(job), asset)
            } catch (checkpoint: CheckpointRequested) {
                // Consent changed during a bounded read. Retry the same asset after re-consent;
                // never misclassify that checkpoint as an unreadable file. A pause waits at
                // the loop predicate; other checkpoints still yield instead of spinning.
                delay(checkpoint.backoffMillis)
            }
        }
        currentCoroutineContext().ensureActive()
        return null
    }

    // ---------------------------------------------------------------- state

    /**
     * Ledger aggregates ([WorkLedger.coverage], [bulkRemaining]) are index scans over the whole
     * work table - tens of milliseconds each on a real library. They only move when the ledger
     * does, so the 1 Hz thermal/memory publishes reuse them; only a ledger-changing path marks them
     * stale. Without this, an idle `:ml` recounted the entire ledger about twice a second.
     */
    private var countsStale = true
    private var countsAtNanos = Long.MIN_VALUE
    private var cachedRemaining: Int? = null
    private val cachedCoverage = HashMap<String, CoverageCounts>()

    private suspend fun publishLoop() {
        var seen = -1L
        while (currentCoroutineContext().isActive) {
            dirty.first { it != seen }
            seen = dirty.value
            publishOnce(forceCounts = false)
            delay(publishIntervalMillis) // <= 4 Hz
        }
    }

    /** The ledger changed: the next publish must recount. */
    private fun countsChanged() {
        countsStale = true
        // The "waiting on an absent model" answer is a ledger aggregate too: a new or requeued row
        // can make a previously-unblocked node blocked. Re-evaluate on the next publish instead of
        // waiting for the safety interval.
        blockedCheckedAt = Long.MIN_VALUE
        dirty.value++
    }

    /**
     * Builds one snapshot. Public for tests and for the service's on-demand refresh.
     *
     * [forceCounts] recomputes the ledger aggregates. The default is `true`, so a caller asking for
     * an on-demand refresh always gets a fresh answer; [publishLoop] passes false for the
     * thermal/memory beats, which cannot change a count.
     */
    public suspend fun publishOnce(forceCounts: Boolean = true) {
        val now = clock.nanos()
        val current = stateFlow.value
        val uiBusy =
            current.connected &&
                (current.mode == GovernorMode.Gesture || current.mode == GovernorMode.Animating)
        // The safety refresh is a full sweep of the ledger. It is never worth a frame: defer it
        // while the UI is moving (the write-triggered invalidation above is exact and immediate).
        val refreshCounts =
            forceCounts ||
                countsStale ||
                countsAtNanos == Long.MIN_VALUE ||
                (now - countsAtNanos >= COUNTS_MAX_AGE_NANOS && !uiBusy)
        for (space in IndexSpace.entries) {
            val flow = coverageFlows.getValue(space)
            // Faces photo coverage is the detector pass. face.embed only has successful
            // face-bearing photos, so using it hid both no-face scans and a growing detector.
            val node =
                if (space == IndexSpace.Faces) {
                    declaredNodes.nodes[AnalysisDag.DETECT_FACES]
                        ?: dag.nodeFor(space).firstOrNull()
                } else dag.nodeFor(space).firstOrNull()
            val next =
                if (node == null) {
                    // No executor on this build (e.g. OCR): honest "not supported", never 100%.
                    Coverage(space, 0, 0, 0, supported = false)
                } else {
                    val c =
                        if (refreshCounts) {
                            ledger.coverage(node.id).also { cachedCoverage[node.id] = it }
                        } else {
                            cachedCoverage[node.id]
                                ?: ledger.coverage(node.id).also { cachedCoverage[node.id] = it }
                        }
                    val missingLearner =
                        space == IndexSpace.Faces &&
                            declaredNodes.nodes[AnalysisDag.EMBED_FACES]?.model?.let {
                                residency.levelOf(it).ordinal < ResidencyLevel.OnDisk.ordinal
                            } == true
                    val model =
                        if (missingLearner) ModelPresence.Missing
                        else
                            node.model?.let { id ->
                                if (residency.levelOf(id).ordinal >= ResidencyLevel.OnDisk.ordinal)
                                    ModelPresence.OnDisk
                                else ModelPresence.Missing
                            } ?: ModelPresence.Unknown
                    Coverage(
                        space = space,
                        done = c.done,
                        total =
                            (c.total - (c.skippedByReason[SkipReasons.UNSUPPORTED_MEDIA] ?: 0))
                                .coerceAtLeast(0),
                        failed = c.failed,
                        skipped = (c.skipped - (c.skippedByReason[SkipReasons.UNSUPPORTED_MEDIA] ?: 0)).coerceAtLeast(0),
                        pending = c.pending,
                        skippedForMissingModel = c.skippedByReason[SkipReasons.MODEL_ABSENT] ?: 0,
                        model = model,
                        supported = true,
                    )
                }
            if (flow.value != next) flow.value = next
        }
        val remaining =
            if (refreshCounts) {
                bulkRemaining().also {
                    cachedRemaining = it
                    countsAtNanos = now
                    countsStale = false
                }
            } else {
                cachedRemaining
                    ?: bulkRemaining().also {
                        cachedRemaining = it
                        countsAtNanos = now
                        countsStale = false
                    }
            }
        val total = coverageFlows.values.maxOfOrNull { it.value.total } ?: 0
        if (remaining == 0 && total > 0 && !prefs.firstIndexDone) {
            prefs.firstIndexDone = true
            conductor.post(ConductorEvent.Sys(SystemSignal.FirstIndexDone(true)))
        }
        val snap = onConductor {
            val now = clock.nanos()
            val mode = governor.mode(now)
            Snapshot(
                mode,
                (governor.quantumCapNanos(mode) / MS).toInt(),
                governor.thermalHeadroom,
                governor.batteryPercent,
                governor.charging,
                queueDepths(),
                governor.bulkWaitReason(now, InteractiveWork.isActive),
                governor.bulkPaused || governor.backgroundPaused,
                governor.dutyCycle(),
                governor.finishingNow,
            )
        }
        val phase =
            when {
                snap.paused -> BulkPhase.Paused
                remaining == 0 && total > 0 -> BulkPhase.Complete
                remaining == 0 -> BulkPhase.Idle
                snap.wait != null -> BulkPhase.Waiting
                // Rows the ledger holds but no enabled node can claim: the pack they need is not on
                // disk. Say so instead of "Running" forever; the worker turns this into a bounded
                // successor and the notice into "waiting for a model".
                blockedOnMissingModel() -> BulkPhase.Waiting
                else -> BulkPhase.Running
            }
        val waitingFor =
            when {
                phase != BulkPhase.Waiting -> null
                snap.wait != null -> snap.wait
                else -> WaitReason.Model
            }
        val next =
            RuntimeState(
                connected = true,
                mode = snap.mode,
                quantumCapMillis = snap.capMillis,
                thermalHeadroom = snap.thermal,
                batteryPercent = snap.battery,
                charging = snap.charging,
                budgetUsedBytes = residency.usedBytes(),
                budgetBytes = residency.budgetBytes,
                queueDepths = snap.depths,
                residency = residency.snapshot(),
                bulkPhase = phase,
                waitingFor = waitingFor,
                bulkRemaining = remaining,
                bulkDutyCycle = snap.duty,
                firstIndexDone = prefs.firstIndexDone,
                finishingNow = snap.finishing,
                onlyWhileCharging = governor.policy.onlyWhileCharging,
                batteryThresholdPercent = governor.policy.batteryThresholdPercent,
                understandingEnabled = governor.policy.understandingEnabled,
            )
        if (stateFlow.value != next) stateFlow.value = next
    }

    private class Snapshot(
        val mode: GovernorMode,
        val capMillis: Int,
        val thermal: Float,
        val battery: Int,
        val charging: Boolean,
        val depths: List<Int>,
        val wait: WaitReason?,
        val paused: Boolean,
        val duty: Float,
        val finishing: Boolean,
    )

    // ---------------------------------------------------------------- hints

    private object NoopLease : HintLease {
        override fun renew(ttl: Duration): Unit = Unit

        override fun close(): Unit = Unit
    }

    private inner class HintLeaseImpl(
        private val type: String,
        private val plan: HintPlan,
        private var ttl: Duration,
    ) : HintLease {
        private val jobs = ArrayList<Job>()
        private var expiry: Job? = null
        @Volatile private var closed = false

        fun open() {
            val until = clock.nanos() + ttl.inWholeNanoseconds
            for ((model, _) in plan.warm) residency.hint(model, until)
            for ((model, level) in plan.warm) {
                jobs +=
                    scope.launch(control) {
                        val job = newJob(plan.warmClass, Long.MAX_VALUE, null, null, hinted = true)
                        try {
                            ScopeImpl(job).acquire(model, level)?.close()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            MlLog.info(
                                "hint load failed model=${model.value} cause=${failure.javaClass.simpleName}"
                            )
                        }
                    }
            }
            if (speculated.enabled(type)) {
                for (task in plan.speculative) {
                    jobs +=
                        scope.launch(control) {
                            val job = newJob(JobClass.C2, Long.MAX_VALUE, null, null, hinted = true)
                            val r = executeTaskAny(ScopeImpl(job), task)
                            if (r is MlResult.Ok<*>) speculated.put(type, task, r)
                        }
                }
            }
            if (plan.streamBoost.isNotEmpty()) {
                conductor.post(
                    ConductorEvent.Exec {
                        for ((s, w) in plan.streamBoost) fairness.setWeight(
                            s,
                            (dag.nodes[s.value]?.streamWeight ?: 1.0) * w,
                        )
                    }
                )
            }
            armExpiry()
        }

        private fun armExpiry() {
            expiry?.cancel()
            val ms = ttl.inWholeMilliseconds
            expiry =
                scope.launch(control) {
                    delay(ms)
                    close()
                }
        }

        override fun renew(ttl: Duration) {
            if (closed) return
            this.ttl = ttl
            val until = clock.nanos() + ttl.inWholeNanoseconds
            for ((model, _) in plan.warm) residency.hint(model, until)
            armExpiry()
        }

        override fun close() {
            if (closed) return
            closed = true
            expiry?.cancel()
            for (j in jobs) j.cancel()
            if (plan.streamBoost.isNotEmpty()) {
                conductor.post(
                    ConductorEvent.Exec {
                        for ((s, _) in plan.streamBoost) fairness.setWeight(
                            s,
                            dag.nodes[s.value]?.streamWeight ?: 1.0,
                        )
                    }
                )
            }
        }
    }

    private suspend fun executeTaskAny(scope: QuantumScope, task: MlTask<*>): MlResult<*> =
        @Suppress("UNCHECKED_CAST") executeTask(scope, task as MlTask<Any?>)

    private companion object {
        const val VIEWPORT_RANK_OFFSET = 1_000_000
        const val FINGERPRINT_BATCH = 16

        /**
         * Safety refresh for the cached ledger aggregates. Counts are marked stale by every path
         * that writes the ledger, so this only bounds the damage of a missed trigger; it is
         * deferred while the UI is animating and never runs on a frame.
         */
        const val COUNTS_MAX_AGE_NANOS = 60_000_000_000L
        /** One scheduling turn between checkpoint retries (the default backoff). */
        const val CHECKPOINT_BACKOFF_MILLIS = 50L

        /** MiB, for memory diagnostics only. */
        const val MIB = 1024L * 1024L

        /** Successive delays before logging a quantum the Conductor has not admitted (2 s, 6 s). */
        val ADMISSION_LOG_DELAYS_MILLIS = intArrayOf(2_000, 4_000)

        /** A bulk load may hold the model lock only this long while waiting for admission. */
        const val BULK_LOAD_ADMISSION_MILLIS = 1_500L

        /**
         * A normal bulk item (or its QueryYield boundary) gets this long to stand down for a C0
         * query. A batch still holding the engine after it is cancelled; the loop releases its
         * claimed rows at their original rank.
         */
        const val INTERACTIVE_CANCEL_AFTER_MS = 2_000L

        /**
         * Backoff before a bulk load retries an admission that timed out (its lane was busy, not
         * refused by the governor). Without this, every waiting stream re-entered the queue every
         * 1.5 s — the eight-thread `load start` spin of 18 November 2026.
         */
        const val BULK_LOAD_RETRY_MILLIS = 2_000L

        /**
         * Consecutive deferrals (admission timeout or no-room) one batch may spend climbing before
         * it parks properly: releases its rows and hands the window to the stream that can run.
         */
        const val BULK_LOAD_DEFER_LIMIT = 8

        /**
         * How long a bulk loop stays off the claim queue after a parked climb gives up. The
         * embedding drain is the reason the window exists; a lower-priority climb that cannot be
         * admitted must not re-enter the war every scheduling turn.
         */
        const val LOAD_PARK_BACKOFF_MILLIS = 60_000L

        /** Poll interval while a bulk load is parked outside the model lock. */
        const val LOAD_PARK_POLL_MILLIS = 200L

        /**
         * How often a bulk stream prints its stage window; long enough to be a rate, not a sample.
         */
        const val PERF_WINDOW_MILLIS = 30_000L

        /** Re-check rate for "rows wait on a model the graph does not enable". */
        const val BLOCKED_RECHECK_MILLIS = 30_000L
    }

    /** A bulk load lost its admission window; the climb retries after parking. Not an error. */
    private class LoadAdmissionDeferred : RuntimeException() {
        override fun fillInStackTrace(): Throwable = this
    }

    /** A climb needs memory it cannot get; the lock is released while waiting for a change. */
    private class LoadReservationDeferred(val counted: Boolean) : RuntimeException() {
        override fun fillInStackTrace(): Throwable = this
    }
}

/**
 * Results of hint-driven speculative tasks, kept briefly for the real request (section 10.5) and
 * the per-hint-type hit rate (section 10.9: auto-off below 20% after 10 samples).
 */
internal class SpeculationCache(
    private val clock: MonoClock,
    private val ttlNanos: Long = 30 * SEC,
) {
    private class Entry(val type: String, val result: MlResult<*>, val at: Long)

    private val entries = LinkedHashMap<MlTask<*>, Entry>()
    private val stats = HashMap<String, IntArray>()

    @Synchronized
    fun enabled(type: String): Boolean {
        val s = stats[type] ?: return true
        return s[1] < 10 || s[0] * 5 >= s[1]
    }

    @Synchronized
    fun put(type: String, task: MlTask<*>, result: MlResult<*>) {
        expire()
        entries.remove(task)?.let { count(it.type, hit = false) }
        entries[task] = Entry(type, result, clock.nanos())
        while (entries.size > 16) {
            val eldest = entries.entries.first()
            entries.remove(eldest.key)
            count(eldest.value.type, hit = false)
        }
    }

    @Synchronized
    fun take(task: MlTask<*>): MlResult<*>? {
        if (entries.isEmpty()) return null
        expire()
        val e = entries.remove(task) ?: return null
        count(e.type, hit = true)
        return e.result
    }

    private fun expire() {
        val now = clock.nanos()
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            if (now - e.value.at > ttlNanos) {
                it.remove()
                count(e.value.type, hit = false)
            }
        }
    }

    private fun count(type: String, hit: Boolean) {
        val s = stats.getOrPut(type) { IntArray(2) }
        if (hit) s[0]++
        s[1]++
    }
}
