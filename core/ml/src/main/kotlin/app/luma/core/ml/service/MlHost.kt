package app.luma.core.ml.service

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import androidx.core.content.ContextCompat
import app.luma.core.ml.ledger.MlDatabase
import app.luma.core.ml.ledger.OcrResultStore
import app.luma.core.ml.ledger.RoomWorkLedger
import app.luma.core.ml.models.ArcFaceEmbedder
import app.luma.core.ml.models.BiRefNetMatte
import app.luma.core.ml.models.DeviceProfile
import app.luma.core.ml.models.EdgeTamSegmenter
import app.luma.core.ml.models.EmbeddingBackend
import app.luma.core.ml.models.EmbeddingBackendResolver
import app.luma.core.ml.models.EmbeddingConfigOverride
import app.luma.core.ml.models.EmbeddingGemmaSlot
import app.luma.core.ml.models.EmbeddingPrep
import app.luma.core.ml.models.EmbeddingRole
import app.luma.core.ml.models.MagicTouchSegmenter
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.models.ModelSlot
import app.luma.core.ml.models.PpOcrDetectorSlot
import app.luma.core.ml.models.PpOcrRecognizerSlot
import app.luma.core.ml.models.ResolvedBackend
import app.luma.core.ml.models.RfDetrNanoDetector
import app.luma.core.ml.models.SlotHost
import app.luma.core.ml.models.SlotIds
import app.luma.core.ml.models.TextPackSlot
import app.luma.core.ml.models.YuNetFaceDetector
import app.luma.core.ml.models.spaceFor
import app.luma.core.ml.models.spaceVersionToken
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.Modality
import app.luma.core.ml.pipeline.AndroidTaskExecutor
import app.luma.core.ml.pipeline.BlobStore
import app.luma.core.ml.pipeline.BulkOcrExecutor
import app.luma.core.ml.pipeline.CocoLabels
import app.luma.core.ml.pipeline.DetectFacesExecutor
import app.luma.core.ml.pipeline.EmbedFacesExecutor
import app.luma.core.ml.pipeline.EmbedImageExecutor
import app.luma.core.ml.pipeline.ImageSource
import app.luma.core.ml.pipeline.RefCache
import app.luma.core.ml.pipeline.RfDetrObjectsExecutor
import app.luma.core.ml.pipeline.SampledFingerprinter
import app.luma.core.ml.api.UiSignal
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.ml.scheduler.CostModel
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.MemoryBudget
import app.luma.core.ml.scheduler.MemoryReading
import app.luma.core.ml.scheduler.ModelId
import app.luma.core.ml.scheduler.NodeKeys
import app.luma.core.ml.scheduler.MlRuntime
import app.luma.core.ml.scheduler.MonoClock
import app.luma.core.ml.scheduler.ResidencyManager
import app.luma.core.ml.scheduler.RuntimePrefs
import app.luma.core.ml.scheduler.UsePredictor
import app.luma.core.ml.scheduler.WallClock
import app.luma.core.ml.space.FileSpaceJournal
import app.luma.core.ml.space.MigrationProgress
import app.luma.core.ml.space.SpaceGate
import app.luma.core.ml.space.SpaceState
import app.luma.core.ml.space.VectorSpaceStore
import app.luma.core.ml.vector.VectorIndex
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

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
    val refs = RefCache { ledger.ref(it) }
    private val costs = CostModel()
    private val runtimePrefs = SharedPrefsRuntimePrefs(context)

    // CPU is the safe default until the model header is probed on an IO thread in start(). The
    // resolver never probes on the main thread and degrades to CPU on any failure.
    private val embeddingBackends =
        EmbeddingBackendResolver(
            requested = { readEmbeddingBackendPreference(context) },
            device = DeviceProfile.current(context),
        )

    /**
     * The persisted vector-space identity. `noBackupFilesDir` is shared by every process of the app,
     * so the catalog data layer reads this same record as the publication boundary — there is no
     * second copy of "which space is live" that could disagree.
     */
    private val spaceJournal = FileSpaceJournal.under(dataDir)

    /**
     * Adopted once during construction (a ~1 KB atomic write, like the Room open next to it). The
     * adopted space is the CPU corpus this device already has, so its ~1,051 vectors stay searchable
     * instead of going dark until the first GPU drain.
     */
    private val spaceGate =
        SpaceGate(spaceJournal) { message -> android.util.Log.i("LumaSpace", message) }.also {
            it.adopt(EmbeddingPrep.adoptedCpuSpace(dims = semanticIndex.dims))
        }

    private val migration = MigrationProgress(spaceGate)

    private val embedding = EmbeddingGemmaSlot(packs, embeddingBackends)

    init {
        embedding.onAcceleratorLost = { role, cause ->
            // Only the corpus producer can invalidate the space. A query-side fallback merely makes
            // queries unproducible, and the space guard already refuses them by comparing spaces;
            // pausing indexing for it would stop a healthy drain.
            if (role == EmbeddingRole.Index) {
                spaceGate.pause()
                android.util.Log.w("LumaSpace", "index backend lost; space paused", cause)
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
    private val ocrDetector = PpOcrDetectorSlot(packs)
    private val ocrRecognizer = PpOcrRecognizerSlot(packs)
    private val slots: List<ModelSlot> =
        listOf(
            embedding,
            RfDetrNanoDetector(packs),
            YuNetFaceDetector(packs),
            ArcFaceEmbedder(packs),
            EdgeTamSegmenter(packs),
            BiRefNetMatte(packs),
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
     * plain v8 upgrade leaves the completed rows alone (the adopt-then-requeue bug would re-embed the
     * whole library on CPU at ~17 s a photo).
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
     * Bind the semantic index to the record's active and write spaces, and (re)arm a migration that
     * was interrupted. Runs off the main thread; call after [MlRuntime.start] so seeded rows have
     * loops.
     *
     * The record is the publication boundary. Each space owns its own index directory, so binding
     * can never relabel or truncate another space's corpus: the worst a crash between two writes can
     * leave is an unreferenced target directory.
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
            // Re-arm the roots under the (possibly new) key; `seed` is idempotent, so replaying a
            // resumed drain re-queues nothing that is already done.
            ledger.reseedRoots(runtime.dag, setOf(app.luma.core.model.IndexSpace.Visual))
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
            // WAL recovery: truncate vectors past the last committed seq (section 1.6). The semantic
            // index binds to the record's spaces in [resumeSpace]; the face index has no spaces.
            faceIndex.recover((ledger.maxPayloadRef(AnalysisDag.EMBED_FACES) + 1).toInt())
            // Crash attribution: what was in flight when a native crash killed us.
            flight.previous?.let { (fp, node) ->
                if (exits.nativeCrashLast) ledger.fail(ContentFp(fp), node, crashAttributed = true)
            }
            flight.clear()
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
    suspend fun imageVectorPage(after: app.luma.core.ml.api.ImageVectorCursor): app.luma.core.ml.api.ImageVectorPage? {
        ready.await()
        if (!runtimePrefs.indexPolicy.understandingEnabled) return null
        val version = spaceVersionOf(SlotIds.Semantic)
        val dag = AnalysisDag.standard(setOf(AnalysisDag.EMBED_IMAGE)) { version }
        val key =
            app.luma.core.ml.scheduler.NodeKeys.key(
                dag.node(AnalysisDag.EMBED_IMAGE),
                version,
                emptyList(),
            )
        val rows = db.ledgerDao().committedImagePage(key, after.sequence, after.asset, app.luma.core.ml.api.ImageVectorPage.MAX_RECORDS)
        val records = rows.mapNotNull { row ->
            val vector = semanticIndex.vectorOf(row.assetId, row.sequence) ?: return@mapNotNull null
            app.luma.core.ml.api.ImageVectorRecord(app.luma.core.ml.api.AssetId(row.assetId), row.revision, vector)
        }
        if (!runtimePrefs.indexPolicy.understandingEnabled) return null
        val cursor = rows.lastOrNull()?.let { app.luma.core.ml.api.ImageVectorCursor(it.sequence, it.assetId) } ?: after
        // Every page carries the store id of the space being written, so the catalog tags the rows
        // (and never merges a page from a space that is not the published one).
        val storeId =
            spaceGate.writeSpace()?.let(VectorSpaceStore::id)
                ?: app.luma.core.ml.api.ImageVectorPage.MODEL
        return app.luma.core.ml.api.ImageVectorPage(cursor, storeId, records)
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
     * One bounded page of committed object detections. Rows are joined to the current ledger
     * commit and the content-addressed `detect.obj` blob; a stale revision or missing blob is
     * dropped, never guessed. Cursor sequence is 0 and pages by asset id.
     */
    suspend fun objectPage(after: app.luma.core.model.AnalysisCursor): app.luma.core.model.ObjectPage? {
        ready.await()
        if (!runtimePrefs.indexPolicy.understandingEnabled) return null
        val key = db.ledgerDao().committedObjectNodeKey() ?: return null
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val rows = db.ledgerDao().committedObjectPage(key, after.assetId, OBJECT_PAGE)
            val records =
                rows.mapNotNull { row ->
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
                                    classId !in 0 until app.luma.core.model.AnalysisVersions
                                        .ObjectClassCount
                            )
                                return@read null
                            val prev = labels[classId]
                            labels[classId] =
                                (prev?.first ?: 0) + 1 to
                                    maxOf(prev?.second ?: 0f, score)
                        }
                        app.luma.core.model.ObjectRecord(
                            assetId = row.assetId,
                            revision = row.revision,
                            labels =
                                labels.entries
                                    .map { (id, value) ->
                                        app.luma.core.model.ObjectLabel(
                                            label =
                                                app.luma.core.ml.pipeline.CocoLabels.of(id)
                                                    .lowercase(),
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
                    app.luma.core.model.AnalysisCursor(0, it.assetId)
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
            val rows = db.ledgerDao().committedFacePage(after.assetId, FACE_PAGE)
            val records =
                rows.mapNotNull { row ->
                    val record =
                        app.luma.core.ml.pipeline.FaceResults.read(
                            blobs,
                            ContentFp(row.assetFp),
                        ) ?: return@mapNotNull null
                    if (
                        record.version !=
                            app.luma.core.model.AnalysisVersions.FacesYuNetBuffaloS
                    )
                        return@mapNotNull null
                    // Blobs are content-addressed: one record can serve several catalog ids, and
                    // the ledger row's revision is the catalog's current revision.
                    record.copy(assetId = row.assetId, revision = row.revision)
                }
            val cursor =
                rows.lastOrNull()?.let {
                    app.luma.core.model.AnalysisCursor(0, it.assetId)
                } ?: after
            app.luma.core.model.FacePage(cursor, records)
        }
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
     * Debug-only embedding bake-off. Encodes each asset once (outside the timed region), then embeds
     * the same bytes with CPU and then GPU through [EmbeddingGemmaSlot.bakeOff] — one engine at a
     * time, sequential, never two. Logs per-asset cosine and ms/photo plus a summary under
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
                        "cpuMs=${report.cpuNanos[i] / 1_000_000} " +
                        "gpuMs=${report.gpuNanos[i] / 1_000_000}",
                )
            }
            val n = report.cosine.size
            if (n > 0) {
                val mean = (sum / n).toFloat()
                android.util.Log.i(
                    "LumaIndex",
                    "bakeoff summary n=$n meanCosine=${fmt(mean)} " +
                        "minCosine=${fmt(min)} cpuMsPerPhoto=${cpuTotal / n / 1_000_000} " +
                        "gpuMsPerPhoto=${gpuTotal / n / 1_000_000} " +
                        "cpuInitMs=${report.cpuInitNanos / 1_000_000} " +
                        "gpuInitMs=${report.gpuInitNanos / 1_000_000}",
                )
                // ml-runtime.md section 4.6 gate. A fast-but-wrong delegate must stay disabled:
                // the two vector spaces may never be mixed silently under one node key.
                val pass =
                    report.cosine.all { it >= 0.995f } && mean >= 0.999f && min >= 0.99f
                android.util.Log.i(
                    "LumaIndex",
                    "bakeoff parity ${if (pass) "PASS" else "FAIL"} " +
                        "(per-asset >= 0.995, mean >= 0.999, min >= 0.99)",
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
     * - `app.luma.debug.EMBEDDING_ENGINE_CONFIG` with `text`/`vision` (`cpu`/`gpu`/`npu`) and
     *   `dtype` (`default`/`float32`/`float16`/`int8`/`int16`) extras, or `reset=true`: override the
     *   *shape* of the next engine open without a rebuild. It applies on top of role pinning, the
     *   live engine reopens on the next invoke, and the prep marker (compiled-cache key and vector
     *   space identity) gains a `#dbg-…` tag so shapes can never share a corpus. Debug only.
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
                        ACTION_DEBUG_BAKEOFF -> {
                            val ids = intent.getLongArrayExtra("ids") ?: LongArray(0)
                            android.util.Log.i("LumaIndex", "bakeoff request assets=${ids.size}")
                            debugBakeOff(ids)
                        }
                        ACTION_DEBUG_OVERRUN -> {
                            // Prove a governor lane ban on a real device: three frame overruns
                            // inside the 10 s suspect window blame the bulk quanta they overlap.
                            val count = intent.getIntExtra("count", 4).coerceIn(1, 10)
                            scope.launch(Dispatchers.Default) {
                                repeat(count) {
                                    val now = System.nanoTime()
                                    runtime.signal(
                                        UiSignal.FrameOverrun(now - 2_000_000_000L, now)
                                    )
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
                                    if (packs.isVerified(semantic)) packs.fileFor(semantic) else null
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
                                val threads =
                                    intent.getIntExtra("threads", 0).takeIf { it > 0 }
                                val st =
                                    EmbeddingConfigOverride.set(text, vision, dtype, threads)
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
                        ACTION_SPACE_MIGRATE -> {
                            val target = intent.getStringExtra("target") ?: "gpu"
                            scope.launch(Dispatchers.IO) {
                                runCatching { startSpaceMigration(target) }
                                    .onFailure {
                                        android.util.Log.e("LumaSpace", "migrate failed", it)
                                    }
                            }
                        }
                        ACTION_SPACE_COMPLETE -> scope.launch(Dispatchers.IO) {
                            runCatching { publishSpace() }
                                .onFailure { android.util.Log.e("LumaSpace", "publish failed", it) }
                        }
                        ACTION_SPACE_UNDO -> scope.launch(Dispatchers.IO) {
                            runCatching { undoSpace() }
                                .onFailure { android.util.Log.e("LumaSpace", "undo failed", it) }
                        }
                        ACTION_SPACE_STATE -> scope.launch(Dispatchers.IO) {
                            runCatching { logSpaceState() }
                        }
                    }
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(ACTION_DEBUG_BAKEOFF)
                addAction(ACTION_DEBUG_BACKEND)
                addAction(ACTION_DEBUG_OVERRUN)
                addAction(ACTION_DEBUG_GOVERNOR)
                addAction(ACTION_DEBUG_CPU_STAGES)
                addAction(ACTION_DEBUG_ENGINE_CONFIG)
                addAction(ACTION_DEBUG_VISION_BUDGET)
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

    /** `text`/`vision` extra for the engine-shape override; null when absent or unknown. */
    private fun resolveBackendExtra(intent: Intent, key: String): ResolvedBackend? {
        val raw = intent.getStringExtra(key) ?: return null
        val value = ResolvedBackend.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        if (value == null) android.util.Log.w("LumaBackend", "engine override: unknown $key=$raw")
        return value
    }

    /** `dtype` extra (`float32`/`float16`/`int8`/`int16`/`default`); null keeps the model default. */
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
     * index header is re-tagged or a row is invalidated; every later batch is stamped with the target
     * space and old rows stay tagged as rollback insurance.
     *
     * Refuses when the requested backend is not actually producible (a "migration" that silently ran
     * on CPU would only relabel the corpus).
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
        // The node key changed, so the whole corpus needs root rows under the new key. The ledger
        // does that itself, in asset order, in bounded pages: the drain is resumable even if no
        // app-issued plan arrives.
        val seeded = ledger.reseedRoots(runtime.dag, setOf(app.luma.core.model.IndexSpace.Visual))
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
        // space. `seed` is idempotent for rows already done under that key.
        ledger.reseedRoots(runtime.dag, setOf(app.luma.core.model.IndexSpace.Visual))
        ledger.seedMissingDependents(runtime.dag, ::spaceVersionOf)
        runtime.notifyWorkQueued()
        android.util.Log.i(
            "LumaSpace",
            "migration undone id=${before.migrationId} active=${after.active.marker()}",
        )
    }

    /**
     * The backend that paused the stream is producible again: resume the same migration. Called from
     * [refreshModels] (a pack/model change re-probes the backend) and never from an invoke failure,
     * so a fallback cannot silently un-pause itself.
     */
    private suspend fun maybeResumeSpace() {
        val record = spaceGate.record() ?: return
        if (record.state != SpaceState.Paused) return
        val semantic = ModelCatalog.Semantic
        val file = if (packs.isVerified(semantic)) packs.fileFor(semantic) else null
        val plan = embeddingBackends.resolve(file)
        val canProduce = plan.spaceFor(EmbeddingRole.Index, vision = true, semanticIndex.dims).backend
        val wanted = record.target?.backend ?: record.active.backend
        if (!canProduce.equals(wanted, ignoreCase = true)) {
            android.util.Log.i("LumaSpace", "still paused: produces=$canProduce wanted=$wanted")
            return
        }
        val resumed = spaceGate.resume() ?: return
        android.util.Log.i("LumaSpace", "resumed state=${resumed.state} write=${resumed.writeSpace.marker()}")
        semanticIndex.bind(resumed.active, resumed.writeSpace)
        runtime.rebuildDag()
        ledger.reseedRoots(runtime.dag, setOf(app.luma.core.model.IndexSpace.Visual))
        ledger.seedMissingDependents(runtime.dag, ::spaceVersionOf)
        runtime.notifyWorkQueued()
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
        private const val ACTION_DEBUG_BACKEND = "app.luma.debug.SET_EMBEDDING_BACKEND"
        private const val ACTION_DEBUG_OVERRUN = "app.luma.debug.FRAME_OVERRUN"
        private const val ACTION_DEBUG_GOVERNOR = "app.luma.debug.GOVERNOR_STATE"
        private const val ACTION_SPACE_MIGRATE = "app.luma.debug.SPACE_MIGRATE"
        private const val ACTION_SPACE_COMPLETE = "app.luma.debug.SPACE_COMPLETE"
        private const val ACTION_SPACE_UNDO = "app.luma.debug.SPACE_UNDO"
        private const val ACTION_SPACE_STATE = "app.luma.debug.SPACE_STATE"

        /** `app.luma.debug.CPU_STAGES` with `boolean enabled`: CPU stage trace on/off. */
        private const val ACTION_DEBUG_CPU_STAGES = "app.luma.debug.CPU_STAGES"

        /**
         * `app.luma.debug.EMBEDDING_ENGINE_CONFIG` with `text`/`vision` (`cpu`/`gpu`/`npu`) and
         * `dtype` (`default`/`float32`/`float16`) extras, or `reset=true`: debug engine shape.
         */
        private const val ACTION_DEBUG_ENGINE_CONFIG = "app.luma.debug.EMBEDDING_ENGINE_CONFIG"

        /** `app.luma.debug.VISION_BUDGET`: log the container's declared vision budget/signatures. */
        private const val ACTION_DEBUG_VISION_BUDGET = "app.luma.debug.VISION_BUDGET"

        /** How often automatic space adoption re-checks the charge/thermal gates. */
        private const val AUTO_ADOPT_POLL_MILLIS = 60_000L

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

    override var indexPolicy: app.luma.core.ml.api.IndexPolicy
        get() =
            app.luma.core.ml.api.IndexPolicy(
                batteryThresholdPercent = prefs.getInt("battery_floor", 50),
                onlyWhileCharging = prefs.getBoolean("charging_only", false),
                speculationEnabled = prefs.getBoolean("anticipate", false),
                understandingEnabled = prefs.getBoolean("understanding", false),
                facesEnabled = prefs.getBoolean("faces", false),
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
 * Backend preference lives beside the runtime consent flags. Read lazily from [EmbeddingBackendResolver]
 * on an IO/lane thread, never during construction. Default is CPU: on this Pixel 11 Pro the pinned
 * model declares GPU text support, but a real image batch made no progress on GPU. Auto stays
 * opt-in for a bounded experiment until that path is validated.
 */
private fun readEmbeddingBackendPreference(context: Context): EmbeddingBackend {
    val raw =
        context
            .getSharedPreferences("luma_ml_runtime", Context.MODE_PRIVATE)
            .getString("embedding_backend", null)
            ?: return EmbeddingBackend.Cpu
    return EmbeddingBackend.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
        ?: EmbeddingBackend.Cpu
}
