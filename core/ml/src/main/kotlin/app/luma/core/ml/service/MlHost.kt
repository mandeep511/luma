package app.luma.core.ml.service

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.os.Build
import androidx.core.content.ContextCompat
import app.luma.core.ml.api.BulkPhase
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.api.UiSignal
import app.luma.core.ml.ledger.FaceEvidence
import app.luma.core.ml.ledger.MlDatabase
import app.luma.core.ml.ledger.OcrResultStore
import app.luma.core.ml.ledger.RoomWorkLedger
import app.luma.core.ml.models.ArcFaceEmbedder
import app.luma.core.ml.models.DeviceProfile
import app.luma.core.ml.models.EdgeTamSegmenter
import app.luma.core.ml.models.EmbeddingBackend
import app.luma.core.ml.models.EmbeddingBackendResolver
import app.luma.core.ml.models.EmbeddingConfigOverride
import app.luma.core.ml.models.EmbeddingGemmaSlot
import app.luma.core.ml.models.EmbeddingPrep
import app.luma.core.ml.models.EmbeddingQualificationStore
import app.luma.core.ml.models.EmbeddingRole
import app.luma.core.ml.models.LITERTLM_RUNTIME_VERSION
import app.luma.core.ml.models.LiteRtLmHeader
import app.luma.core.ml.models.LmModelProbe
import app.luma.core.ml.models.MagicTouchSegmenter
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.models.ModelSlot
import app.luma.core.ml.models.OcrAccelerationPolicy
import app.luma.core.ml.models.OrmbgMatte
import app.luma.core.ml.models.PpOcrDetectorSlot
import app.luma.core.ml.models.PpOcrRecognizerSlot
import app.luma.core.ml.models.QUALIFICATION_MIN_COSINE
import app.luma.core.ml.models.ResolvedBackend
import app.luma.core.ml.models.RfDetrNanoDetector
import app.luma.core.ml.models.SemanticAccelerators
import app.luma.core.ml.models.SlotHost
import app.luma.core.ml.models.SlotIds
import app.luma.core.ml.models.TextPackSlot
import app.luma.core.ml.models.YuNetFaceDetector
import app.luma.core.ml.models.embeddingModelIdentity
import app.luma.core.ml.models.spaceFor
import app.luma.core.ml.models.spaceVersionToken
import app.luma.core.ml.pipeline.AndroidTaskExecutor
import app.luma.core.ml.pipeline.BlobStore
import app.luma.core.ml.pipeline.BulkOcrExecutor
import app.luma.core.ml.pipeline.CocoLabels
import app.luma.core.ml.pipeline.DetectFacesExecutor
import app.luma.core.ml.pipeline.EmbedFacesExecutor
import app.luma.core.ml.pipeline.EmbedImageExecutor
import app.luma.core.ml.pipeline.FaceDetectorGeometry
import app.luma.core.ml.pipeline.FaceStageDump
import app.luma.core.ml.pipeline.ImageSource
import app.luma.core.ml.pipeline.RefCache
import app.luma.core.ml.pipeline.RfDetrObjectsExecutor
import app.luma.core.ml.pipeline.SampledFingerprinter
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.ml.scheduler.CostModel
import app.luma.core.ml.scheduler.FingerprintedAsset
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.MemoryBudget
import app.luma.core.ml.scheduler.MemoryReading
import app.luma.core.ml.scheduler.MlRuntime
import app.luma.core.ml.scheduler.ModelId
import app.luma.core.ml.scheduler.MonoClock
import app.luma.core.ml.scheduler.NodeKeys
import app.luma.core.ml.scheduler.ResidencyManager
import app.luma.core.ml.scheduler.RuntimePrefs
import app.luma.core.ml.scheduler.UsePredictor
import app.luma.core.ml.scheduler.WallClock
import app.luma.core.ml.scheduler.WorkState
import app.luma.core.ml.space.FileSpaceJournal
import app.luma.core.ml.space.MigrationProgress
import app.luma.core.ml.space.SpaceGate
import app.luma.core.ml.space.SpaceState
import app.luma.core.ml.space.VectorSpaceStore
import app.luma.core.ml.vector.VectorIndex
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.Modality
import com.google.ai.edge.litertlm.ModelInfo
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The object graph of the process that hosts the runtime: the `:ml` process normally, or the UI
 * process in single-process fallback mode (section 12). Built by hand (no Metro in `:ml`, which
 * never builds the app graph). Construction is cheap; [start] does recovery off the main thread.
 */
