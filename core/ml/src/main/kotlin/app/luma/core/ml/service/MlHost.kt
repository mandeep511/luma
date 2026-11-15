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
import app.luma.core.ml.models.EmbeddingGemmaSlot
import app.luma.core.ml.models.MagicTouchSegmenter
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.models.ModelSlot
import app.luma.core.ml.models.PpOcrDetectorSlot
import app.luma.core.ml.models.PpOcrRecognizerSlot
import app.luma.core.ml.models.RfDetrNanoDetector
import app.luma.core.ml.models.SlotHost
import app.luma.core.ml.models.SlotIds
import app.luma.core.ml.models.TextPackSlot
import app.luma.core.ml.models.YuNetFaceDetector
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
import app.luma.core.ml.scheduler.NodeKeys
import app.luma.core.ml.scheduler.MlRuntime
import app.luma.core.ml.scheduler.MonoClock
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

    // CPU is the safe default until the model header is probed on an IO thread in start(). The
    // resolver never probes on the main thread and degrades to CPU on any failure.
    private val embeddingBackends =
        EmbeddingBackendResolver(
            requested = { readEmbeddingBackendPreference(context) },
            device = DeviceProfile.current(context),
        )
    private val embedding = EmbeddingGemmaSlot(packs, embeddingBackends)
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
            runtime.start()
            monitor.start(scope) { true }
            ready.complete(Unit)
        }
    }

    /** WAL is not a publication boundary: only current completed ledger rows certify results. */
    suspend fun imageVectorPage(after: app.luma.core.ml.api.ImageVectorCursor): app.luma.core.ml.api.ImageVectorPage? {
        ready.await()
        if (!runtimePrefs.indexPolicy.understandingEnabled) return null
        val dag = AnalysisDag.standard(setOf(AnalysisDag.EMBED_IMAGE)) { embedding.version }
        val key = app.luma.core.ml.scheduler.NodeKeys.key(dag.node(AnalysisDag.EMBED_IMAGE), embedding.version, emptyList())
        val rows = db.ledgerDao().committedImagePage(key, after.sequence, after.asset, app.luma.core.ml.api.ImageVectorPage.MAX_RECORDS)
        val records = rows.mapNotNull { row ->
            val vector = semanticIndex.vectorOf(row.assetId, row.sequence) ?: return@mapNotNull null
            app.luma.core.ml.api.ImageVectorRecord(app.luma.core.ml.api.AssetId(row.assetId), row.revision, vector)
        }
        if (!runtimePrefs.indexPolicy.understandingEnabled) return null
        val cursor = rows.lastOrNull()?.let { app.luma.core.ml.api.ImageVectorCursor(it.sequence, it.assetId) } ?: after
        return app.luma.core.ml.api.ImageVectorPage(cursor, app.luma.core.ml.api.ImageVectorPage.MODEL, records)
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
                versionOf = { runtime.residency.descriptor(it)?.version },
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
     * - `app.luma.debug.SET_EMBEDDING_BACKEND` with a `backend` extra (`cpu`/`gpu`/`auto`/`npu`):
     *   write the `embedding_backend` preference that had a reader and no writer. It applies to the
     *   next engine open, so restart `:ml` to switch the live session.
     */
    private fun registerDebugHooks() {
        val flags = context.applicationInfo?.flags ?: 0
        if (flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) return
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(receiverContext: Context, intent: Intent) {
                    when (intent.action) {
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
                    }
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(ACTION_DEBUG_BAKEOFF)
                addAction(ACTION_DEBUG_BACKEND)
                addAction(ACTION_DEBUG_OVERRUN)
                addAction(ACTION_DEBUG_GOVERNOR)
            }
        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED,
        )
    }

    private fun fmt(value: Float): String = String.format(java.util.Locale.US, "%.4f", value)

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
