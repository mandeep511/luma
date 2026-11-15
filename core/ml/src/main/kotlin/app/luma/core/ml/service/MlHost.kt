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
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.ledger.MlDatabase
import app.luma.core.ml.ledger.OcrResultStore
import app.luma.core.ml.ledger.RoomWorkLedger
import app.luma.core.ml.models.ArcFaceEmbedder
import app.luma.core.ml.models.BiRefNetMatte
import app.luma.core.ml.models.DeviceProfile
import app.luma.core.ml.models.EdgeTamSegmenter
import app.luma.core.ml.models.EmbeddingBackend
import app.luma.core.ml.models.EmbeddingBackendResolver
import app.luma.core.ml.models.EmbeddingGemmaSlot
import app.luma.core.ml.models.EmbeddingQualificationStore
import app.luma.core.ml.models.LITERTLM_RUNTIME_VERSION
import app.luma.core.ml.models.LiteRtLmHeader
import app.luma.core.ml.models.LmModelProbe
import app.luma.core.ml.models.MagicTouchSegmenter
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.models.ModelSlot
import app.luma.core.ml.models.OcrAccelerationPolicy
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
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.MemoryBudget
import app.luma.core.ml.scheduler.MemoryReading
import app.luma.core.ml.scheduler.MlRuntime
import app.luma.core.ml.scheduler.MonoClock
import app.luma.core.ml.scheduler.NodeKeys
import app.luma.core.ml.scheduler.ResidencyManager
import app.luma.core.ml.scheduler.RuntimePrefs
import app.luma.core.ml.scheduler.UsePredictor
import app.luma.core.ml.scheduler.WallClock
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
    val semanticIndex = VectorIndex(File(dataDir, "vec/semantic-256"), dims = 256)
    val faceIndex = VectorIndex(File(dataDir, "vec/face-512"), dims = 512)
    private val blobs = BlobStore(File(dataDir, "ml-blobs"))
    private val ocrResults = OcrResultStore(db)
    val refs = RefCache { ledger.ref(it) }
    private val costs = CostModel()
    private val runtimePrefs = SharedPrefsRuntimePrefs(context)

    /**
     * Detector input fitting. The shipped path is [FaceDetectorGeometry.Stretch]; the debug hook can
     * switch to the letterbox experiment without a rebuild. Read per detection, so an A/B run does
     * not need a `:ml` restart.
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
    private val embedding = EmbeddingGemmaSlot(packs, embeddingBackends)
    private val textPack = TextPackSlot(packs)
    private val ocrDetector =
        PpOcrDetectorSlot(
            packs,
            gpu = ocrAcceleration::gpuFor,
            qualifications = embeddingQualification,
        )
    private val ocrRecognizer =
        PpOcrRecognizerSlot(
            packs,
            gpu = ocrAcceleration::gpuFor,
            qualifications = embeddingQualification,
        )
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
            faceGeometry = { faceGeometry },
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
            // WAL recovery: truncate vectors past the last committed seq (section 1.6).
            semanticIndex.recover((ledger.maxPayloadRef(AnalysisDag.EMBED_IMAGE) + 1).toInt())
            faceIndex.recover((ledger.maxPayloadRef(AnalysisDag.EMBED_FACES) + 1).toInt())
            // Crash attribution: what was in flight when a native crash killed us.
            flight.previous?.let { (fp, node) ->
                if (exits.nativeCrashLast) ledger.fail(ContentFp(fp), node, crashAttributed = true)
            }
            flight.clear()
            // A producer bump (new embedder/model version) changes dependent node keys while the
            // upstream rows stay Done, so nothing would ever re-run them. Re-queue that stale work
            // before the stream loops start and before coverage is published.
            val stale =
                ledger.requeueStaleKeys(
                    runtime.dag,
                    versionOf = { runtime.residency.descriptor(it)?.version },
                )
            if (stale > 0) {
                android.util.Log.i("LumaIndex", "producer bump requeued $stale stale rows")
            }
            runtime.start()
            monitor.start(scope) { true }
            ready.complete(Unit)
        }
    }

    /** WAL is not a publication boundary: only current completed ledger rows certify results. */
    suspend fun imageVectorPage(
        after: app.luma.core.ml.api.ImageVectorCursor
    ): app.luma.core.ml.api.ImageVectorPage? {
        ready.await()
        if (!runtimePrefs.indexPolicy.understandingEnabled) return null
        val dag = AnalysisDag.standard(setOf(AnalysisDag.EMBED_IMAGE)) { embedding.version }
        val key =
            app.luma.core.ml.scheduler.NodeKeys.key(
                dag.node(AnalysisDag.EMBED_IMAGE),
                embedding.version,
                emptyList(),
            )
        val rows =
            db.ledgerDao()
                .committedImagePage(
                    key,
                    after.sequence,
                    after.asset,
                    app.luma.core.ml.api.ImageVectorPage.MAX_RECORDS,
                )
        val records = rows.mapNotNull { row ->
            val vector = semanticIndex.vectorOf(row.assetId, row.sequence) ?: return@mapNotNull null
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
        return app.luma.core.ml.api.ImageVectorPage(
            cursor,
            app.luma.core.ml.api.ImageVectorPage.MODEL,
            records,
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
     * never guessed. Cursor sequence is 0 and pages by asset id.
     */
    suspend fun objectPage(
        after: app.luma.core.model.AnalysisCursor
    ): app.luma.core.model.ObjectPage? {
        ready.await()
        if (!runtimePrefs.indexPolicy.understandingEnabled) return null
        val key = db.ledgerDao().committedObjectNodeKey() ?: return null
        return kotlinx.coroutines.withContext(Dispatchers.IO) {
            val rows = db.ledgerDao().committedObjectPage(key, after.assetId, OBJECT_PAGE)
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
            // Residency levels are now current: rebuild the graph so a pack verified while `:ml`
            // was alive enables its nodes, then re-arm work skipped while the slot was absent.
            // Both run on the runtime's control dispatcher; a deleted pack removes its nodes and
            // stops only their loops.
            val changed = runtime.rebuildDag()
            runtime.rearmSkippedWork()
            val stale =
                ledger.requeueStaleKeys(
                    runtime.dag,
                    versionOf = { runtime.residency.descriptor(it)?.version },
                )
            if (stale > 0) {
                android.util.Log.i("LumaIndex", "producer bump requeued $stale stale rows")
            }
            // Reconcile even when the node set is unchanged: rows can be missing after a purge,
            // a partial restore or a model-version change. Backfill is bounded and idempotent.
            ledger.seedMissingDependents(
                runtime.dag,
                versionOf = { runtime.residency.descriptor(it)?.version },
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
     * - `app.luma.debug.CPU_STAGES` with a `boolean enabled` extra: turn the CPU stage trace on or
     *   off (on by default in a debug build). It prints `perf …` lines; see
     *   `docs/research/cpu-baseline-2026-11-15.md` for the parse.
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
        prefs.edit()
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
        val full = value.split(',').firstOrNull { it.startsWith("full=") }
            ?.substringAfter('=')?.toDoubleOrNull() ?: return false
        val stored = value.split(',').firstOrNull { it.startsWith("stored=") }
            ?.substringAfter('=')?.toDoubleOrNull() ?: return false
        return full >= QUALIFICATION_MIN_COSINE && stored >= QUALIFICATION_MIN_COSINE
    }
}
