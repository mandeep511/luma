package app.luma.core.ml.scheduler.fake

import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.Detection
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.RankedHits
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.api.UnavailableReason
import app.luma.core.ml.api.Vector
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.BulkNodeExecutor
import app.luma.core.ml.scheduler.BulkOutcome
import app.luma.core.ml.scheduler.ClaimedItem
import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.ml.scheduler.Fingerprinter
import app.luma.core.ml.scheduler.HintPlan
import app.luma.core.ml.scheduler.JobClass
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.LaneCost
import app.luma.core.ml.scheduler.ModelDescriptor
import app.luma.core.ml.scheduler.ModelHost
import app.luma.core.ml.scheduler.ModelId
import app.luma.core.ml.scheduler.ModelLease
import app.luma.core.ml.scheduler.NodeKeys
import app.luma.core.ml.scheduler.NodeOutput
import app.luma.core.ml.scheduler.QuantumKind
import app.luma.core.ml.scheduler.QuantumScope
import app.luma.core.ml.scheduler.QuantumSpec
import app.luma.core.ml.scheduler.ResultKey
import app.luma.core.ml.scheduler.StreamId
import app.luma.core.model.NormBox
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay

/**
 * The M0 "fake ML load" harness (section 13): models that burn configurable time per quantum on
 * chosen lanes, so the governor and scheduler can be proven before real models exist, on the host
 * (virtual time, [Burner.Delay]) and on a phone ([Burner.Spin] burns real CPU).
 */
public fun interface Burner {
    public suspend fun burn(nanos: Long)

    public companion object {
        /** Virtual-time friendly (tests): suspends for the duration. */
        public val Delay: Burner = Burner { n -> delay((n + 999_999) / 1_000_000) }

        /** Real CPU load (device runs): busy-spins the lane thread like an invoke would. */
        public val Spin: Burner = Burner { n ->
            val end = System.nanoTime() + n
            var x = 0L
            while (System.nanoTime() < end) x += 1
            if (x == Long.MIN_VALUE) println(x)
        }
    }
}

public object FakeModels {
    public val Text: ModelId = ModelId("embedder.semantic")
    public val Detector: ModelId = ModelId("detector.object")
    public val Face: ModelId = ModelId("detector.face")
    public val FaceEmbed: ModelId = ModelId("embedder.face")

    private const val MB = 1024L * 1024L
    private const val MS = 1_000_000L

    public fun descriptor(
        id: ModelId,
        hotMb: Long,
        lane: Lane,
        loadMs: Long = 20,
        priority: Int = 0,
    ): ModelDescriptor =
        ModelDescriptor(
            id = id,
            version = "fake-1",
            bytesAt =
                longArrayOf(0, 0, hotMb / 4 * MB, hotMb / 2 * MB, hotMb * 3 / 4 * MB, hotMb * MB),
            climbNanos = longArrayOf(0, 1 * MS, loadMs * MS, loadMs * MS, 2 * MS),
            lane = lane,
            small = hotMb < 30,
            priority = priority,
        )
}

/** Records every transition; each step burns its declared climb cost. */
public class FakeModelHost(
    private val burner: Burner,
    private val climbNanos: (ModelId, ResidencyLevel) -> Long = { _, _ -> 1_000_000L },
) : ModelHost {
    public val ups: AtomicInteger = AtomicInteger()
    public val downs: AtomicInteger = AtomicInteger()
    public val absent: MutableSet<ModelId> = ConcurrentHashMap.newKeySet()

    override suspend fun stepUp(model: ModelId, from: ResidencyLevel) {
        burner.burn(climbNanos(model, from))
        ups.incrementAndGet()
    }

    override fun stepDown(model: ModelId, from: ResidencyLevel) {
        downs.incrementAndGet()
    }

    override fun diskLevel(model: ModelId): ResidencyLevel =
        if (model in absent) ResidencyLevel.Absent else ResidencyLevel.OnDisk
}

