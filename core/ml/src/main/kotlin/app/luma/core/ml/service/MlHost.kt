package app.luma.core.ml.service

import android.app.ActivityManager
import android.content.Context
import app.luma.core.ml.ledger.MlDatabase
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
import app.luma.core.ml.models.SlotHost
import app.luma.core.ml.models.Yolo26Detector
import app.luma.core.ml.models.YuNetFaceDetector
import app.luma.core.ml.pipeline.AndroidTaskExecutor
import app.luma.core.ml.pipeline.BlobStore
import app.luma.core.ml.pipeline.DetectFacesExecutor
import app.luma.core.ml.pipeline.DetectObjectsExecutor
import app.luma.core.ml.pipeline.EmbedFacesExecutor
import app.luma.core.ml.pipeline.EmbedImageExecutor
import app.luma.core.ml.pipeline.ImageSource
import app.luma.core.ml.pipeline.RefCache
import app.luma.core.ml.pipeline.SampledFingerprinter
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.ContentFp
import app.luma.core.ml.scheduler.CostModel
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.MemoryBudget
import app.luma.core.ml.scheduler.MemoryReading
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
    private val slots: List<ModelSlot> =
        listOf(
            embedding,
            Yolo26Detector(packs),
            YuNetFaceDetector(packs),
            ArcFaceEmbedder(packs),
            EdgeTamSegmenter(packs),
            BiRefNetMatte(packs),
            MagicTouchSegmenter(context, packs),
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
                    DetectObjectsExecutor(
                        ImageSource(context.contentResolver),
                        slotMap.getValue(app.luma.core.ml.models.SlotIds.Objects) as Yolo26Detector,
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

    /** A model pack changed on disk (downloaded, verified, deleted). */
    fun refreshModels() {
        for (s in slots) residency.refreshDisk(s.id)
        // A newly verified file may declare different backends; re-probe on the next open().
        embeddingBackends.invalidate()
        // Verified weights must re-arm work that was skipped while the slot was absent.
        scope.launch(Dispatchers.IO) { runtime.rearmSkippedWork() }
    }

    companion object {
        @Volatile private var instance: MlHost? = null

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