class MlHost private constructor(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val ready = CompletableDeferred<Unit>()

    private val lanes = LaneThreads()
    private val db = MlDatabase.open(context)
    val ledger = RoomWorkLedger(db)
    val packs = ModelPackManager(File(context.filesDir, "models"))
    private val dataDir = context.noBackupFilesDir
    private val flight = FlightRecorder(File(dataDir, "ml-flight.bin"))
    private val exits = ExitHistory(context).read(context.packageName + ":ml")
    /**
     * One index per vector space. The active corpus and a migration target live in separate files,
     * so an aborted migration can never relabel or truncate the rows the catalog answers from.
     */
    val semanticIndex =
        app.luma.core.ml.vector.VectorSpaceIndex(File(dataDir, "vec/semantic-256"), dims = 256)
    val faceIndex = VectorIndex(File(dataDir, "vec/face-512"), dims = 512)
    private val blobs = BlobStore(File(dataDir, "ml-blobs"))
    private val ocrResults = OcrResultStore(db)
    /**
     * The runtime half of a face-data purge. Constructed beside the stores it settles so there is
     * exactly one owner of "the runtime no longer holds face evidence".
     */
    private val faceEvidence = FaceEvidence(ledger, blobs, faceIndex)
    val refs = RefCache { ledger.ref(it) }
    private val costs = CostModel()
    private val runtimePrefs = SharedPrefsRuntimePrefs(context)

    /**
     * Detector input fitting. The shipped path is [FaceDetectorGeometry.Stretch]; the debug hook
     * can switch to the letterbox experiment without a rebuild. Read per detection, so an A/B run
     * does not need a `:ml` restart.
     */
    @Volatile private var faceGeometry: FaceDetectorGeometry = readFaceGeometry(context)

    // CPU is the safe default until the model header is probed on an IO thread in start(). The
    // resolver never probes on the main thread and degrades to CPU on any failure.
    private val embeddingQualification =
        SharedPrefsEmbeddingQualification(
            context.getSharedPreferences("luma_ml_runtime", Context.MODE_PRIVATE)
        )
    private val deviceProfile = DeviceProfile.current(context)
    private val ocrAcceleration =
        OcrAccelerationPolicy(
            device = deviceProfile,
            requested = { readEmbeddingBackendPreference(context, embeddingQualification) },
            qualifications = embeddingQualification,
        )
    private val embeddingBackends =
        EmbeddingBackendResolver(
            requested = { readEmbeddingBackendPreference(context, embeddingQualification) },
            device = deviceProfile,
            probe =
                LmModelProbe { model ->
                    // Compiled TPU bundles omit target/backend fields in the outer header. Only a
                    // content-verified official pin may supply this trusted target declaration.
                    val artifact = ModelCatalog.SemanticAccelerator
                    if (
                        artifact != null &&
                            packs.isVerified(artifact) &&
                            model == packs.fileFor(artifact)
                    ) {
                        SemanticAccelerators.backendsFor(artifact)
                    } else LiteRtLmHeader.read(model)
                },
            qualifications = embeddingQualification,
        )

    /**
     * The persisted vector-space identity. `noBackupFilesDir` is shared by every process of the
     * app, so the catalog data layer reads this same record as the publication boundary — there is
     * no second copy of "which space is live" that could disagree.
     */
    private val spaceJournal = FileSpaceJournal.under(dataDir)

    /**
     * Adopted once during construction (a ~1 KB atomic write, like the Room open next to it). The
     * adopted space is the CPU corpus this device already has, so its ~1,051 vectors stay
     * searchable instead of going dark until the first GPU drain.
     */
    private val spaceGate =
        SpaceGate(spaceJournal) { message -> android.util.Log.i("LumaSpace", message) }
            .also {
                it.adopt(EmbeddingPrep.adoptedCpuSpace(dims = semanticIndex.dims))
            }

    private val migration = MigrationProgress(spaceGate)

    private val embedding = EmbeddingGemmaSlot(packs, embeddingBackends)

    init {
        embedding.onAcceleratorLost = { role, cause ->
            // Both query and index roles use the pinned corpus basis. A fallback in either
            // makes the accelerated basis unproducible; never rank a CPU query against it.
            spaceGate.pause()
            android.util.Log.w(
                "LumaSpace",
                "backend lost role=$role; space paused reason=${cause.javaClass.simpleName}",
                cause,
            )
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val prefs = context.getSharedPreferences("luma_ml_runtime", Context.MODE_PRIVATE)
                val now = System.currentTimeMillis()
                val previous = prefs.getLong("accelerator_recovery_at", 0L)
                if (now - previous in 0L..600_000L) {
                    android.util.Log.w(
                        "LumaSpace",
                        "accelerator recovery rate limited; space remains paused",
                    )
                } else if (prefs.edit().putLong("accelerator_recovery_at", now).commit()) {
                    // The durable journal is paused and leases recover at startup. Restart only
                    // the isolated ML process; native calls cannot be safely patched in place.
                    kotlinx.coroutines.delay(2_000)
                    android.util.Log.w(
                        "LumaSpace",
                        "restarting isolated ML process after accelerator loss",
                    )
                    android.os.Process.killProcess(android.os.Process.myPid())
                }
            }
        }
        // A query vector is only rankable inside the space that produced it, so the query role's
        // text encoder follows the active space's backend: cpu while the cpu corpus is active, gpu
        // only after a gpu space is published. This is what keeps search correct (and answering)
        // during a rebuild instead of mixing spaces or going dark.
        embedding.querySpaceBackend = {
            when (spaceGate.record()?.active?.backend?.lowercase()) {
                "gpu" -> ResolvedBackend.Gpu
                "npu" -> ResolvedBackend.Npu
                "cpu" -> ResolvedBackend.Cpu
                else -> null
            }
        }
    }

    private val textPack = TextPackSlot(packs)
    private val ocrDetector =
        PpOcrDetectorSlot(
            packs,
            gpu = ocrAcceleration::gpuFor,
            qualifications = embeddingQualification,
            onGpuRejected = ocrAcceleration::rejectGpu,
        )
    private val ocrRecognizer =
        PpOcrRecognizerSlot(
            packs,
            gpu = ocrAcceleration::gpuFor,
            qualifications = embeddingQualification,
            onGpuRejected = ocrAcceleration::rejectGpu,
        )
    private val slots: List<ModelSlot> =
        listOf(
            embedding,
            RfDetrNanoDetector(packs),
            YuNetFaceDetector(packs),
            ArcFaceEmbedder(packs),
            EdgeTamSegmenter(packs),
            OrmbgMatte(packs),
            MagicTouchSegmenter(context, packs),
            // Text in photos. The pack slot is the DAG's `ocr.latin` admission; the engines are
            // separate leases so load admission sees the two real graphs.
            textPack,
            ocrDetector,
            ocrRecognizer,
        )
    private val slotMap = slots.associateBy { it.id }

    private val clock = MonoClock.System
    private val predictor = UsePredictor(clock)
    private val memory = initialMemory()
    val residency =
        ResidencyManager(
                SlotHost(slotMap),
                predictor,
                MemoryBudget.compute(memory),
                // 4 GB devices, or repeated `:ml` deaths this week: single-heavy-model mode
                // (section 9).
                singleHeavy =
                    MemoryBudget.singleHeavy(memory.totalMem) || exits.deathsThisWeek >= 2,
            )
            .also { r -> slots.forEach { r.register(it.descriptor) } }

    private val executor =
        AndroidTaskExecutor(
            ImageSource(context.contentResolver),
            refs,
            semanticIndex,
            faceIndex,
            slotMap,
            backends = embeddingBackends,
            faceGeometry = { faceGeometry },
            space = spaceGate,
        )

    val runtime: MlRuntime =
        MlRuntime(
            scope = scope,
            control = Dispatchers.Default,
            conductorDispatcher = lanes.conductor,
            lanes = lanes,
            // Lanes are enabled for every backend; the resolver decides which one a quantum lists.
            // GPU and NPU work still falls back to a CPU lane when the accelerator lane is not
            // admitted (for example a foreground C3 Still window).
            enabledLanes =
                setOf(Lane.Npu, Lane.Gpu, Lane.CpuBig, Lane.CpuLittle, Lane.Decode, Lane.Net),
            clock = clock,
            wall = WallClock.System,
            executor = executor,
            bulkExecutors =
                listOf(
                    EmbedImageExecutor(
                        ImageSource(context.contentResolver),
                        embedding,
                        semanticIndex,
                        costs,
                        flight,
                        backends = embeddingBackends,
                        space = spaceGate,
                    ),
                    RfDetrObjectsExecutor(
                        ImageSource(context.contentResolver),
                        slotMap.getValue(app.luma.core.ml.models.SlotIds.Objects)
                            as RfDetrNanoDetector,
                        blobs,
                        costs,
                    ),
                    DetectFacesExecutor(executor, blobs),
                    EmbedFacesExecutor(
                        ImageSource(context.contentResolver),
                        slotMap.getValue(app.luma.core.ml.models.SlotIds.FaceEmbed)
                            as ArcFaceEmbedder,
                        blobs,
                        faceIndex,
                    ),
                    BulkOcrExecutor(
                        ImageSource(context.contentResolver),
                        ocrDetector,
                        ocrRecognizer,
                        ocrResults,
                        costs,
                    ),
                ),
            fingerprinter = SampledFingerprinter(context.contentResolver),
            ledger = ledger,
            residency = residency,
            predictor = predictor,
            costs = costs,
            prefs = runtimePrefs,
            tracer = AndroidMlTracer,
            versionOf = ::spaceVersionOf,
            onBulkCommitted = { node, items ->
                // The batch's vectors and ledger row are already durable; advancing the migration
                // cursor here keeps the two in the same step (a crash replays, never skips).
                if (node == AnalysisDag.EMBED_IMAGE) migration.onBatchCommitted(items)
            },
        )

    private val monitor =
        SystemMonitor(context, onSignal = runtime::onSystem, onMemory = runtime::updateMemory)
            .also {
                it.lmkPenalty = if (exits.lmkRecently) 0.7f else 1f
            }

    private fun initialMemory(): MemoryReading {
        val am = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(info)
        return MemoryReading(
            info.totalMem,
            info.availMem,
            info.threshold,
            if (exits.lmkRecently) 0.7f else 1f,
        )
    }

    /**
     * Node keys for the semantic node include the space being written **when that space is not the
     * adopted CPU corpus**. A migration therefore makes every old row stale in one step, while the
     * plain v8 upgrade leaves the completed rows alone (the adopt-then-requeue bug would re-embed
     * the whole library on CPU at ~17 s a photo).
     */
    private fun spaceVersionOf(id: ModelId): String? {
        val base = residency.descriptor(id)?.version ?: return null
        return if (id == SlotIds.Semantic) {
            spaceVersionToken(base, spaceGate.writeSpace())
        } else {
            base
        }
    }

    /**
     * Result probe for root re-seeding. A root is skipped only when its output is genuinely present
     * for this asset in the **space being written** — steady state that is the active space, during
     * a migration it is the target, whose own directory starts empty (so a new space still seeds
     * everything).
     *
     * Only `embed.image` is space-owned. The other roots' result identity is their node key, which
     * [app.luma.core.ml.ledger.RoomWorkLedger.seed] already compares; inventing a second answer
     * here would either be a no-op or skip stale work after a real producer bump.
     */
    private suspend fun reseedResultPresent(node: String, asset: FingerprintedAsset): Boolean {
        if (node != AnalysisDag.EMBED_IMAGE) return false
        // Cheap in-memory check first: most assets have no vector during a first drain.
        if (!semanticIndex.contains(asset.id)) return false
        // The ledger row is the commit point. A vector without one is an uncommitted WAL tail; a
        // row under another fingerprint means the file changed and this vector no longer answers.
        return ledger.get(asset.fp, node)?.state == WorkState.Done
    }

    /**
     * The same probe for the producer-bump pass, which already knows the row is `Done`. It moves a
     * still-present vector to the current key instead of re-queueing it; a failed or missing row is
     * never seen here (the query is `state = done`).
     */
    private fun staleRootResultPresent(node: String, assetId: Long): Boolean =
        node == AnalysisDag.EMBED_IMAGE && semanticIndex.contains(assetId)

    /**
     * Bind the semantic index to the record's active and write spaces, and (re)arm a migration that
     * was interrupted. Runs off the main thread; call after [MlRuntime.start] so seeded rows have
     * loops.
     *
     * The record is the publication boundary. Each space owns its own index directory, so binding
     * can never relabel or truncate another space's corpus: the worst a crash between two writes
     * can leave is an unreferenced target directory.
     */
    private suspend fun resumeSpace() {
        val record = spaceGate.record() ?: return
        // A migration that crashed before its first durable target batch leaves nothing to fall
        // back *to* if we keep it rebuilding: restore the old space so search keeps working, and
        // drop the target-key queue by re-seeding the restored key.
        val effective =
            if (record.state == SpaceState.Rebuilding && record.completedBatches == 0L) {
                val restored = spaceGate.rollbackUnstartedMigration() ?: record
                android.util.Log.i(
                    "LumaSpace",
                    "abandoned unstarted migration id=${record.migrationId}; " +
                        "restored active=${restored.active.marker()}",
                )
                restored
            } else {
                record
            }
        semanticIndex.bind(effective.active, effective.writeSpace)
        // A rollback changed the write space the DAG was built with at start(); rebuild so every
        // queued key matches the restored active space.
        if (effective !== record) runtime.rebuildDag()
        val active = semanticIndex.space()
        if (active != null && active != effective.active) {
            // bind() only reuses a directory whose header matches the requested space, so this
            // means the record's active space has no index files yet (a fresh build). Roots below
            // refill it; the catalog keeps answering from its own copy in the meantime.
            android.util.Log.w(
                "LumaSpace",
                "active index header ${active.marker()} != record " +
                    "${effective.active.marker()}; active rows=${semanticIndex.size}",
            )
        }
        if (effective.state != SpaceState.Active) {
            android.util.Log.i(
                "LumaSpace",
                "resuming space state=${effective.state} " +
                    "active=${effective.active.marker()} write=${effective.writeSpace.marker()} " +
                    "batches=${effective.completedBatches}",
            )
            // Re-arm the roots under the (possibly new) key. A resumed drain re-queues only what
            // the
            // space being written does not already hold; a committed vector is adopted, not redone.
            ledger.reseedRoots(
                runtime.dag,
                setOf(app.luma.core.model.IndexSpace.Visual),
                hasResult = ::reseedResultPresent,
            )
            ledger.seedMissingDependents(runtime.dag, ::spaceVersionOf)
            runtime.notifyWorkQueued()
        }
    }

    private fun start() {
        // Route scheduler diagnostics to logcat (the scheduler module stays pure JVM).
        app.luma.core.ml.scheduler.MlLog.sink = { level, message, error ->
            if (level == 'E') android.util.Log.e("LumaIndex", message, error)
            else android.util.Log.i("LumaIndex", message)
        }
        registerDebugHooks()
        scope.launch(Dispatchers.IO) {
            // Resolve the embedding backend before the runtime consumes bulk work. The model
            // header probe reads ~2 KB; the expensive ModelInfo cross-check runs only when the
            // file declares NPU but not a brand. Never on the main thread.
            val semantic = ModelCatalog.Semantic
            embeddingBackends.prefetch(
                if (packs.isVerified(semantic)) packs.fileFor(semantic) else null
            )
            // WAL recovery: truncate vectors past the last committed seq (section 1.6). The
            // semantic
            // index binds to the record's spaces below; the face index has no spaces.
            faceIndex.recover((ledger.maxPayloadRef(AnalysisDag.EMBED_FACES) + 1).toInt())
            // Crash attribution: what was in flight when a native crash killed us.
            flight.previous?.let { (fp, node) ->
                if (exits.nativeCrashLast) ledger.fail(ContentFp(fp), node, crashAttributed = true)
            }
            flight.clear()
            // A killed process leaves its claimed rows `Running`, and nothing else ever releases
            // them: no job exists to cancel, and the drain's expired-lease reclaim re-marks them
            // `Running` with a fresh lease. This database has one writer process — at start, no
            // claim can be live, so every `Running` row is an orphan from the dead process.
            val orphans = ledger.releaseOrphanedClaims()
            if (orphans > 0) {
                android.util.Log.i("LumaIndex", "startup lease release requeued=$orphans")
            }
            // Bind the index before the stale-key pass so its result probe can see the space that
            // will be written. resumeSpace() binds again (idempotent) and may roll back an
            // unstarted
            // migration, in which case its re-seed reconciles the restored key.
            spaceGate.record()?.let { semanticIndex.bind(it.active, it.writeSpace) }
            // A producer bump (new embedder/model version) changes dependent node keys while the
            // upstream rows stay Done, so nothing would ever re-run them. Re-queue that stale work
            // before the stream loops start and before coverage is published.
            val stale =
                ledger.requeueStaleKeys(
                    runtime.dag,
                    // The expected key must be the one the DAG is producing. Comparing against the
                    // bare model version re-queued a tokenised space's whole corpus on every start.
                    versionOf = ::spaceVersionOf,
                    hasResult = ::staleRootResultPresent,
                )
            if (stale > 0) {
                android.util.Log.i("LumaIndex", "producer bump requeued $stale stale rows")
            }
            runtime.start()
            resumeSpace()
            monitor.start(scope) { true }
            ready.complete(Unit)
            startAutomaticSpaceAdoption()
        }
    }

    /**
     * Adopt an accelerated vector space without any debug action.
     *
     * The rule: once the runtime is up and the durable record says a complete **CPU** corpus is
     * active, and this process can actually produce a non-CPU index space, start the rebuild into
     * it — but only while the device would also accept bulk work (charge/battery/thermal gates).
     * Otherwise do nothing and re-check later; a hot or unplugged phone must not start a drain.
     *
     * This never *adopts* an unvalidated accelerator space: it begins a rebuild whose first
     * successful batch is the validation, and a shape that cannot open falls back to CPU (which
     * makes the producible space `cpu` again, so nothing is started). Search keeps answering from
     * the still-active CPU space for the whole rebuild.
     */
    private fun startAutomaticSpaceAdoption() {
        scope.launch(Dispatchers.IO) {
            ready.await()
            while (true) {
                runCatching { maybeAdoptAcceleratedSpace() }
                    .onFailure { android.util.Log.w("LumaSpace", "auto adoption failed", it) }
                kotlinx.coroutines.delay(AUTO_ADOPT_POLL_MILLIS)
            }
        }
    }

    private suspend fun maybeAdoptAcceleratedSpace() {
        val current = spaceGate.record() ?: return
        // An accelerator-backed migration that stopped because the engine went away resumes here,
        // on the same eligibility gates as a fresh start: no relaunch, no fixed retry of a drain.
        if (current.state == SpaceState.Paused) {
            maybeResumeSpace()
            return
        }
        // A rebuild is already the adopted state; nothing to start.
        if (current.state != SpaceState.Active) return
        if (!current.active.backend.equals("cpu", ignoreCase = true)) return
        val semantic = ModelCatalog.Semantic
        val file = (if (packs.isVerified(semantic)) packs.fileFor(semantic) else null) ?: return
        embeddingBackends.invalidate()
        val plan = embeddingBackends.resolve(file)
        val target = plan.spaceFor(EmbeddingRole.Index, vision = true, semanticIndex.dims)
        if (target.backend.equals("cpu", ignoreCase = true)) {
            // The accelerator did not resolve (or could not open): stay on the CPU corpus.
            return
        }
        if (!runtime.bulkEligibleNow()) return
        android.util.Log.i(
            "LumaSpace",
            "auto adoption begin from=${current.active.marker()} to=${target.marker()} " +
                "(${plan.reason})",
        )
        startSpaceMigration(target.backend)
    }

    /** WAL is not a publication boundary: only current completed ledger rows certify results. */
    suspend fun imageVectorPage(
        after: app.luma.core.ml.api.ImageVectorCursor
    ): app.luma.core.ml.api.ImageVectorPage? {
        ready.await()
        if (!runtimePrefs.indexPolicy.understandingEnabled) return null
        val key = imageNodeKey()
        val rows =
            db.ledgerDao()
                .committedImagePage(
                    key,
                    after.sequence,
                    after.asset,
                    app.luma.core.ml.api.ImageVectorPage.MAX_RECORDS,
                )
        val records = rows.mapNotNull { row ->
            val vector =
                publishedImageVector(row.assetId, row.sequence, semanticIndex::vectorOf) {
                    val owner = db.ledgerDao().asset(row.assetId)
                    if (owner == null || owner.revision != row.revision || owner.fp == null)
                        emptyList()
                    else db.ledgerDao().assetsFor(owner.fp)
                } ?: return@mapNotNull null
            app.luma.core.ml.api.ImageVectorRecord(
                app.luma.core.ml.api.AssetId(row.assetId),
                row.revision,
                vector,
            )
        }
        if (!runtimePrefs.indexPolicy.understandingEnabled) return null
        val cursor =
            rows.lastOrNull()?.let {
                app.luma.core.ml.api.ImageVectorCursor(it.sequence, it.assetId)
            } ?: after
        // Every page carries the store id of the space being written, so the catalog tags the rows
        // (and never merges a page from a space that is not the published one).
        val storeId =
            spaceGate.writeSpace()?.let(VectorSpaceStore::id)
                ?: app.luma.core.ml.api.ImageVectorPage.MODEL
        return app.luma.core.ml.api.ImageVectorPage(cursor, storeId, records)
    }

    /**
     * Key every deliverable `embed.image` result carries for the current semantic space. Both the
     * catalog replay and the debug certification must use it: a row certified under a stale key
     * would never be delivered, so `searchable` would disagree with the certified count.
     */
    private suspend fun imageNodeKey(): String {
        val version = spaceVersionOf(SlotIds.Semantic)
        val dag = AnalysisDag.standard(setOf(AnalysisDag.EMBED_IMAGE)) { version }
        return app.luma.core.ml.scheduler.NodeKeys.key(
            dag.node(AnalysisDag.EMBED_IMAGE),
            version,
            emptyList(),
        )
    }

    /**
     * One bounded page of durable OCR results. Consent is re-read here because a page is a derived
     * personal-data read; a revoked understanding consent stops delivery immediately. Rows only
     * appear when they still join a committed `ocr.latin` ledger row (see `OcrResultStore`).
     */
    suspend fun ocrPage(after: app.luma.core.model.AnalysisCursor): app.luma.core.model.OcrPage? {
        ready.await()
        if (!runtimePrefs.indexPolicy.understandingEnabled) return null
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            ocrResults.page(AnalysisDag.OCR_LATIN, after)
        }
    }

    /**
     * One bounded page of committed object detections. Rows are joined to the current ledger commit
     * and the content-addressed `detect.obj` blob; a stale revision or missing blob is dropped,
     * never guessed. The cursor follows the commit, including edits to an earlier asset.
     */
    suspend fun objectPage(
        after: app.luma.core.model.AnalysisCursor
    ): app.luma.core.model.ObjectPage? {
        ready.await()
        if (!runtimePrefs.indexPolicy.understandingEnabled) return null
        val key = db.ledgerDao().committedObjectNodeKey() ?: return null
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val rows =
                db.ledgerDao().committedObjectPage(key, after.sequence, after.assetId, OBJECT_PAGE)
            val records = rows.mapNotNull { row ->
                blobs.read(AnalysisDag.DETECT_OBJECTS, ContentFp(row.assetFp)) { input ->
                    val count = input.readInt()
                    if (count !in 0..MAX_OBJECT_BOXES) return@read null
                    val labels = HashMap<Int, Pair<Int, Float>>(count.coerceAtMost(64))
                    repeat(count) {
                        input.readFloat() // x1
                        input.readFloat() // y1
                        input.readFloat() // x2
                        input.readFloat() // y2
                        val score = input.readFloat()
                        val classId = input.readInt()
                        if (
                            !score.isFinite() ||
                                classId !in
                                    0 until app.luma.core.model.AnalysisVersions.ObjectClassCount
                        )
                            return@read null
                        val prev = labels[classId]
                        labels[classId] = (prev?.first ?: 0) + 1 to maxOf(prev?.second ?: 0f, score)
                    }
                    app.luma.core.model.ObjectRecord(
                        assetId = row.assetId,
                        revision = row.revision,
                        labels =
                            labels.entries
                                .map { (id, value) ->
                                    app.luma.core.model.ObjectLabel(
                                        label =
                                            app.luma.core.ml.pipeline.CocoLabels.of(id).lowercase(),
                                        classId = id,
                                        count = value.first,
                                        bestScore = value.second,
                                    )
                                }
                                .sortedWith(
                                    compareByDescending<app.luma.core.model.ObjectLabel> {
                                            it.count
                                        }
                                        .thenByDescending { it.bestScore }
                                ),
                        version = app.luma.core.model.AnalysisVersions.Objects,
                    )
                }
            }
            if (!runtimePrefs.indexPolicy.understandingEnabled) return@withContext null
            val cursor =
                rows.lastOrNull()?.let {
                    app.luma.core.model.AnalysisCursor(it.sequence, it.assetId)
                } ?: after
            app.luma.core.model.ObjectPage(cursor, records)
        }
    }

    /** One bounded page of committed face observations for People. */
    suspend fun facePage(after: app.luma.core.model.AnalysisCursor): app.luma.core.model.FacePage? {
        ready.await()
        val policy = runtimePrefs.indexPolicy
        if (!policy.understandingEnabled || !policy.facesEnabled) return null
        if (residency.descriptor(app.luma.core.ml.models.SlotIds.FaceEmbed)?.version == null)
            return null
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val rows = db.ledgerDao().committedFacePage(after.sequence, after.assetId, FACE_PAGE)
            val records = rows.mapNotNull { row ->
                val record =
                    app.luma.core.ml.pipeline.FaceResults.read(
                        blobs,
                        ContentFp(row.assetFp),
                    ) ?: return@mapNotNull null
                if (record.version != app.luma.core.model.AnalysisVersions.FacesYuNetArcFaceR50)
                    return@mapNotNull null
                // Blobs are content-addressed: one record can serve several catalog ids, and
                // the ledger row's revision is the catalog's current revision.
                record.copy(assetId = row.assetId, revision = row.revision)
            }
            val cursor =
                rows.lastOrNull()?.let {
                    app.luma.core.model.AnalysisCursor(it.sequence, it.assetId)
                } ?: after
            app.luma.core.model.FacePage(cursor, records)
        }
    }

    /**
     * Reconciles the runtime's durable face evidence against the catalog's. The caller states the
     * catalog fact (its face tables are empty — a purge ran); this side knows whether the ledger
     * still claims face results. Both true means the ledger is lying about evidence nobody holds:
     * the rows return to the state the evidence is in and a re-consent genuinely re-detects.
     *
     * Idempotent: after the forget there are no `Done` face rows left, so a second call is a no-op.
     * The catalog's own lag during a healthy first drain is the one honest ambiguity — the caller
     * runs this at consent changes and collection starts, not per poll, and a wrongly requeued
     * fresh row is re-detected once, never lost.
     *
     * @return true when stale face results were forgotten.
     */
    suspend fun reconcileFaceEvidence(catalogFaceEvidenceEmpty: Boolean): Boolean {
        ready.await()
        if (!catalogFaceEvidenceEmpty) return false
        if (ledger.coverage(AnalysisDag.DETECT_FACES).done == 0) return false
        val report = faceEvidence.forget()
        runtime.notifyWorkQueued()
        android.util.Log.i(
            "LumaIndex",
            "face evidence forgotten requeued=${report.requeuedFaces} " +
                "embedRowsDeleted=${report.deletedEmbeddings} reason=catalog-purge",
        )
        return true
    }

    /** A model pack changed on disk (downloaded, verified, deleted). */
    fun refreshModels() {
        for (s in slots) residency.refreshDisk(s.id)
        // A newly verified file may declare different backends; re-probe on the next open().
        embeddingBackends.invalidate()
        scope.launch(Dispatchers.IO) {
            // A resumed accelerator re-probes here; if the paused space is producible again the
            // stream resumes the *same* migration rather than starting a new one.
            runCatching { maybeResumeSpace() }
            // Residency levels are now current: rebuild the graph so a pack verified while `:ml`
            // was alive enables its nodes, then re-arm work skipped while the slot was absent.
            // Both run on the runtime's control dispatcher; a deleted pack removes its nodes and
            // stops only their loops.
            val changed = runtime.rebuildDag()
            runtime.rearmSkippedWork()
            val stale =
                ledger.requeueStaleKeys(
                    runtime.dag,
                    versionOf = ::spaceVersionOf,
                    hasResult = ::staleRootResultPresent,
                )
            if (stale > 0) {
                android.util.Log.i("LumaIndex", "producer bump requeued $stale stale rows")
            }
            // Reconcile even when the node set is unchanged: rows can be missing after a purge,
            // a partial restore or a model-version change. Backfill is bounded and idempotent.
            ledger.seedMissingDependents(
                runtime.dag,
                versionOf = ::spaceVersionOf,
            )
            runtime.notifyWorkQueued()
        }
    }

    /**
     * Debug-only embedding bake-off. Encodes each asset once (outside the timed region), then
     * embeds the same bytes with CPU and then GPU through [EmbeddingGemmaSlot.bakeOff] — one engine
     * at a time, sequential, never two. Logs per-asset cosine and ms/photo plus a summary under
     * `LumaIndex`. It never writes the vector index, changes the backend plan or touches the model
     * version: it only measures. See docs/development/gpu-embedding-2026-11-11.md.
     */
    internal fun debugBakeOff(ids: LongArray) {
        if (ids.isEmpty()) {
            android.util.Log.w("LumaIndex", "bakeoff: no asset ids")
            return
        }
        scope.launch(Dispatchers.IO) {
            ready.await()
            val images = ImageSource(context.contentResolver)
            val encoded = ArrayList<ByteArray>(ids.size)
            val used = ArrayList<Long>(ids.size)
            for (id in ids) {
                val ref = refs.get(app.luma.core.ml.api.AssetId(id))
                if (ref == null) {
                    android.util.Log.w("LumaIndex", "bakeoff skip asset=$id (no ref)")
                    continue
                }
                val decoded = runCatching { images.encodedForEmbedding(ref) }
                val bytes = decoded.getOrNull()
                if (bytes == null) {
                    android.util.Log.w(
                        "LumaIndex",
                        "bakeoff skip asset=$id " +
                            "(${decoded.exceptionOrNull()?.javaClass?.simpleName})",
                    )
                    continue
                }
                encoded += bytes
                used += id
            }
            if (encoded.isEmpty()) {
                android.util.Log.w("LumaIndex", "bakeoff: no readable assets")
                return@launch
            }
            val attempt = runCatching { embedding.bakeOff(encoded, semanticIndex.dims) }
            attempt.exceptionOrNull()?.let { android.util.Log.e("LumaIndex", "bakeoff failed", it) }
            val report = attempt.getOrNull() ?: return@launch
            report.error?.let { android.util.Log.w("LumaIndex", "bakeoff error: $it") }
            var sum = 0.0
            var min = 1f
            var cpuTotal = 0L
            var gpuTotal = 0L
            for (i in report.cosine.indices) {
                val c = report.cosine[i]
                sum += c
                min = minOf(min, c)
                cpuTotal += report.cpuNanos[i]
                gpuTotal += report.gpuNanos[i]
                android.util.Log.i(
                    "LumaIndex",
                    "bakeoff asset=${used[i]} cosine=${fmt(c)} " +
                        "fullCosine=${fmt(report.fullCosine.getOrElse(i) { -1f })} " +
                        "repeatCosine=${fmt(report.repeatCosine.getOrElse(i) { -1f })} " +
                        "cpuMs=${report.cpuNanos[i] / 1_000_000} " +
                        "gpuMs=${report.gpuNanos[i] / 1_000_000}",
                )
            }
            val n = report.cosine.size
            if (n > 0) {
                val mean = (sum / n).toFloat()
                val full = report.fullCosine.filter { it.isFinite() && it >= 0f }
                val fullMean = if (full.isEmpty()) -1f else full.sum() / full.size
                val fullMin = full.minOrNull() ?: -1f
                val repeat = report.repeatCosine.filter { it.isFinite() && it >= 0f }
                val repeatMean = if (repeat.isEmpty()) -1f else repeat.sum() / repeat.size
                val repeatMin = repeat.minOrNull() ?: -1f
                val cpuP95 = percentile(report.cpuNanos, 0.95)
                val gpuP95 = percentile(report.gpuNanos, 0.95)
                android.util.Log.i(
                    "LumaIndex",
                    "bakeoff summary n=$n meanCosine=${fmt(mean)} " +
                        "minCosine=${fmt(min)} meanFullCosine=${fmt(fullMean)} " +
                        "minFullCosine=${fmt(fullMin)} " +
                        "meanRepeatCosine=${fmt(repeatMean)} " +
                        "minRepeatCosine=${fmt(repeatMin)} " +
                        "cpuMsPerPhoto=${cpuTotal / n / 1_000_000} " +
                        "gpuMsPerPhoto=${gpuTotal / n / 1_000_000} " +
                        "cpuP95Ms=${cpuP95 / 1_000_000} " +
                        "gpuP95Ms=${gpuP95 / 1_000_000} " +
                        "cpuInitMs=${report.cpuInitNanos / 1_000_000} " +
                        "gpuInitMs=${report.gpuInitNanos / 1_000_000}",
                )
                // ml-runtime.md section 4.6 gate. A fast-but-wrong delegate must stay disabled:
                // the two vector spaces may never be mixed silently under one node key. The
                // stored 256-D prefix alone can hide a divergent tail, so full width is required.
                val pass =
                    report.cosine.all { it >= 0.995f } &&
                        mean >= 0.999f &&
                        min >= 0.99f &&
                        full.isNotEmpty() &&
                        full.all { it >= 0.995f } &&
                        fullMean >= 0.999f &&
                        fullMin >= 0.99f &&
                        repeat.isNotEmpty() &&
                        repeat.all { it >= 0.999f }
                android.util.Log.i(
                    "LumaIndex",
                    "bakeoff parity ${if (pass) "PASS" else "FAIL"} " +
                        "(stored+full per-asset >= 0.995, mean >= 0.999, min >= 0.99)",
                )
            }
        }
    }

    /**
     * Debug-only adb surface for the backend experiment. Registered inside `:ml` (the only process
     * that owns an EmbeddingGemma engine) and only when the app is debuggable, so release builds
     * expose nothing. Actions:
     *
     * - `app.luma.debug.EMBED_BAKEOFF` with a `long[] ids` extra: run [debugBakeOff].
     * - `app.luma.debug.CPU_STAGES` with a `boolean enabled` extra: turn the CPU stage trace on or
     *   off (on by default in a debug build). It prints `perf …` lines; see
     *   `docs/research/cpu-baseline-2026-11-15.md` for the parse.
     * - `app.luma.debug.SET_EMBEDDING_BACKEND` with a `backend` extra (`cpu`/`gpu`/`auto`/`npu`):
     *   write the `embedding_backend` preference that had a reader and no writer. It applies to the
     *   next engine open, so restart `:ml` to switch the live session.
     * - `app.luma.debug.FACE_PRIORITY` with a `long[] assets` extra: move that bounded subset to
     *   the front of its queues. Used to re-embed a verification slice without waiting for a whole
     *   library pass; rank is derived data.
     * - `app.luma.debug.SET_FACE_GEOMETRY` with a `geometry` extra (`stretch`/`letterbox`): switch
     *   the detector's input fitting for new detections. The vector-space producer is unchanged, so
     *   this is an A/B experiment, not an adoption.
     * - `app.luma.debug.DUMP_FACE_STAGES` with an `asset` long: capture one asset's decoded pixels,
     *   detector tensor, raw/mapped landmarks, 112 crop and ArcFace tensor under
     *   `files/face-stages/<asset>/`. See `docs/development/face-golden-protocol.md`.
     * - `app.luma.debug.EMBEDDING_ENGINE_CONFIG` with `text`/`vision` (`cpu`/`gpu`/`npu`) and
     *   `dtype` (`default`/`float32`/`float16`/`int8`/`int16`) extras, or `reset=true`: override
     *   the *shape* of the next engine open without a rebuild. It applies on top of role pinning,
     *   the live engine reopens on the next invoke, and the prep marker (compiled-cache key and
     *   vector space identity) gains a `#dbg-…` tag so shapes can never share a corpus. Debug only.
     */
    private fun registerDebugHooks() {
        val flags = context.applicationInfo?.flags ?: 0
        if (flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        // CPU stage trace on by default for a debug build: a device CPU baseline needs decode /
        // invoke / persist split per stage, and a debug build is the only build that runs it.
        app.luma.core.ml.scheduler.CpuStages.enabled = true
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(receiverContext: Context, intent: Intent) {
                    when (intent.action) {
                        ACTION_DEBUG_CPU_STAGES -> {
                            val on = intent.getBooleanExtra("enabled", true)
                            app.luma.core.ml.scheduler.CpuStages.enabled = on
                            app.luma.core.ml.scheduler.CpuStages.logSummary("cpu-stages on=$on")
                            android.util.Log.i("LumaIndex", "cpu stages enabled=$on")
                        }
                        ACTION_DEBUG_RAW_IMAGES -> {
                            val ids = intent.getLongArrayExtra("ids") ?: return
                            if (ids.size !in 1..12) return
                            val pending = goAsync()
                            scope.launch(Dispatchers.IO) {
                                try {
                                    ready.await()
                                    val images = ImageSource(context.contentResolver)
                                    val results = org.json.JSONArray()
                                    for (id in ids) {
                                        val row = org.json.JSONObject().put("image_id", id)
                                        try {
                                            val ref =
                                                requireNotNull(
                                                    refs.get(app.luma.core.ml.api.AssetId(id))
                                                )
                                            val bytes = images.encodedForEmbedding(ref)
                                            val full =
                                                synchronized(embedding) {
                                                    embedding.embedImage(bytes)
                                                }
                                            val vector =
                                                app.luma.core.ml.api.Vector.truncateNormalized(
                                                        full,
                                                        256,
                                                    )
                                                    .toFloatArray()
                                            row.put(
                                                "model",
                                                app.luma.core.ml.api.ImageVectorPage.MODEL,
                                            )
                                            row.put("vector", org.json.JSONArray(vector.toList()))
                                            row.put(
                                                "full_vector",
                                                org.json.JSONArray(full.toList()),
                                            )
                                        } catch (error: Exception) {
                                            row.put(
                                                "error",
                                                error.javaClass.simpleName + ": " + error.message,
                                            )
                                        }
                                        results.put(row)
                                    }
                                    File(context.filesDir, "search-raw-image-vectors.json")
                                        .writeText(results.toString())
                                    android.util.Log.i(
                                        "LumaIndex",
                                        "raw image diagnostic written rows=${results.length()}",
                                    )
                                } catch (error: Exception) {
                                    android.util.Log.e(
                                        "LumaIndex",
                                        "raw image diagnostic failed",
                                        error,
                                    )
                                } finally {
                                    pending.finish()
                                }
                            }
                        }
                        ACTION_DEBUG_RAW_TEXT -> {
                            val raw = intent.getStringExtra("queries") ?: return
                            val pending = goAsync()
                            scope.launch(Dispatchers.IO) {
                                try {
                                    ready.await()
                                    val inputs = org.json.JSONArray(raw)
                                    require(inputs.length() in 1..12) {
                                        "expected 1..12 diagnostic queries"
                                    }
                                    val results = org.json.JSONArray()
                                    for (i in 0 until inputs.length()) {
                                        val text = inputs.getString(i)
                                        require(text.length <= 512) { "diagnostic query too long" }
                                        val row = org.json.JSONObject().put("query", text)
                                        try {
                                            // Debug-only raw prompt ablation: bypass only the task
                                            // prefix, retaining the real engine and model lock.
                                            val full =
                                                synchronized(embedding) {
                                                    embedding.embedText(text)
                                                }
                                            val vector =
                                                app.luma.core.ml.api.Vector.truncateNormalized(
                                                        full,
                                                        256,
                                                    )
                                                    .toFloatArray()
                                            row.put(
                                                "model",
                                                app.luma.core.ml.api.ImageVectorPage.MODEL,
                                            )
                                            row.put("vector", org.json.JSONArray(vector.toList()))
                                            row.put(
                                                "full_vector",
                                                org.json.JSONArray(full.toList()),
                                            )
                                        } catch (error: Exception) {
                                            row.put(
                                                "error",
                                                error.javaClass.simpleName + ": " + error.message,
                                            )
                                        }
                                        results.put(row)
                                    }
                                    File(context.filesDir, "search-raw-query-vectors.json")
                                        .writeText(results.toString())
                                    android.util.Log.i(
                                        "LumaIndex",
                                        "raw query diagnostic written rows=${results.length()}",
                                    )
                                } catch (error: Exception) {
                                    android.util.Log.e(
                                        "LumaIndex",
                                        "raw query diagnostic failed",
                                        error,
                                    )
                                } finally {
                                    pending.finish()
                                }
                            }
                        }
                        ACTION_DEBUG_BAKEOFF -> {
                            val ids = intent.getLongArrayExtra("ids") ?: LongArray(0)
                            android.util.Log.i("LumaIndex", "bakeoff request assets=${ids.size}")
                            debugBakeOff(ids)
                        }
                        ACTION_DEBUG_FACE_PRIORITY -> {
                            val ids = intent.getLongArrayExtra("assets") ?: LongArray(0)
                            scope.launch(Dispatchers.IO) {
                                val n = ledger.prioritize(ids.toList())
                                runtime.notifyWorkQueued()
                                android.util.Log.i(
                                    "LumaIndex",
                                    "debug face priority assets=$n",
                                )
                            }
                        }
                        ACTION_DEBUG_DUMP_FACE_STAGES -> {
                            val id = intent.getLongExtra("asset", -1L)
                            if (id <= 0) return
                            val dir = File(context.filesDir, "face-stages/$id").apply { mkdirs() }
                            FaceStageDump.pending = FaceStageDump.Request(id, dir)
                            android.util.Log.i(
                                "LumaIndex",
                                "face stage dump armed asset=$id dir=${dir.absolutePath}",
                            )
                        }
                        ACTION_DEBUG_FACE_GEOMETRY -> {
                            val raw = intent.getStringExtra("geometry") ?: return
                            val value =
                                FaceDetectorGeometry.entries.firstOrNull {
                                    it.name.equals(raw, ignoreCase = true)
                                }
                            if (value == null) {
                                android.util.Log.w("LumaIndex", "unknown face_geometry=$raw")
                                return
                            }
                            faceGeometry = value
                            receiverContext
                                .getSharedPreferences("luma_ml_runtime", Context.MODE_PRIVATE)
                                .edit()
                                .putString("face_geometry", value.name)
                                .apply()
                            // No vector-space change: only new detections use the new fitting. The
                            // producer stays `yunet@2023mar-lm` until an adoption decision.
                            android.util.Log.i(
                                "LumaIndex",
                                "face_geometry=${value.name.lowercase()} (next detect.face)",
                            )
                        }
                        ACTION_DEBUG_OVERRUN -> {
                            // Prove a governor lane ban on a real device: three frame overruns
                            // inside the 10 s suspect window blame the bulk quanta they overlap.
                            val count = intent.getIntExtra("count", 4).coerceIn(1, 10)
                            scope.launch(Dispatchers.Default) {
                                repeat(count) {
                                    val now = System.nanoTime()
                                    runtime.signal(UiSignal.FrameOverrun(now - 2_000_000_000L, now))
                                    kotlinx.coroutines.delay(300)
                                }
                                logGovernorState("after overruns=$count")
                            }
                        }
                        ACTION_DEBUG_GOVERNOR -> {
                            scope.launch(Dispatchers.Default) { logGovernorState("on demand") }
                        }
                        ACTION_DEBUG_VISION_BUDGET -> {
                            // What the container itself declares about the vision budget. One
                            // signature means `visionTokensPerImage` only trims the text prefix; a
                            // list means the budget also selects a different vision graph.
                            scope.launch(Dispatchers.IO) {
                                val semantic = ModelCatalog.Semantic
                                val file =
                                    if (packs.isVerified(semantic)) packs.fileFor(semantic)
                                    else null
                                if (file == null) {
                                    android.util.Log.w("LumaIndex", "vision budget: model missing")
                                    return@launch
                                }
                                runCatching {
                                    val info = ModelInfo.from(file.absolutePath)
                                    try {
                                        android.util.Log.i(
                                            "LumaIndex",
                                            "vision budget maxVisionTokens=" +
                                                "${info.maxVisionTokenBudget()} " +
                                                "sigs=" +
                                                (info.visionSignatureSelection()?.toList()
                                                    ?: "null") +
                                                " maxContext=${info.maxContextTokens()} " +
                                                "dynamic=${info.isDynamicContext()} " +
                                                "textSigs=" +
                                                info.supportedBackends(Modality.TEXT),
                                        )
                                    } finally {
                                        info.close()
                                    }
                                }
                                    .onFailure {
                                        android.util.Log.e(
                                            "LumaIndex",
                                            "vision budget probe failed",
                                            it,
                                        )
                                    }
                            }
                        }
                        ACTION_DEBUG_ENGINE_CONFIG -> {
                            // Debug engine shape for the four-way comparison: role pinning stays,
                            // this projects the pinned stage and the activation dtype on top. The
                            // live engine reopens on the next invoke and the prep marker (cache +
                            // space identity) changes with the shape.
                            if (intent.getBooleanExtra("reset", false)) {
                                val st = EmbeddingConfigOverride.clear()
                                embeddingBackends.invalidate()
                                android.util.Log.i(
                                    "LumaBackend",
                                    "engine override cleared gen=${st.generation} " +
                                        "prep=${EmbeddingPrep.marker()}",
                                )
                            } else {
                                val text = resolveBackendExtra(intent, "text")
                                val vision = resolveBackendExtra(intent, "vision")
                                val dtype = resolveDtypeExtra(intent)
                                val threads = intent.getIntExtra("threads", 0).takeIf { it > 0 }
                                val st = EmbeddingConfigOverride.set(text, vision, dtype, threads)
                                embeddingBackends.invalidate()
                                android.util.Log.i(
                                    "LumaBackend",
                                    "engine override text=${st.text} vision=${st.vision} " +
                                        "dtype=${st.activationDataType} threads=${st.cpuThreads} " +
                                        "gen=${st.generation} prep=${EmbeddingPrep.marker()}",
                                )
                            }
                        }
                        ACTION_DEBUG_BACKEND -> {
                            val raw = intent.getStringExtra("backend") ?: return
                            val value =
                                EmbeddingBackend.entries.firstOrNull {
                                    it.name.equals(raw, ignoreCase = true)
                                }
                            if (value == null) {
                                android.util.Log.w(
                                    "LumaBackend",
                                    "unknown embedding_backend=$raw",
                                )
                                return
                            }
                            val committed =
                                receiverContext
                                    .getSharedPreferences("luma_ml_runtime", Context.MODE_PRIVATE)
                                    .edit()
                                    .putString("embedding_backend", value.name)
                                    .commit()
                            // Never re-resolve here: changing the plan under a live engine would
                            // desynchronise its CPU/GPU decision from the engine actually open.
                            embeddingBackends.invalidate()
                            android.util.Log.i(
                                "LumaBackend",
                                "embedding_backend=${value.name.lowercase()} " +
                                    "persisted=$committed; restart :ml " +
                                    "(adb shell am force-stop ${context.packageName}) to apply",
                            )
                        }
                        ACTION_DEBUG_OCR_PROBE -> {
                            val pending = goAsync()
                            scope.launch(Dispatchers.Default) {
                                try {
                                    ready.await()
                                    ocrProbe()
                                } catch (error: Throwable) {
                                    android.util.Log.e(
                                        "LumaIndex",
                                        "ocr probe failed",
                                        error,
                                    )
                                } finally {
                                    pending.finish()
                                }
                            }
                        }
                        ACTION_DEBUG_CERTIFY_VECTORS -> {
                            // Deliberately not goAsync: certifying ~2.7k rows can outlast the
                            // broadcast budget, and this receiver lives in the long-running `:ml`
                            // host that owns the index. The run is idempotent (a second broadcast
                            // certifies 0) and reports one summary line to logcat when it ends.
                            scope.launch(Dispatchers.IO) {
                                try {
                                    certifyVectors()
                                } catch (t: Throwable) {
                                    android.util.Log.e("LumaIndex", "certify failed", t)
                                }
                            }
                        }
                        ACTION_SPACE_MIGRATE -> {
                            val target = intent.getStringExtra("target") ?: "gpu"
                            scope.launch(Dispatchers.IO) {
                                runCatching { startSpaceMigration(target) }
                                    .onFailure {
                                        android.util.Log.e("LumaSpace", "migrate failed", it)
                                    }
                            }
                        }
                        ACTION_SPACE_COMPLETE ->
                            scope.launch(Dispatchers.IO) {
                                runCatching { publishSpace() }
                                    .onFailure {
                                        android.util.Log.e("LumaSpace", "publish failed", it)
                                    }
                            }
                        ACTION_SPACE_UNDO ->
                            scope.launch(Dispatchers.IO) {
                                runCatching { undoSpace() }
                                    .onFailure {
                                        android.util.Log.e("LumaSpace", "undo failed", it)
                                    }
                            }
                        ACTION_SPACE_STATE ->
                            scope.launch(Dispatchers.IO) {
                                runCatching { logSpaceState() }
                            }
                    }
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(ACTION_DEBUG_BAKEOFF)
                addAction(ACTION_DEBUG_RAW_TEXT)
                addAction(ACTION_DEBUG_RAW_IMAGES)
                addAction(ACTION_DEBUG_BACKEND)
                addAction(ACTION_DEBUG_FACE_PRIORITY)
                addAction(ACTION_DEBUG_FACE_GEOMETRY)
                addAction(ACTION_DEBUG_DUMP_FACE_STAGES)
                addAction(ACTION_DEBUG_OCR_PROBE)
                addAction(ACTION_DEBUG_CPU_STAGES)
                addAction(ACTION_DEBUG_OVERRUN)
                addAction(ACTION_DEBUG_GOVERNOR)
                addAction(ACTION_DEBUG_ENGINE_CONFIG)
                addAction(ACTION_DEBUG_VISION_BUDGET)
                addAction(ACTION_DEBUG_CERTIFY_VECTORS)
                addAction(ACTION_SPACE_MIGRATE)
                addAction(ACTION_SPACE_COMPLETE)
                addAction(ACTION_SPACE_UNDO)
                addAction(ACTION_SPACE_STATE)
            }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    private fun fmt(value: Float): String = String.format(java.util.Locale.US, "%.4f", value)

    /**
     * Debug-only OCR tensor probe: deterministic non-zero detector/recognizer inputs, one GPU vs
     * CPU comparison per slot. Text/box parity is inferred only if the tensor parity passes; the
     * result is logged, never written to the OCR ledger.
     */
    private fun ocrProbe() {
        ocrDetector.stepUp(ResidencyLevel.OnDisk)
        ocrDetector.stepUp(ResidencyLevel.Mapped)
        ocrRecognizer.stepUp(ResidencyLevel.OnDisk)
        ocrRecognizer.stepUp(ResidencyLevel.Mapped)
        try {
            val detInput =
                FloatArray(3 * PpOcrDetectorSlot.DET_SIDE * PpOcrDetectorSlot.DET_SIDE) {
                    (((it * 31) % 256) - 127.5f) / 127.5f
                }
            val detStart = System.nanoTime()
            val detOut = ocrDetector.detect(detInput)
            val detMs = (System.nanoTime() - detStart) / 1_000_000
            android.util.Log.i(
                "LumaIndex",
                "ocr.det probe ms=$detMs values=${detOut.size}",
            )

            val recInput =
                FloatArray(3 * PpOcrRecognizerSlot.REC_HEIGHT * PpOcrRecognizerSlot.REC_WIDTH) {
                    (((it * 17) % 256) - 127.5f) / 127.5f
                }
            val recStart = System.nanoTime()
            val recOut = ocrRecognizer.recognize(recInput)
            val recMs = (System.nanoTime() - recStart) / 1_000_000
            android.util.Log.i(
                "LumaIndex",
                "ocr.rec probe ms=$recMs steps=${recOut.steps} classes=${recOut.classes}",
            )
        } finally {
            ocrDetector.stepDown(ResidencyLevel.Prepared)
            ocrRecognizer.stepDown(ResidencyLevel.Prepared)
        }
    }

    /** Nearest-rank percentile over positive per-invoke nanoseconds. */
    private fun percentile(values: LongArray, fraction: Double): Long {
        val sorted = values.filter { it > 0 }.sorted()
        if (sorted.isEmpty()) return 0
        val rank = kotlin.math.ceil(fraction * sorted.size).toInt() - 1
        return sorted[rank.coerceIn(0, sorted.size - 1)]
    }

    /** `text`/`vision` extra for the engine-shape override; null when absent or unknown. */
    private fun resolveBackendExtra(intent: Intent, key: String): ResolvedBackend? {
        val raw = intent.getStringExtra(key) ?: return null
        val value = ResolvedBackend.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        if (value == null) android.util.Log.w("LumaBackend", "engine override: unknown $key=$raw")
        return value
    }

    /**
     * `dtype` extra (`float32`/`float16`/`int8`/`int16`/`default`); null keeps the model default.
     */
    private fun resolveDtypeExtra(intent: Intent): ActivationDataType? {
        val raw = intent.getStringExtra("dtype") ?: return null
        if (raw.equals("default", ignoreCase = true) || raw.isBlank()) return null
        val value =
            ActivationDataType.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        if (value == null) android.util.Log.w("LumaBackend", "engine override: unknown dtype=$raw")
        return value
    }

    // ---------------------------------------------------------------- space migration (debug)

    /**
     * Move the corpus into [target] (`gpu`/`cpu`). Persists `Rebuilding` + target **before** the
     * index header is re-tagged or a row is invalidated; every later batch is stamped with the
     * target space and old rows stay tagged as rollback insurance.
     *
     * Refuses when the requested backend is not actually producible (a "migration" that silently
     * ran on CPU would only relabel the corpus).
     */
    private suspend fun startSpaceMigration(target: String) {
        ready.await()
        val current = spaceGate.record() ?: return
        if (current.state == SpaceState.Rebuilding) {
            android.util.Log.w(
                "LumaSpace",
                "migration already running id=${current.migrationId} target=${current.target?.marker()}",
            )
            return
        }
        val semantic = ModelCatalog.Semantic
        val file = if (packs.isVerified(semantic)) packs.fileFor(semantic) else null
        embeddingBackends.invalidate()
        val plan = embeddingBackends.resolve(file)
        val space = plan.spaceFor(EmbeddingRole.Index, vision = true, semanticIndex.dims)
        if (!space.backend.equals(target, ignoreCase = true)) {
            android.util.Log.w(
                "LumaSpace",
                "migration refused: requested=$target produced=${space.backend} (${plan.reason})",
            )
            return
        }
        if (space == current.active) {
            android.util.Log.i("LumaSpace", "already active ${space.marker()}")
            return
        }
        val id = "$target-${System.currentTimeMillis()}"
        val record = spaceGate.beginMigration(space, id, totalBatches = 0)
        android.util.Log.i("LumaSpace", "migration begin id=$id target=${space.marker()}")
        // Only after the record is durable: bind the target's OWN index directory. The active
        // corpus keeps its files, its header and every row.
        semanticIndex.bind(record.active, record.writeSpace)
        runtime.rebuildDag()
        // The node key changed, so the corpus needs root rows under the new key. The target's own
        // index directory is empty here, so the probe answers false and every asset seeds — that is
        // what makes a migration correct. A resumed target seeds only the tail it does not hold.
        val seeded =
            ledger.reseedRoots(
                runtime.dag,
                setOf(app.luma.core.model.IndexSpace.Visual),
                hasResult = ::reseedResultPresent,
            )
        val backfilled = ledger.seedMissingDependents(runtime.dag, ::spaceVersionOf)
        runtime.notifyWorkQueued()
        android.util.Log.i(
            "LumaSpace",
            "migration seeded=$seeded backfilled=$backfilled (lexical search keeps working)",
        )
    }

    /** Publication boundary: one atomic record write replaces the active space with the target. */
    private suspend fun publishSpace() {
        ready.await()
        val before = spaceGate.record() ?: return
        if (before.state != SpaceState.Rebuilding) {
            android.util.Log.w("LumaSpace", "publish refused: state=${before.state}")
            return
        }
        val after = spaceGate.complete() ?: return
        // The target directory becomes the active one; the old space's files stay as rollback
        // insurance until the explicit drop.
        semanticIndex.bind(after.active, after.writeSpace)
        runtime.rebuildDag()
        val seeded = ledger.seedMissingDependents(runtime.dag, ::spaceVersionOf)
        runtime.notifyWorkQueued()
        android.util.Log.i(
            "LumaSpace",
            "published id=${before.migrationId} active=${after.active.marker()} " +
                "batches=${after.completedBatches} reseeded=$seeded",
        )
    }

    /** Abandon the target; the old space becomes searchable again (its rows were never dropped). */
    private suspend fun undoSpace() {
        ready.await()
        val before = spaceGate.record() ?: return
        val after = spaceGate.cancel() ?: return
        semanticIndex.bind(after.active, after.writeSpace)
        runtime.rebuildDag()
        // Re-seed the restored key: every row that the migration re-keyed is written back to the
        // old identity, so no queued target row can ever be produced (or committed) in the old
        // space. A result the restored space still holds is adopted, not re-embedded; a queued
        // target row has no committed result to adopt and is re-run in the restored space.
        ledger.reseedRoots(
            runtime.dag,
            setOf(app.luma.core.model.IndexSpace.Visual),
            hasResult = ::reseedResultPresent,
        )
        ledger.seedMissingDependents(runtime.dag, ::spaceVersionOf)
        runtime.notifyWorkQueued()
        android.util.Log.i(
            "LumaSpace",
            "migration undone id=${before.migrationId} active=${after.active.marker()}",
        )
    }

    /**
     * The backend that paused the stream is producible again: resume the same migration. Called
     * from [refreshModels] (a pack/model change re-probes the backend) and never from an invoke
     * failure, so a fallback cannot silently un-pause itself.
     */
    private suspend fun maybeResumeSpace() {
        val record = spaceGate.record() ?: return
        if (record.state != SpaceState.Paused) return
        val semantic = ModelCatalog.Semantic
        val file = if (packs.isVerified(semantic)) packs.fileFor(semantic) else null
        val plan = embeddingBackends.resolve(file)
        val canProduce =
            plan.spaceFor(EmbeddingRole.Index, vision = true, semanticIndex.dims).backend
        val wanted = record.target?.backend ?: record.active.backend
        if (!canProduce.equals(wanted, ignoreCase = true)) {
            android.util.Log.i("LumaSpace", "still paused: produces=$canProduce wanted=$wanted")
            return
        }
        val resumed = spaceGate.resume() ?: return
        android.util.Log.i(
            "LumaSpace",
            "resumed state=${resumed.state} write=${resumed.writeSpace.marker()}",
        )
        semanticIndex.bind(resumed.active, resumed.writeSpace)
        runtime.rebuildDag()
        // Resume the same target: adopt what its directory already holds, seed only the tail.
        ledger.reseedRoots(
            runtime.dag,
            setOf(app.luma.core.model.IndexSpace.Visual),
            hasResult = ::reseedResultPresent,
        )
        ledger.seedMissingDependents(runtime.dag, ::spaceVersionOf)
        runtime.notifyWorkQueued()
    }

    /**
     * Debug-only, one-time recovery for the launch-reset damage. The broadcast is explicit; this
     * never runs as part of normal indexing. It takes the bulk window, requires the active and
     * write spaces to agree, pauses bulk and waits out the batch already in flight (the count is
     * lease-aware: only a claim with a live lease is in flight), and delegates the row-by-row proof
     * to [VectorCertification], which first settles expired claims a dead process left behind.
     */
    private suspend fun certifyVectors() {
        ready.await()
        val record = spaceGate.record()
        if (record == null) {
            android.util.Log.w("LumaIndex", "certify refused reason=no-space")
            return
        }
        if (record.writeSpace != record.active) {
            android.util.Log.w(
                "LumaIndex",
                "certify refused reason=space active=${record.active.marker()} " +
                    "write=${record.writeSpace.marker()}",
            )
            return
        }
        val bound = semanticIndex.space()
        if (bound != null && bound != record.active) {
            android.util.Log.w(
                "LumaIndex",
                "certify refused reason=index active=${record.active.marker()} " +
                    "header=${bound.marker()}",
            )
            return
        }
        val wasPaused = runtime.state.value.bulkPhase == BulkPhase.Paused
        runtime.setBulkPaused(true)
        try {
            // setBulkPaused runs on the conductor before it returns, so no new claim can start
            // past this point. Confirm the published phase (the state flow is the honest read of
            // the governor) rather than trusting the call alone.
            val window =
                withTimeoutOrNull(CERTIFY_WINDOW_MILLIS) {
                    while (runtime.state.value.bulkPhase != BulkPhase.Paused) delay(50)
                    true
                } ?: false
            if (!window) {
                android.util.Log.w(
                    "LumaIndex",
                    "certify refused reason=busy phase=${runtime.state.value.bulkPhase} " +
                        "running=${ledger.runningImageCount()}",
                )
                return
            }
            // A batch claimed before the pause is still appending and flushing vectors. Let it
            // finish so vectorsBefore/After and the queued delta cannot move under the counts; a
            // claim that will not settle is exactly the in-flight case this guard must refuse.
            // The count is lease-aware — an expired lease is reclaimable work the certify pass
            // settles below, never a live writer — and the startup release has already returned
            // a dead process's claims to Queued, so only this process's batch can be counted.
            val quiesced =
                withTimeoutOrNull(CERTIFY_WINDOW_MILLIS) {
                    while (ledger.runningImageCount() > 0) delay(50)
                    true
                } ?: false
            if (!quiesced) {
                android.util.Log.w(
                    "LumaIndex",
                    "certify refused reason=inflight running=${ledger.runningImageCount()}",
                )
                return
            }
            VectorCertification(
                    ledger,
                    object : ActiveVectorLookup {
                        override val liveAssets: Int
                            get() = semanticIndex.activeLiveAssets

                        override fun seqOf(assetId: Long): Long? =
                            semanticIndex.activeSeqOf(assetId)

                        override fun vectorAt(row: Long): FloatArray? =
                            semanticIndex.activeVectorAt(row)
                    },
                    awaitWindow = { true },
                    log = { android.util.Log.i("LumaIndex", it) },
                )
                .run(nodeKey = imageNodeKey())
        } finally {
            runtime.setBulkPaused(wasPaused)
        }
    }

    private fun logSpaceState() {
        val record = spaceGate.record()
        android.util.Log.i(
            "LumaSpace",
            "state=${record?.state} active=${record?.active?.marker()} " +
                "target=${record?.target?.marker()} " +
                "batches=${record?.completedBatches}/${record?.totalBatches} " +
                "indexHeader=${semanticIndex.space()?.marker()} rows=${semanticIndex.size} " +
                "writeHeader=${semanticIndex.writeSpace()?.marker()} " +
                "writeRows=${semanticIndex.writeSize} " +
                "store=${spaceGate.writeSpace()?.let(VectorSpaceStore::id)}",
        )
    }

    /** Debug-only: print the governor's admission state so a refusal is attributable on device. */
    private suspend fun logGovernorState(why: String) {
        val state = runCatching { runtime.governorState() }.getOrElse { "error=${it.message}" }
        android.util.Log.i("LumaIndex", "governor state ($why) $state")
    }

    companion object {
        @Volatile private var instance: MlHost? = null

        private const val ACTION_DEBUG_BAKEOFF = "app.luma.debug.EMBED_BAKEOFF"
        private const val ACTION_DEBUG_RAW_TEXT = "app.luma.debug.EMBED_RAW_TEXT"
        private const val ACTION_DEBUG_RAW_IMAGES = "app.luma.debug.EMBED_RAW_IMAGES"
        private const val ACTION_DEBUG_BACKEND = "app.luma.debug.SET_EMBEDDING_BACKEND"
        private const val ACTION_DEBUG_FACE_PRIORITY = "app.luma.debug.FACE_PRIORITY"
        private const val ACTION_DEBUG_FACE_GEOMETRY = "app.luma.debug.SET_FACE_GEOMETRY"
        private const val ACTION_DEBUG_DUMP_FACE_STAGES = "app.luma.debug.DUMP_FACE_STAGES"
        private const val ACTION_DEBUG_OCR_PROBE = "app.luma.debug.OCR_PROBE"

        /** `app.luma.debug.CPU_STAGES` with `boolean enabled`: CPU stage trace on/off. */
        private const val ACTION_DEBUG_CPU_STAGES = "app.luma.debug.CPU_STAGES"

        private const val ACTION_DEBUG_OVERRUN = "app.luma.debug.FRAME_OVERRUN"
        private const val ACTION_DEBUG_GOVERNOR = "app.luma.debug.GOVERNOR_STATE"
        private const val ACTION_SPACE_MIGRATE = "app.luma.debug.SPACE_MIGRATE"
        private const val ACTION_SPACE_COMPLETE = "app.luma.debug.SPACE_COMPLETE"
        private const val ACTION_SPACE_UNDO = "app.luma.debug.SPACE_UNDO"
        private const val ACTION_SPACE_STATE = "app.luma.debug.SPACE_STATE"

        /**
         * `app.luma.debug.EMBEDDING_ENGINE_CONFIG` with `text`/`vision` (`cpu`/`gpu`/`npu`) and
         * `dtype` (`default`/`float32`/`float16`) extras, or `reset=true`: debug engine shape.
         */
        private const val ACTION_DEBUG_ENGINE_CONFIG = "app.luma.debug.EMBEDDING_ENGINE_CONFIG"

        /**
         * `app.luma.debug.VISION_BUDGET`: log the container's declared vision budget/signatures.
         */
        private const val ACTION_DEBUG_VISION_BUDGET = "app.luma.debug.VISION_BUDGET"

        /** `app.luma.debug.CERTIFY_VECTORS`: one-time recovery for the launch-reset damage. */
        private const val ACTION_DEBUG_CERTIFY_VECTORS = "app.luma.debug.CERTIFY_VECTORS"

        /** How often automatic space adoption re-checks the charge/thermal gates. */
        private const val AUTO_ADOPT_POLL_MILLIS = 60_000L

        /** How long the debug certification waits for the bulk pause to reach the conductor. */
        private const val CERTIFY_WINDOW_MILLIS = 15_000L

        private const val OBJECT_PAGE = 32
        private const val MAX_OBJECT_BOXES = 300
        private const val FACE_PAGE = 32

        fun get(context: Context): MlHost =
            instance
                ?: synchronized(this) {
                    instance
                        ?: MlHost(context.applicationContext).also {
                            instance = it
                            it.start()
                        }
                }
    }
}

/** `firstIndexDone` persisted in the hosting process's own prefs file. */
internal class SharedPrefsRuntimePrefs(context: Context) : RuntimePrefs {
    private val prefs = context.getSharedPreferences("luma_ml_runtime", Context.MODE_PRIVATE)

    override var firstIndexDone: Boolean
        get() = prefs.getBoolean(KEY_FIRST, false)
        set(value) {
            prefs.edit().putBoolean(KEY_FIRST, value).apply()
        }

    override var bulkPaused: Boolean
        get() = prefs.getBoolean("bulk_paused", false)
        set(value) {
            check(prefs.edit().putBoolean("bulk_paused", value).commit()) {
                "Cannot persist indexing pause"
            }
        }

    override var indexPolicy: app.luma.core.ml.api.IndexPolicy
        get() =
            app.luma.core.ml.api.IndexPolicy(
                batteryThresholdPercent = prefs.getInt("battery_floor", 50),
                onlyWhileCharging = prefs.getBoolean("charging_only", false),
                speculationEnabled = prefs.getBoolean("anticipate", false),
                understandingEnabled = prefs.getBoolean("understanding", false),
                facesEnabled = prefs.getBoolean("faces", false),
                backgroundEnabled = prefs.getBoolean("keep_going_away", true),
            )
        set(value) {
            // Called on runtime control dispatcher: persist before acknowledging a consent change.
            check(
                prefs
                    .edit()
                    .putInt("battery_floor", value.batteryThresholdPercent)
                    .putBoolean("charging_only", value.onlyWhileCharging)
                    .putBoolean("anticipate", value.speculationEnabled)
                    .putBoolean("understanding", value.understandingEnabled)
                    .putBoolean("faces", value.facesEnabled)
                    .putBoolean("keep_going_away", value.backgroundEnabled)
                    .commit()
            ) {
                "Cannot persist ML consent"
            }
        }

    private companion object {
        const val KEY_FIRST = "first_index_done"
    }
}

/**
 * Backend preference lives beside the runtime consent flags. Read lazily from
 * [EmbeddingBackendResolver] on an IO/lane thread, never during construction. Auto selects a
 * compatible accelerator; the slot checks initial text/image parity and falls back to portable CPU.
 */
/** Detector fitting preference: the shipped stretch path unless a debug run chose letterbox. */
private fun readFaceGeometry(context: Context): FaceDetectorGeometry {
    val raw =
        context
            .getSharedPreferences("luma_ml_runtime", Context.MODE_PRIVATE)
            .getString("face_geometry", null)
    return FaceDetectorGeometry.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        ?: FaceDetectorGeometry.Stretch
}

private fun readEmbeddingBackendPreference(
    context: Context,
    qualifications: EmbeddingQualificationStore,
): EmbeddingBackend {
    val prefs = context.getSharedPreferences("luma_ml_runtime", Context.MODE_PRIVATE)
    val raw = prefs.getString("embedding_backend", null)
    // CPU is the default until a persisted qualification exists for this exact artifact,
    // runtime and Build.FINGERPRINT. An unset preference is not evidence that GPU/NPU passed
    // the bake-off; see docs/research/acceleration-status-2026-11-14.md.
    if (raw == null) {
        return if (qualifications.hasCurrentPass()) EmbeddingBackend.Auto else EmbeddingBackend.Cpu
    }
    return EmbeddingBackend.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        ?: EmbeddingBackend.Cpu
}

/**
 * SharedPreferences-backed qualification records. Keys include the device fingerprint, runtime,
 * verified model identity, backend and modality, so an OS/runtime/model change invalidates them.
 */
internal class SharedPrefsEmbeddingQualification(
    private val prefs: SharedPreferences,
    private val fingerprint: String = Build.FINGERPRINT ?: "unknown",
) : EmbeddingQualificationStore {
    private fun key(model: File, backend: ResolvedBackend, vision: Boolean) =
        "embedding_qualified|$fingerprint|$LITERTLM_RUNTIME_VERSION|" +
            "${embeddingModelIdentity(model)}|${backend.name}|${if (vision) "vision" else "text"}"

    override fun isQualified(model: File, backend: ResolvedBackend, vision: Boolean): Boolean =
        parse(prefs.getString(key(model, backend, vision), null))

    override fun recordPass(
        model: File,
        backend: ResolvedBackend,
        vision: Boolean,
        fullCosine: Double,
        storedCosine: Double,
    ) {
        if (!fullCosine.isFinite() || !storedCosine.isFinite()) return
        if (fullCosine < QUALIFICATION_MIN_COSINE || storedCosine < QUALIFICATION_MIN_COSINE) {
            recordFailure(model, backend, vision)
            return
        }
        prefs
            .edit()
            .putString(key(model, backend, vision), "full=$fullCosine,stored=$storedCosine")
            .apply()
    }

    override fun recordFailure(model: File, backend: ResolvedBackend, vision: Boolean) {
        prefs.edit().remove(key(model, backend, vision)).apply()
    }

    override fun hasCurrentPass(): Boolean {
        val prefix = "embedding_qualified|$fingerprint|$LITERTLM_RUNTIME_VERSION|"
        return prefs.all.any { (key, value) ->
            key.startsWith(prefix) && parse(value as? String)
        }
    }

    private fun parse(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val full =
            value
                .split(',')
                .firstOrNull { it.startsWith("full=") }
                ?.substringAfter('=')
                ?.toDoubleOrNull() ?: return false
        val stored =
            value
                .split(',')
                .firstOrNull { it.startsWith("stored=") }
                ?.substringAfter('=')
                ?.toDoubleOrNull() ?: return false
        return full >= QUALIFICATION_MIN_COSINE && stored >= QUALIFICATION_MIN_COSINE
    }
}