/** Fake task executor: deterministic outputs, configurable per-quantum cost. */
public class FakeTaskExecutor(
    private val burner: Burner,
    public var embedNanos: Long = 15_000_000L,
    public var detectNanos: Long = 12_000_000L,
    public var searchNanos: Long = 3_000_000L,
    private val embedLanes: List<Lane> = listOf(Lane.CpuBig),
) : TaskExecutorBase() {
    public val executions: AtomicInteger = AtomicInteger()

    override fun resultKey(task: MlTask<*>): ResultKey? =
        when (task) {
            is MlTask.Detect -> ResultKey("detect:${task.asset.value}:${task.kind}")
            else -> null
        }

    override fun hintPlan(hint: Hint): HintPlan =
        when (hint) {
            Hint.SearchLikely ->
                HintPlan(
                    warm = listOf(FakeModels.Text to ResidencyLevel.Hot),
                    warmClass = JobClass.C1,
                )
            is Hint.ViewerDwell ->
                HintPlan(
                    speculative =
                        listOf(MlTask.Detect(hint.asset, app.luma.core.ml.api.DetectKind.Objects))
                )
            Hint.PeopleOpen ->
                HintPlan(streamBoost = mapOf(StreamId(AnalysisDag.EMBED_FACES) to 4.0))
            else -> HintPlan.None
        }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <R> execute(
        scope: QuantumScope,
        task: MlTask<R>,
        emit: suspend (value: R, stage: Int) -> Unit,
    ): MlResult<R> {
        executions.incrementAndGet()
        return when (task) {
            is MlTask.EmbedText -> {
                val lease =
                    scope.acquire(FakeModels.Text)
                        ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
                try {
                    val v =
                        scope.quantum(
                            QuantumSpec(
                                QuantumKind.Invoke,
                                embedLanes.map { LaneCost(it, embedNanos) },
                                "embed.text",
                            )
                        ) {
                            burner.burn(embedNanos)
                            deterministicVector(task.text, task.dims)
                        }
                    MlResult.Ok(v) as MlResult<R>
                } finally {
                    lease.close()
                }
            }
            is MlTask.EmbedImage -> {
                val lease =
                    scope.acquire(FakeModels.Text)
                        ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
                try {
                    val v =
                        scope.quantum(
                            QuantumSpec(
                                QuantumKind.Invoke,
                                embedLanes.map { LaneCost(it, embedNanos) },
                                "embed.image",
                            )
                        ) {
                            burner.burn(embedNanos)
                            deterministicVector(
                                "image:${task.asset.value}:${task.region}",
                                task.dims,
                            )
                        }
                    MlResult.Ok(v) as MlResult<R>
                } finally {
                    lease.close()
                }
            }
            is MlTask.Search -> {
                val hits =
                    scope.quantum(
                        QuantumSpec.single(
                            QuantumKind.Invoke,
                            Lane.CpuBig,
                            searchNanos,
                            "search.scan",
                        )
                    ) {
                        burner.burn(searchNanos)
                        RankedHits(longArrayOf(1, 2, 3), floatArrayOf(0.9f, 0.8f, 0.7f))
                    }
                emit(hits as R, 1)
                MlResult.Ok(hits) as MlResult<R>
            }
            is MlTask.Detect -> {
                val lease =
                    scope.acquire(FakeModels.Detector)
                        ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
                try {
                    val d =
                        scope.quantum(
                            QuantumSpec(
                                QuantumKind.Invoke,
                                listOf(
                                    LaneCost(Lane.Npu, detectNanos),
                                    LaneCost(Lane.CpuLittle, detectNanos),
                                ),
                                "detect.obj",
                            )
                        ) {
                            burner.burn(detectNanos)
                            listOf(Detection(NormBox(0.1f, 0.1f, 0.5f, 0.5f), "cat", 15, 0.9f))
                        }
                    MlResult.Ok(d) as MlResult<R>
                } finally {
                    lease.close()
                }
            }
            else -> MlResult.Unavailable(UnavailableReason.NotSupported)
        }
    }

    public companion object {
        public fun deterministicVector(seed: String, dims: Int): Vector {
            val md = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
            val f = FloatArray(dims) { (md[it % md.size].toInt() and 0xff) / 255f - 0.5f }
            return Vector.truncateNormalized(f, dims)
        }
    }
}

/** Base so fakes and real executors share the optional members' defaults. */
public abstract class TaskExecutorBase : app.luma.core.ml.scheduler.TaskExecutor

/** One quantum of `perItemNanos * batch` per call on [lane]; outputs a stable digest. */
public class FakeBulkExecutor(
    override val node: String,
    private val lane: Lane,
    private val burner: Burner,
    public var perItemNanos: Long = 5_000_000L,
    private val model: ModelId? = null,
    /** The acquire target for [model]; the real drain executor uses Prepared, not Hot. */
    private val modelTarget: ResidencyLevel = ResidencyLevel.Hot,
    private val secondModel: ModelId? = null,
    public var facts: Map<String, Int> = emptyMap(),
) : BulkNodeExecutor {
    public val processed: MutableList<ContentFp> =
        java.util.Collections.synchronizedList(ArrayList())

    /** Batch size of every claim this executor ran (proves the loop's claim policy). */
    public val batches: MutableList<Int> = java.util.Collections.synchronizedList(ArrayList())

    override var maxBatch: Int = Int.MAX_VALUE

    public var batchFailure: Throwable? = null

    override fun predictedNanos(batch: Int): Long = perItemNanos * batch

    override suspend fun run(scope: QuantumScope, items: List<ClaimedItem>): List<BulkOutcome> {
        batchFailure?.let { throw it }
        batches += items.size
        val lease = model?.let { scope.acquire(it, modelTarget) }
        var secondLease: ModelLease? = null
        try {
            secondLease = secondModel?.let { scope.acquire(it, modelTarget) }
            // One bounded quantum per item, exactly as the real bulk executors do (section 1.4):
            // a batch is many items with admission between them, so a lane frees at item
            // boundaries and a parked climb's Load quantum can be granted without waiting a
            // whole batch out — one giant quantum per batch closed those gaps and starved
            // the load-admission layer in the lane-share simulations.
            for (item in items) {
                scope.quantum(
                    QuantumSpec.single(QuantumKind.Invoke, lane, perItemNanos, node, batch = 1)
                ) {
                    burner.burn(perItemNanos)
                }
            }
            processed += items.map { it.fp }
            return items.map {
                BulkOutcome.Done(
                    it.fp,
                    NodeOutput(null, NodeKeys.hex(it.fp.hex.toByteArray(), 4), facts),
                )
            }
        } finally {
            secondLease?.close()
            lease?.close()
        }
    }
}

/** Fingerprints from (uri, revision); one 1 ms Decode-lane quantum per asset. */
public class FakeFingerprinter(private val burner: Burner) : Fingerprinter {
    override suspend fun fingerprint(scope: QuantumScope, asset: AssetRef): ContentFp =
        scope.quantum(QuantumSpec.single(QuantumKind.Io, Lane.Decode, 1_000_000L, "fingerprint")) {
            burner.burn(1_000_000L)
            val md =
                MessageDigest.getInstance("SHA-256")
                    .digest("${asset.uri}#${asset.sizeBytes}".toByteArray())
            ContentFp(NodeKeys.hex(md, 16))
        }
}
