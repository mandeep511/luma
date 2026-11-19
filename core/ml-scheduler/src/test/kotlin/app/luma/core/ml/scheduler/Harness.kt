package app.luma.core.ml.scheduler

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.BulkItem
import app.luma.core.ml.api.BulkOrigin
import app.luma.core.ml.api.BulkPlan
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.scheduler.fake.Burner
import app.luma.core.ml.scheduler.fake.FakeBulkExecutor
import app.luma.core.ml.scheduler.fake.FakeFingerprinter
import app.luma.core.ml.scheduler.fake.FakeModelHost
import app.luma.core.ml.scheduler.fake.FakeModels
import app.luma.core.ml.scheduler.fake.FakeTaskExecutor
import app.luma.core.model.IndexSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope

/** Builds a runtime on virtual time: every dispatcher is the test scheduler's. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class Harness(
    test: TestScope,
    bulkNodes: List<Pair<String, Lane>> = listOf(AnalysisDag.EMBED_IMAGE to Lane.CpuLittle),
    perItemNanos: Long = 5_000_000L,
    embedLanes: List<Lane> = listOf(Lane.CpuLittle),
    val prefs: RuntimePrefs = RuntimePrefs.InMemory(),
    budgetBytes: Long = 2L * 1024 * 1024 * 1024,
    val ledger: WorkLedger = InMemoryLedger(),
    /** Model a bulk node acquires before its invoke, e.g. the text encoder for embed.image. */
    bulkModel: ModelId? = null,
    bulkSecondModel: ModelId? = null,
    /**
     * Per-node model + acquire target, overriding [bulkModel] (the lane-share simulation needs a
     * different model per node: the semantic engine for embed.image, the face embedder for
     * face.embed).
     */
    nodeModels: Map<String, Pair<ModelId, ResidencyLevel>>? = null,
    /** Per-node item cost, overriding [perItemNanos] when the lanes run at different rates. */
    perNodeNanos: Map<String, Long>? = null,
    /**
     * State publish cadence; a long virtual-time simulation raises it (publishing is not under
     * test).
     */
    publishIntervalMillis: Long = 250,
    scope: CoroutineScope? = null,
) {
    val dispatcher = StandardTestDispatcher(test.testScheduler)
    val clock = MonoClock { test.testScheduler.currentTime * 1_000_000L }
    val wall = WallClock { test.testScheduler.currentTime }
    val host = FakeModelHost(Burner.Delay)
    val predictor = UsePredictor(clock)
    val residency = ResidencyManager(host, predictor, budgetBytes)
    val executor = FakeTaskExecutor(Burner.Delay, embedLanes = embedLanes)
    val bulk = bulkNodes.map { (node, lane) ->
        FakeBulkExecutor(
            node,
            lane,
            Burner.Delay,
            perNodeNanos?.get(node) ?: perItemNanos,
            model = nodeModels?.get(node)?.first ?: bulkModel,
            modelTarget = nodeModels?.get(node)?.second ?: ResidencyLevel.Hot,
            secondModel = bulkSecondModel,
        )
    }

    val runtime: MlRuntime

    init {
        residency.register(FakeModels.descriptor(FakeModels.Text, 400, Lane.CpuLittle))
        residency.register(FakeModels.descriptor(FakeModels.Detector, 20, Lane.CpuLittle))
        // Face streams are filtered from the live DAG when their declared model is absent.
        // A consent-toggle simulation needs actual on-disk fake models before it can resume.
        if (bulkNodes.any { it.first == AnalysisDag.DETECT_FACES }) {
            residency.register(FakeModels.descriptor(FakeModels.Face, 20, Lane.CpuLittle))
        }
        if (bulkNodes.any { it.first == AnalysisDag.EMBED_FACES }) {
            residency.register(FakeModels.descriptor(FakeModels.FaceEmbed, 20, Lane.CpuLittle))
        }
        // The OCR node declares ModelId("ocr.latin") in the DAG; without a registered descriptor
        // buildDagState() filters the node and the fake executor never runs.
        if (bulkNodes.any { it.first == AnalysisDag.OCR_LATIN }) {
            residency.register(FakeModels.descriptor(ModelId("ocr.latin"), 20, Lane.CpuLittle))
        }
        runtime =
            MlRuntime(
                scope = scope ?: test.backgroundScope,
                control = dispatcher,
                conductorDispatcher = dispatcher,
                lanes = LaneDispatchers { dispatcher },
                enabledLanes = Lane.entries.toSet(),
                clock = clock,
                wall = wall,
                executor = executor,
                bulkExecutors = bulk,
                fingerprinter = FakeFingerprinter(Burner.Delay),
                ledger = ledger,
                residency = residency,
                predictor = predictor,
                prefs = prefs,
                defaultSpaces = setOf(IndexSpace.Visual, IndexSpace.Objects, IndexSpace.Faces),
                publishIntervalMillis = publishIntervalMillis,
            )
        runtime.start()
    }

    fun power(charging: Boolean, battery: Int = 100) {
        runtime.onSystem(
            SystemSignal.Power(charging, battery, powerSave = false, deviceIdle = false)
        )
    }

    fun processed(): Int = bulk.sumOf { it.processed.size }

    companion object {
        fun ref(id: Long): AssetRef =
            AssetRef(
                AssetId(id),
                "content://media/$id",
                1,
                1000 + id,
                0,
                0,
                "image/jpeg",
                null,
                false,
                4000,
                3000,
            )

        fun plan(n: Int, spaces: Set<IndexSpace> = setOf(IndexSpace.Visual)): BulkPlan =
            BulkPlan((1..n).map { BulkItem(ref(it.toLong()), it) }, spaces, BulkOrigin.FirstIndex)
    }
}
