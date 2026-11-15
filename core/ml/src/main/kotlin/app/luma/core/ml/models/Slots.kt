package app.luma.core.ml.models

import android.graphics.Bitmap
import android.os.Build
import app.luma.core.ml.models.backend.LiteRtRunner
import app.luma.core.ml.models.backend.OnnxRunner
import app.luma.core.ml.models.backend.Tensor
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.ModelId
import com.google.ai.edge.litertlm.ActivationDataType
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.components.containers.NormalizedKeypoint
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.interactivesegmenterlegacy.InteractiveSegmenterLegacy as InteractiveSegmenter
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

private const val MB = 1024L * 1024L
private const val MS = 1_000_000L

/** Stable slot ids (ml-runtime.md preamble). */
object SlotIds {
    val Semantic = ModelId("embedder.semantic")
    val Objects = ModelId("detector.object")
    val Faces = ModelId("detector.face")
    val FaceEmbed = ModelId("embedder.face")
    val SegEncoder = ModelId("segmenter.encoder")
    val SegDecoder = ModelId("segmenter.decoder")
    val SegLowEnd = ModelId("segmenter.lowend")
    val Matte = ModelId("subject.matte")

    /**
     * Text-pack admission slot. `AnalysisDag.OCR_LATIN` declares the model id `ocr.latin`, and the
     * runtime enables a node only when its declared model is on disk, so the whole pack is
     * represented under that id. It owns no engine and costs no RAM; the two slots below are the
     * leases that actually load the graphs.
     */
    val OcrPack = ModelId("ocr.latin")

    /** PP-OCRv6 Small text detection graph (square 640). */
    val OcrDet = ModelId("ocr.detector")

    /** PP-OCRv6 Small CTC recognition graph (48 x 320) plus its vocabulary file. */
    val OcrRec = ModelId("ocr.recognizer")
}

/**
 * EmbeddingGemma 2 text+vision 440M via LiteRT-LM (388 MB; publisher memory 427 MB GPU backend, 694
 * MB CPU backend). Engine init can take seconds: it is a Load quantum, admitted only where the
 * mode's cap allows it (C0 always; bulk in background windows).
 *
 * LiteRT-LM takes separate text and vision backends. Vision follows the vision *encoder* section:
 * the pinned container declares that 5.2 MB graph CPU+GPU (`prefer_activation_type=fp16`) and pins
 * only the 11.8 KB adapter to CPU, which the runtime applies per section. So image embedding may
 * run on the GPU while the adapter stays on the CPU.
 *
 * Every accelerated invoke is bounded by a watchdog (20 s for the first image invoke, which
 * includes vision-graph and shader setup, 10 s afterwards). A late invoke records
 * [EmbeddingBackendResolver.noteFallback] and the session continues on CPU; the engine is never
 * closed while a native invoke is still in flight and two engines never exist at once.
 */
class EmbeddingGemmaSlot
internal constructor(
    packs: ModelPackManager,
    private val backends: EmbeddingBackendResolver,
    private val engines: EmbeddingEngineFactory = RealEmbeddingEngines,
    private val acceleratorArtifact: PackFile? = ModelCatalog.SemanticAccelerator,
    /**
     * The portable weights. Injectable so a JVM test can verify a kilobyte-sized fixture instead of
     * allocating the shipped 388 MB artifact (which costs real disk because `setLength` allocates).
     */
    portableArtifact: PackFile = ModelCatalog.Semantic,
) :
    FileSlot(
        SlotIds.Semantic,
        "embeddinggemma-2-tv-440m@e301f74d",
        listOf(portableArtifact),
        packs,
        // Load quanta stay on the big-core lane: the mixed CPU/GPU engine can still spend most of
        // its time in CPU vision, and GPU-lane admission would delay background loading.
        Lane.CpuBig,
        // Conservative: text acceleration saves memory, but a mixed or CPU engine can hold the
        // full 694 MB class. Budgeting the worst case keeps residency admission safe.
        hotBytes = 700 * MB,
        loadNanos = 4_000 * MS,
    ),
    EmbeddingModel {
    private val lock = Any()
    @Volatile private var engine: EmbeddingEngineHandle? = null
    private val modelPacks = packs
    private var activeFile: File? = null
    @Volatile private var textQualified = false
    @Volatile private var visionQualified = false
    override val imageCalibrationPending: Boolean
        get() = !visionQualified && backends.plan.vision != ResolvedBackend.Cpu
    /** A failed accelerator stays rejected across residency churn for the same user request. */
    private var portableOnlyForRequest: EmbeddingBackend? = null
    private var needsPortableRecovery = false

    /**
     * The role the next open must use. Index opens `vision=<accel>, text=Cpu` (vision only, ~0.88
     * GiB); Query opens `text=<accel>, vision=Cpu` (text only). Set by whoever is about to acquire
     * the slot, so the residency-driven [open] never has to guess.
     */
    @Volatile private var role: EmbeddingRole = EmbeddingRole.Index

    /** One engine, one mutex, query priority at item boundaries. */
    private val priority = EmbeddingPriority()

    /**
     * The shape the live engine was opened with; null while closed. Two roles that resolve to the
     * same shape (which is the production configuration) share one engine instead of parking it.
     */
    @Volatile private var openShape: EngineShape? = null

    /** The role the live engine was opened with; null while closed. */
    @Volatile private var openRole: EmbeddingRole? = null

    /**
     * Backend the *active* corpus was produced with (from the space journal). A query vector is only
     * rankable inside the space that produced it, so the query role's text encoder follows the
     * active space: `cpu` while the CPU corpus is still active, `gpu` only after a GPU space is
     * published. Without this, a rebuild into a GPU space would tag CPU-produced query vectors with
     * a GPU identity, or refuse every query for the length of the drain.
     */
    @Volatile
    internal var querySpaceBackend: (() -> ResolvedBackend?)? = null
        set(value) {
            field = value
            // One publication point: the executor computes the promised query space from the same
            // provider, so "what we promise" and "what we produce" cannot disagree.
            QuerySpaceBackend.current = value
        }

    /** Role pinning + debug override + the active-space rule for queries. */
    private fun planFor(roleToOpen: EmbeddingRole): BackendPlan {
        val pinned = backends.resolve(file()).effectiveFor(roleToOpen)
        if (roleToOpen != EmbeddingRole.Query) return pinned
        val active = querySpaceBackend?.invoke() ?: return pinned
        if (active == pinned.text) return pinned
        return pinned.copy(
            text = active,
            reason = pinned.reason + "; query follows active space text=${active.name.lowercase()}",
        )
    }

    /**
     * The backend a batch was supposed to use went away (invoke watchdog, init failure, fallback).
     * The host persists `Paused` so the space is never continued on another backend.
     */
    @Volatile internal var onAcceleratorLost: ((EmbeddingRole, Throwable) -> Unit)? = null

    /** An accelerated invoke that outlived its watchdog; its engine must stay open until it ends. */
    private var abandoned: Future<FloatArray>? = null

    /** A step-down arrived while an abandoned invoke still owned the engine. */
    private var releasePending = false

    /** The debug bake-off owns the engine and the residency lifecycle must not close it. */
    private var bakeOffActive = false

    /** A timed-out bake-off invoke still owns its native engine; only a process restart clears it. */
    private var bakeOffHung = false

    /** The first image invoke also pays vision-graph and shader setup. */
    private var firstVisionInvoke = true

    /** The first text invoke on a fresh engine, when the debug override put text on an accelerator. */
    private var firstTextInvoke = true

    /** Engine-shape generation the live engine was opened with (debug override staleness check). */
    private var openGeneration = -1

    /**
     * A reopen failed after the old engine was closed (CPU fallback, watchdog recovery). The next
     * compute must retry that reopen instead of failing with `not prepared`, which would brick the
     * lease for the whole session.
     */
    private var needsRecovery = false

    private var invokeLane: ExecutorService? = null

    /** The plan the live engine was opened with (for diagnostics/tests). */
    internal val activePlan: BackendPlan
        get() = backends.plan

    /** The role the live engine was opened with (null while closed); diagnostics/tests. */
    internal val activeRole: EmbeddingRole?
        get() = openRole

    override fun open() {
        synchronized(lock) {
            check(!bakeOffActive) { "embedding bake-off in progress" }
            check(!bakeOffHung) { "bake-off left a native engine in flight; restart :ml" }
            check(abandoned?.isDone != false) { "accelerator invoke still in flight" }
            abandoned = null
            closeEngine()
            releasePending = false
            needsRecovery = false
            needsPortableRecovery = false
            var plan = planFor(role)
            if (portableOnlyForRequest == plan.requested) {
                backends.noteFallback(
                    IllegalStateException("accelerator rejected earlier in this process")
                )
                plan = planFor(role)
            } else {
                portableOnlyForRequest = null
            }
            var modelFile = file()
            acceleratorArtifact
                ?.takeIf { portableOnlyForRequest == null && modelPacks.isVerified(it) }
                ?.let { artifact ->
                    val candidate = modelPacks.fileFor(artifact)
                    val candidatePlan = backends.resolve(candidate)
                    if (
                        candidatePlan.supportsSelectedBackends &&
                            candidatePlan.text == ResolvedBackend.Npu &&
                            candidatePlan.vision == ResolvedBackend.Npu &&
                            plan.text != ResolvedBackend.Cpu &&
                            plan.vision != ResolvedBackend.Cpu
                    ) {
                        modelFile = candidate
                        plan = candidatePlan.effectiveFor(role)
                    }
                }
            activeFile = modelFile
            textQualified = false
            visionQualified = false
            android.util.Log.i(
                "LumaIndex",
                "EmbeddingGemma.open role=$role text=${plan.text} vision=${plan.vision} " +
                    "model=${modelFile.name} " +
                    "dtype=${EmbeddingConfigOverride.activationDataType()?.name ?: "default"} " +
                    "prep=${EmbeddingPrep.marker()} (${plan.reason})",
            )
            engine =
                runCatching { openEngine(plan, modelFile) }
                    .getOrElse { error ->
                        if (error is OutOfMemoryError) throw error
                        if (plan.isCpuOnly) throw error
                        android.util.Log.w(
                            "LumaBackend",
                            "embedding init failed on ${plan.text}/${plan.vision}; retrying CPU once",
                            error,
                        )
                        notePortableFallback(error)
                        backends.noteFallback(error)
                        onAcceleratorLost?.invoke(role, error)
                        activeFile = file()
                        openEngine(planFor(role), file())
                    }.also {
                        openRole = role
                        openGeneration = EmbeddingConfigOverride.state().generation
                    }
            firstVisionInvoke = true
            firstTextInvoke = true
        }
    }

    private fun openEngine(
        plan: BackendPlan,
        modelFile: File = activeFile ?: file(),
        fp32: Boolean = false,
    ): EmbeddingEngineHandle {
        // Compiled-artifact cache: LiteRT-LM reuses prepared kernels/weights across loads. The key
        // must follow the verified model hash (portable and SoC-targeted files never share a
        // program), the prep marker (a token-budget change invalidates the compiled signature), the
        // dtype tag (FP16 must never serve an FP32 request), the runtime and the backend pair.
        val modelHash =
            runCatching { File(modelFile.parentFile, modelFile.name + ".ok").readText().trim() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: "${modelFile.length()}-${modelFile.lastModified()}"
        val cached =
            "$modelHash/${EmbeddingPrep.marker()}" +
                (if (plan.text != ResolvedBackend.Cpu || plan.vision != ResolvedBackend.Cpu) "-f32"
                else "")
        val cacheDir =
            File(
                file().parentFile,
                "lm-cache/$cached/$LITERTLM_RUNTIME_VERSION-" +
                    "${(Build.FINGERPRINT ?: "unknown").hashCode().toUInt().toString(16)}-" +
                    "${plan.text}-${plan.vision}",
            )
        val cacheReady = cacheDir.isDirectory || cacheDir.mkdirs()
        val config =
            EmbeddingEngineConfig(
                modelPath = modelFile.absolutePath,
                backend = backends.lmBackend(plan.text),
                visionBackend = backends.lmBackend(plan.vision),
                // A cache directory that cannot be created must not make the engine fail; omit it
                // and pay one cold load instead.
                cacheDir = cacheDir.absolutePath.takeIf { cacheReady },
                maxInputLength = EmbeddingPrep.MAX_INPUT_LENGTH,
                visionTokensPerImage = EmbeddingPrep.VISION_TOKENS_PER_IMAGE,
                // FLOAT32 on every accelerated engine. EmbeddingGemma 2's model card is explicit:
                // "Run inference in bfloat16 or float32. Do not use float16. EmbeddingGemma 2's
                // activation range exceeds the dynamic range of float16. In float16 the model
                // returns NaN or silently degraded embeddings rather than raising an error."
                // `null` resolves to FLOAT16 on GPU (LiteRT-LM 0.19.1, embedding_engine_settings.cc),
                // so keeping null was a silent corpus-poisoning bug: fp16 recall@5 against the CPU
                // space measured 0.950 vs 0.975 at fp32. The Kotlin API has no bfloat16, so FLOAT32
                // is the only correct accelerated dtype. A pure-CPU engine keeps the model default
                // (the dtype only selects GPU activation buffers).
                activationDataType =
                    if (fp32) ActivationDataType.FLOAT32
                    else
                        EmbeddingConfigOverride.activationDataType()
                            ?: if (
                                plan.text != ResolvedBackend.Cpu ||
                                    plan.vision != ResolvedBackend.Cpu
                            )
                                ActivationDataType.FLOAT32
                            else null,
            )
        val e = engines.create(config)
        try {
            e.initialize()
        } catch (t: Throwable) {
            runCatching { e.close() }
            throw t
        }
        // One engine is open: record the shape it was built for (a later debug-override change
        // makes this stale and forces a reopen) and re-arm the first-invoke allowances.
        openShape = plan.shape
        openGeneration = EmbeddingConfigOverride.state().generation
        firstVisionInvoke = true
        firstTextInvoke = true
        return e
    }

    private fun closeEngine() {
        runCatching { engine?.close() }
        engine = null
        openRole = null
        openShape = null
    }

    override fun release() {
        synchronized(lock) {
            needsPortableRecovery = false
            if (bakeOffActive) {
                releasePending = true
                return
            }
            if (abandoned?.isDone == false) {
                // Closing an engine with a native invoke in flight can kill the process; the next
                // compute() closes it once that call has returned.
                releasePending = true
                return
            }
            abandoned = null
            releasePending = false
            closeEngine()
        }
    }

    override fun warmUp() {
        android.util.Log.i("LumaIndex", "EmbeddingGemma.warmUp begin")
        // warmUp() carries the same CPU fallback as inference; a CPU failure is a genuine model
        // failure and propagates to the runtime's per-batch failure handling. It runs on the bulk
        // side of the mutex on purpose: a residency warm-up must never fail because a query won
        // the engine for 200 ms (that would turn a healthy climb into a "not prepared" checkpoint).
        priority.bulk {
            computeLocked(InputData.Text(QUERY_PREFIX + " warm up"), EmbeddingRole.Query, false)
        }
        android.util.Log.i("LumaIndex", "EmbeddingGemma.warmUp done")
    }

    /**
     * Declare the role the caller is about to use. Cheap and idempotent; the actual park+reopen
     * happens in [open] or on the next invoke, so this never closes an engine by itself.
     */
    override fun requestRole(role: EmbeddingRole) {
        this.role = role
    }

    /** A query is waiting: the bulk item loop yields the engine at its next item boundary. */
    override fun queryWaiting(): Boolean = priority.preemptRequested

    override fun embedText(text: String, role: EmbeddingRole): FloatArray =
        compute(InputData.Text(text), role, vision = false)

    override fun embedImage(encoded: ByteArray, role: EmbeddingRole): FloatArray =
        compute(InputData.Image(encoded), role, vision = true)

    /**
     * The one way in. A query announces itself, takes the engine at a fair turn and is served
     * inside a bounded wait; the corpus producer runs one item under the same mutex. No role
     * switch, no second engine, no engine closed under a query.
     */
    private fun compute(input: InputData, request: EmbeddingRole, vision: Boolean): FloatArray =
        if (request == EmbeddingRole.Query) computeQuery(input, request, vision)
        else priority.bulk { computeLocked(input, request, vision) }

    /**
     * A query must never hold the result surface hostage: if an indexing invoke does not finish
     * inside [QUERY_ENGINE_WAIT_MILLIS], this gives up and the caller answers from whatever is
     * already embedded. The invoke itself is never cancelled (closing an engine with a native call
     * in flight can kill the process), so the wait bound is what makes the guarantee real.
     */
    private fun computeQuery(
        input: InputData,
        request: EmbeddingRole,
        vision: Boolean,
    ): FloatArray {
        val openedNow = engine == null
        val started = System.nanoTime()
        val value =
            priority.query(QUERY_ENGINE_WAIT_MILLIS) {
                if (engine == null) {
                    // The residency is opening the engine (or a fallback is reopening it) on
                    // another thread: wait for that open instead of starting a competing one.
                    android.util.Log.i(
                        "LumaIndex",
                        "EmbeddingGemma.query waits for the engine open (no second engine)",
                    )
                }
                computeLocked(input, request, vision)
            }
            ?: throw EmbeddingQueryBusy(
                "engine held by indexing for more than ${QUERY_ENGINE_WAIT_MILLIS}ms"
            )
        val total = (System.nanoTime() - started) / 1_000_000
        val waited = priority.lastQueryWaitNanos / 1_000_000
        if (priority.lastQueryPreemptedIndexing) {
            android.util.Log.i(
                "LumaIndex",
                "EmbeddingGemma.query preempted indexing: waitedMs=$waited " +
                    "encodeMs=${total - waited} totalMs=$total shape=$openShape role=Query " +
                    "openedNow=$openedNow",
            )
        }
        return value
    }

    private fun computeLocked(
        input: InputData,
        request: EmbeddingRole,
        vision: Boolean,
    ): FloatArray = synchronized(lock) {
        computeStructural(input, request, vision)
    }

    /** The invoke itself; [lock] is already held. */
    private fun computeStructural(
        input: InputData,
        request: EmbeddingRole,
        vision: Boolean,
    ): FloatArray {
        if (bakeOffActive) {
            // The debug bake-off owns the model. Wait a little, then let the executor release the
            // batch (no attempt is burned, and the 50 ms claim/release loop cannot disturb the
            // measurement). This is a debug-only path.
            Thread.sleep(BAKEOFF_WAIT_MILLIS)
            throw EmbeddingInvokeTimeout("debug bake-off in progress")
        }
        if (needsPortableRecovery) {
            // Reference initialization or accelerator restoration may run out of memory after
            // the old handle was released. Keep the lease usable instead of checkpointing forever.
            activeFile = file()
            engine = openEngine(backends.plan)
            needsPortableRecovery = false
        }
        // A debug engine-shape change (backend/dtype broadcast) must reopen before the next invoke:
        // otherwise the measurement would keep the old shape while claiming the new one.
        if (engine != null && openGeneration != EmbeddingConfigOverride.state().generation) {
            if (abandoned?.isDone != false) {
                abandoned = null
                closeEngine()
                android.util.Log.i(
                    "LumaIndex",
                    "EmbeddingGemma.debug shape -> text=${planFor(request).text} " +
                        "vision=${planFor(request).vision} " +
                        "dtype=${EmbeddingConfigOverride.activationDataType()?.name ?: "default"}",
                )
                engine = openEngine(planFor(request)).also { openRole = request }
                openGeneration = EmbeddingConfigOverride.state().generation
                firstVisionInvoke = true
                firstTextInvoke = true
            }
        }
        recoverIfSettled(request)
        if (needsRecovery) {
            // A previous reopen failed after the old engine was closed. Retry that reopen on the
            // next item rather than surfacing `not prepared` forever.
            needsRecovery = true
            closeEngine()
            engine = openEngine(planFor(request)).also { openRole = request }
            needsRecovery = false
            firstVisionInvoke = true
        }
        ensureShape(request)
        // Modality, not role: whichever stage produced this vector decides the watchdog and the
        // fallback attribution, and it must be the live engine's stage (not a freshly resolved
        // plan that a runtime fallback may have moved on from).
        val live = checkNotNull(engine) { "not prepared" }
        val backend = openShape?.let { if (vision) it.vision else it.text }
            ?: if (vision) backends.plan.vision else backends.plan.text
        if (backend == ResolvedBackend.Cpu) {
            // The safe path keeps its old shape: no thread hop and no watchdog.
            return live.computeEmbedding(input).also(::requireValidEmbedding)
        }
        try {
            val vector = invokeWatched(live, input, request, vision)
            if (backends.plan.isCpuOnly) return vector.also(::requireValidEmbedding)
            return qualify(input, vector, vision)
        } catch (t: EmbeddingInvokeTimeout) {
            // The native call may still own the engine: no close, no retry here. The executor
            // releases the batch and the next compute() recovers once the call has returned.
            throw t
        } catch (t: Throwable) {
            if (t is OutOfMemoryError) {
                closeEngine()
                notePortableFallback(t)
                needsPortableRecovery = true
                throw t
            }
            val what = if (vision) "vision" else "text"
            android.util.Log.w(
                "LumaBackend",
                "embedding $what invoke failed on $backend; restarting on CPU",
                t,
            )
            return fallbackToCpu(t, input, request)
        }
    }

    /**
     * Reopen only when the **shape** changed, never merely because the role did.
     *
     * In the production configuration (`text=Gpu vision=Gpu`) both roles resolve to one shape, so a
     * query encodes on the engine the corpus producer already has open: no park, no reopen, no
     * seconds of lost search. A genuine shape change (a CPU corpus whose query must be produced on
     * CPU, or a debug override) still reopens, serialised by [lock] with no invoke in flight and
     * never with two engines alive.
     */
    private fun ensureShape(request: EmbeddingRole) {
        role = request
        if (engine == null) return
        val plan = planFor(request)
        val stale = openGeneration != EmbeddingConfigOverride.state().generation
        if (!stale && openShape == plan.shape) {
            // Same engine: record the role that used it last (diagnostics) and keep going.
            openRole = request
            return
        }
        check(abandoned?.isDone != false) { "accelerator invoke still in flight" }
        abandoned = null
        val from = openShape
        closeEngine()
        android.util.Log.i(
            "LumaIndex",
            "EmbeddingGemma.engine reopen role=$request: $from => ${plan.shape}" +
                (if (stale) " (debug shape change)" else " (shape change)"),
        )
        engine =
            try {
                openEngine(plan).also { openRole = request }
            } catch (t: Throwable) {
                if (t is OutOfMemoryError) throw t
                // A failed reopen is infrastructure, not a bad asset: mark recovery so the
                // next item retries the open, and report it in the shape the executors checkpoint on.
                needsRecovery = true
                throw IllegalStateException("not prepared: reopen failed", t)
            }
    }

    /** Close the accelerator engine, record the fallback and retry this input on CPU. */
    private fun fallbackToCpu(
        cause: Throwable,
        input: InputData,
        request: EmbeddingRole,
    ): FloatArray {
        closeEngine()
        notePortableFallback(cause)
        // The space a batch was promised in just became unproducible. The host persists `Paused`
        // (and the append guard rejects the CPU vector) instead of continuing the corpus on CPU.
        onAcceleratorLost?.invoke(request, cause)
        needsPortableRecovery = true
        engine = openEngine(planFor(request), file())
        needsPortableRecovery = false
        firstVisionInvoke = true
        return checkNotNull(engine) { "not prepared" }
            .computeEmbedding(input)
            .also(::requireValidEmbedding)
    }

    /** Compare each modality once per residency session, with only one native engine alive. */
    private fun qualify(input: InputData, accelerated: FloatArray, vision: Boolean): FloatArray {
        if (if (vision) visionQualified else textQualified) {
            requireValidEmbedding(accelerated)
            return accelerated
        }
        val acceleratedPlan = backends.plan
        val acceleratedFile = activeFile
        val acceleratedBackend = if (vision) acceleratedPlan.vision else acceleratedPlan.text
        val qualificationStart = System.nanoTime()
        closeEngine()
        activeFile = file()
        val cpuPlan = acceleratedPlan.copy(text = ResolvedBackend.Cpu, vision = ResolvedBackend.Cpu)
        engine = openEngine(cpuPlan)
        val reference =
            checkNotNull(engine).computeEmbedding(listOf(input)).also(::requireValidEmbedding)
        val cosine = embeddingCosine(accelerated, reference)
        // The catalog/search index uses leading 256 dimensions. A matching tail can conceal
        // arbitrarily wrong stored coordinates, so full-width parity alone is insufficient.
        val storedCosine = embeddingCosine(accelerated, reference, minOf(256, reference.size))
        if (cosine < MIN_ACCELERATOR_COSINE || storedCosine < MIN_ACCELERATOR_COSINE) {
            backends.recordQualificationFailure(acceleratedFile, acceleratedBackend, vision)
            notePortableFallback(
                IllegalStateException(
                    "embedding parity failed full=$cosine stored=$storedCosine vision=$vision"
                )
            )
            android.util.Log.w(
                "LumaBackend",
                "accelerator parity rejected; portable CPU stays active",
            )
            return reference
        }
        closeEngine()
        activeFile = acceleratedFile
        engine = openEngine(acceleratedPlan)
        backends.recordQualification(
            acceleratedFile,
            acceleratedBackend,
            vision,
            cosine,
            storedCosine,
        )
        if (vision) visionQualified = true else textQualified = true
        firstVisionInvoke = true
        android.util.Log.i(
            "LumaBackend",
            "accelerator parity passed vision=$vision full=$cosine stored=$storedCosine coldQualificationMs=${(System.nanoTime() - qualificationStart) / MS}",
        )
        return accelerated
    }

    private fun notePortableFallback(cause: Throwable) {
        portableOnlyForRequest = backends.plan.requested
        backends.noteFallback(cause)
        activeFile = file()
    }

    private fun requireValidEmbedding(vector: FloatArray) {
        check(vector.isNotEmpty() && vector.all { it.isFinite() } && vector.any { it != 0f }) {
            "invalid embedding (empty, non-finite or zero)"
        }
    }

    private fun embeddingCosine(a: FloatArray, b: FloatArray, dims: Int = b.size): Double {
        if (a.size != b.size || a.isEmpty()) return -1.0
        var dot = 0.0
        var aa = 0.0
        var bb = 0.0
        for (i in 0 until dims) {
            if (!a[i].isFinite() || !b[i].isFinite()) return -1.0
            dot += a[i].toDouble() * b[i]
            aa += a[i].toDouble() * a[i]
            bb += b[i].toDouble() * b[i]
        }
        return if (aa > 0.0 && bb > 0.0) dot / kotlin.math.sqrt(aa * bb) else -1.0
    }

    /**
     * A previous accelerated invoke timed out. Wait a bounded moment for it (so a burst does not
     * fail every item), then either recover to CPU or fail fast: a hang is never a silent stall.
     */
    private fun recoverIfSettled(request: EmbeddingRole) {
        val pending = abandoned ?: return
        if (!pending.isDone) {
            runCatching { pending.get(RECOVERY_WAIT_MILLIS, TimeUnit.MILLISECONDS) }
        }
        if (!pending.isDone) {
            throw EmbeddingInvokeTimeout(
                "accelerator invoke still running after its watchdog; waiting for CPU fallback"
            )
        }
        abandoned = null
        // Safe now: the native call has returned, so the engine can be closed.
        closeEngine()
        if (!releasePending) {
            activeFile = file()
            needsRecovery = true
            engine = openEngine(planFor(request), file()).also { openRole = request }
            needsRecovery = false
            firstVisionInvoke = true
        }
        releasePending = false
    }

    private fun invokeWatched(
        current: EmbeddingEngineHandle,
        input: InputData,
        request: EmbeddingRole,
        vision: Boolean,
    ): FloatArray {
        // The first invoke of each modality on a fresh engine pays graph/shader setup. A debug
        // engine shape (text on the GPU, or FP32) can compile for longer than the production 10 s
        // warm budget, and a watchdog fallback there would silently measure the CPU path instead.
        val firstOfModality =
            if (vision) firstVisionInvoke
            else firstTextInvoke && EmbeddingConfigOverride.isSet
        val timeout =
            if (firstOfModality) {
                if (EmbeddingConfigOverride.isSet) DEBUG_FIRST_INVOKE_MILLIS
                else FIRST_VISION_INVOKE_MILLIS
            } else {
                WARM_INVOKE_MILLIS
            }
        val lane =
            invokeLane
                ?: Executors.newSingleThreadExecutor { runnable ->
                        Thread(runnable, "luma-ml-embed-watch").apply { isDaemon = true }
                    }
                    .also { invokeLane = it }
        val task = lane.submit(Callable { current.computeEmbedding(input) })
        val value =
            try {
                task.get(timeout, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                // Give a slow-but-finishing invoke a short grace so a normal result is not thrown
                // away; only a real hang is abandoned.
                val late = runCatching {
                    task.get(INVOKE_GRACE_MILLIS, TimeUnit.MILLISECONDS)
                }
                    .getOrNull()
                if (late == null && !task.isDone) {
                    abandoned = task
                    val cause = EmbeddingInvokeTimeout("accelerator invoke exceeded $timeout ms")
                    android.util.Log.w("LumaBackend", "embedding invoke watchdog: ${cause.message}")
                    notePortableFallback(cause)
                    onAcceleratorLost?.invoke(request, cause)
                    throw cause
                }
                // It returned inside the grace: the engine is safe to close and retry on CPU.
                return fallbackToCpu(
                    EmbeddingInvokeTimeout("accelerator invoke exceeded $timeout ms (late)"),
                    input,
                    request,
                )
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IllegalStateException("embedding invoke interrupted", e)
            }
        if (vision) firstVisionInvoke = false else firstTextInvoke = false
        return value
    }

    // --- debug bake-off -------------------------------------------------------------------

    /** One engine's run in the bake-off; [hung] means its handle must stay open. */
    private class BakeOffPhase(
        val vectors: List<app.luma.core.ml.api.Vector>,
        val nanos: LongArray,
        val initNanos: Long,
        val hung: Boolean,
        val error: String?,
        val full: List<FloatArray> = emptyList(),
        val repeatVectors: List<app.luma.core.ml.api.Vector> = emptyList(),
    )

    /**
     * Per-asset cosine plus both engines' timings. Arrays are indexed by the caller's asset list.
     */
    internal class BakeOffReport(
        val cosine: FloatArray,
        val cpuNanos: LongArray,
        val gpuNanos: LongArray,
        val cpuInitNanos: Long,
        val gpuInitNanos: Long,
        val error: String? = null,
        /** Full-width cosine of the untruncated vectors; the index only stores the 256-D prefix. */
        val fullCosine: FloatArray = FloatArray(0),
        /** Same GPU engine, same input, second run: nondeterminism shows up here. */
        val repeatCosine: FloatArray = FloatArray(0),
    )

    /**
     * Debug-only bake-off: the same encoded images through a CPU engine and then a GPU engine,
     * sequentially, one engine at a time (never two EmbeddingGemma engines). Closes the live engine
     * first and restores it afterwards unless a GPU invoke hung. Never touches the vector index,
     * the backend plan or the model version: it only measures.
     */
    internal fun bakeOff(images: List<ByteArray>, dims: Int): BakeOffReport {
        if (images.isEmpty()) {
            return BakeOffReport(FloatArray(0), LongArray(0), LongArray(0), 0, 0, "no assets")
        }
        var wasOpen = false
        synchronized(lock) {
            if (bakeOffActive) {
                return BakeOffReport(
                    FloatArray(0),
                    LongArray(0),
                    LongArray(0),
                    0,
                    0,
                    "already running",
                )
            }
            if (abandoned?.isDone == false) {
                return BakeOffReport(
                    FloatArray(0),
                    LongArray(0),
                    LongArray(0),
                    0,
                    0,
                    "previous accelerator invoke still in flight",
                )
            }
            bakeOffActive = true
            abandoned = null
            releasePending = false
            wasOpen = engine != null
            closeEngine()
        }
        var hung = false
        try {
            val cpu =
                bakeOffPhase(
                    BackendPlan(
                        EmbeddingBackend.Cpu,
                        ResolvedBackend.Cpu,
                        ResolvedBackend.Cpu,
                        "bake-off cpu",
                    ),
                    images,
                    dims,
                )
            if (cpu.error != null || cpu.hung) {
                hung = cpu.hung
                return BakeOffReport(
                    FloatArray(0),
                    cpu.nanos,
                    LongArray(0),
                    cpu.initNanos,
                    0,
                    cpu.error,
                )
            }
            val gpu =
                bakeOffPhase(
                    BackendPlan(
                        EmbeddingBackend.Gpu,
                        ResolvedBackend.Cpu,
                        ResolvedBackend.Gpu,
                        "bake-off gpu vision",
                    ),
                    images,
                    dims,
                    fp32 = true,
                    repeat = true,
                )
            if (gpu.error != null || gpu.hung) {
                hung = gpu.hung
                return BakeOffReport(
                    FloatArray(0),
                    cpu.nanos,
                    gpu.nanos,
                    cpu.initNanos,
                    gpu.initNanos,
                    gpu.error,
                )
            }
            val n = minOf(cpu.vectors.size, gpu.vectors.size)
            val cosine =
                FloatArray(n) { i ->
                    val a = cpu.vectors[i]
                    val b = gpu.vectors[i]
                    if (a.dims == 0 || b.dims == 0) 0f else a.dot(b)
                }
            val fullCosine =
                FloatArray(n) { i ->
                    val a = cpu.full.getOrNull(i)
                    val b = gpu.full.getOrNull(i)
                    if (a == null || b == null) -1f else embeddingCosine(a, b).toFloat()
                }
            val repeatCosine =
                FloatArray(n) { i ->
                    val a = gpu.vectors.getOrNull(i)
                    val b = gpu.repeatVectors.getOrNull(i)
                    if (a == null || b == null || a.dims == 0 || b.dims == 0) -1f
                    else a.dot(b)
                }
            return BakeOffReport(
                cosine,
                cpu.nanos,
                gpu.nanos,
                cpu.initNanos,
                gpu.initNanos,
                fullCosine = fullCosine,
                repeatCosine = repeatCosine,
            )
        } finally {
            synchronized(lock) {
                if (hung) bakeOffHung = true
                bakeOffActive = false
                // Only restore an engine the residency lifecycle believed was open; opening one
                // it never asked for would leak past the next stepDown (FileSlot tracks `opened`).
                if (!hung && !releasePending && wasOpen) {
                    engine = runCatching { openEngine(planFor(role)) }.getOrNull()
                    openRole = if (engine != null) role else null
                    firstVisionInvoke = true
                }
                releasePending = false
            }
        }
    }

    private fun bakeOffPhase(
        plan: BackendPlan,
        images: List<ByteArray>,
        dims: Int,
        fp32: Boolean = false,
        repeat: Boolean = false,
    ): BakeOffPhase {
        val started = System.nanoTime()
        val handle =
            try {
                openEngine(plan, file(), fp32 = fp32)
            } catch (t: Throwable) {
                android.util.Log.w("LumaBackend", "bake-off ${plan.vision} open failed", t)
                return BakeOffPhase(
                    emptyList(),
                    LongArray(images.size),
                    0,
                    false,
                    "open failed: ${t.javaClass.simpleName}",
                )
            }
        val init = System.nanoTime() - started
        val worker = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "luma-ml-bakeoff").apply { isDaemon = true }
        }
        val vectors = ArrayList<app.luma.core.ml.api.Vector>(images.size)
        val fullVectors = ArrayList<FloatArray>(images.size)
        val repeatVectors = ArrayList<app.luma.core.ml.api.Vector>(images.size)
        val nanos = LongArray(images.size)
        var hung = false
        try {
            // Weight preparation and (on GPU) shader compilation land in the first invokes. Time
            // them separately so a cold cache is not reported as inference cost.
            if (images.isNotEmpty()) {
                repeat(BAKEOFF_WARMUP_PASSES) { pass ->
                    val warm =
                        worker.submit(
                            Callable { handle.computeEmbedding(InputData.Image(images[0])) }
                        )
                    try {
                        warm.get(BAKEOFF_WARMUP_MILLIS, TimeUnit.MILLISECONDS)
                    } catch (e: TimeoutException) {
                        hung = true
                        android.util.Log.w(
                            "LumaBackend",
                            "bake-off ${plan.vision} warm-up $pass exceeded $BAKEOFF_WARMUP_MILLIS ms",
                        )
                        return BakeOffPhase(
                            vectors,
                            nanos,
                            init,
                            true,
                            "warm-up timeout",
                        )
                    } catch (e: ExecutionException) {
                        val cause = e.cause ?: e
                        android.util.Log.w(
                            "LumaBackend",
                            "bake-off ${plan.vision} warm-up $pass failed",
                            cause,
                        )
                        return BakeOffPhase(
                            vectors,
                            nanos,
                            init,
                            false,
                            "warm-up failed: ${cause.javaClass.simpleName}",
                        )
                    }
                }
                android.util.Log.i(
                    "LumaIndex",
                    "bakeoff ${plan.vision} openMs=${init / 1_000_000} warmed=$BAKEOFF_WARMUP_PASSES",
                )
            }
            images.forEachIndexed { i, bytes ->
                val t0 = System.nanoTime()
                val task =
                    worker.submit(Callable { handle.computeEmbedding(InputData.Image(bytes)) })
                val raw =
                    try {
                        task.get(BAKEOFF_INVOKE_MILLIS, TimeUnit.MILLISECONDS)
                    } catch (e: TimeoutException) {
                        // A hang is a failed measurement. Leave the engine alone: the native call
                        // still owns it, so the caller must restart :ml before measuring again.
                        hung = true
                        android.util.Log.w(
                            "LumaBackend",
                            "bake-off ${plan.vision} asset $i exceeded $BAKEOFF_INVOKE_MILLIS ms",
                        )
                        return BakeOffPhase(
                            vectors,
                            nanos,
                            init,
                            true,
                            "invoke timeout at asset $i",
                        )
                    } catch (e: ExecutionException) {
                        val cause = e.cause ?: e
                        android.util.Log.w(
                            "LumaBackend",
                            "bake-off ${plan.vision} asset $i failed",
                            cause,
                        )
                        return BakeOffPhase(
                            vectors,
                            nanos,
                            init,
                            false,
                            "invoke failed at asset $i: ${cause.javaClass.simpleName}",
                        )
                    }
                nanos[i] = System.nanoTime() - t0
                fullVectors += raw.copyOf()
                vectors += app.luma.core.ml.api.Vector.truncateNormalized(raw, dims)
                if (repeat) {
                    val again =
                        try {
                            worker
                                .submit(
                                    Callable {
                                        handle.computeEmbedding(listOf(InputData.Image(bytes)))
                                    }
                                )
                                .get(BAKEOFF_INVOKE_MILLIS, TimeUnit.MILLISECONDS)
                        } catch (e: TimeoutException) {
                            hung = true
                            return BakeOffPhase(
                                vectors,
                                nanos,
                                init,
                                true,
                                "repeat timeout at asset $i",
                            )
                        } catch (e: ExecutionException) {
                            val cause = e.cause ?: e
                            return BakeOffPhase(
                                vectors,
                                nanos,
                                init,
                                false,
                                "repeat failed at asset $i: ${cause.javaClass.simpleName}",
                            )
                        }
                    repeatVectors +=
                        app.luma.core.ml.api.Vector.truncateNormalized(again, dims)
                }
            }
        } finally {
            // Never interrupt a native invoke: shutdown() lets a running call finish.
            worker.shutdown()
            if (!hung) runCatching { handle.close() }
        }
        return BakeOffPhase(vectors, nanos, init, false, null, fullVectors, repeatVectors)
    }

    companion object {
        private const val MIN_ACCELERATOR_COSINE = 0.995

        /**
         * Task prefixes from the model card (`google/embeddinggemma-2`, "Task Instruction
         * Prefixes"). Retrieval is asymmetric: a query uses the query instruction and corpus items
         * use the document instruction; images are passed with no prefix at all.
         *
         * The previous query text was `task: search query | text: …`, which is not a documented
         * instruction. On the owner's library the corrected prefix widened the text-space
         * separation (query/query cosine for "black tshirt" vs "blue tshirt" fell 0.888 -> 0.835;
         * "dog" vs "sunset" 0.790 -> 0.728).
         */
        const val QUERY_PREFIX = "task: search result | query: "

        /**
         * Document-side instruction, exactly as the model card specifies: `title: {title} | text:
         * {content}`, with `title: none` when there is no title. Only the `texty` gate uses it
         * today; **images are passed with no prefix at all** (the card applies prefixes to text
         * only). The threshold was calibrated against the old, wrong string
         * (`task: search result | text:`, which is the query task with `query:` misspelled as
         * `text:`), so it needs a re-measured gate before it is trusted again.
         */
        const val DOCUMENT_PREFIX = "title: none | text: "

        /** First image invoke includes vision-graph and shader setup. */
        private const val FIRST_VISION_INVOKE_MILLIS = 20_000L

        /**
         * First invoke of a modality under the debug engine-shape override: a GPU text graph or an
         * FP32 rebuild can compile well past the production warm budget, and a watchdog fallback
         * there would report the CPU path as the measured configuration.
         */
        private const val DEBUG_FIRST_INVOKE_MILLIS = 120_000L

        /** After the first image invoke (and for text). */
        private const val WARM_INVOKE_MILLIS = 10_000L

        /** Extra time for a slow-but-finishing invoke before it is abandoned. */
        private const val INVOKE_GRACE_MILLIS = 2_000L

        /** How long a later item waits for an abandoned invoke before failing fast. */
        private const val RECOVERY_WAIT_MILLIS = 3_000L

        /**
         * How long a query waits for the engine before answering with what is already embedded.
         * One in-flight vision invoke (~0.85 s measured on the Pixel 9 GPU path) + the encode
         * (~0.19 s) fits; anything longer is contention the result surface must not wait for.
         */
        internal const val QUERY_ENGINE_WAIT_MILLIS = 1_500L

        /** Bake-off per-invoke ceiling: a hang is a failed measurement, not a retry. */
        private const val BAKEOFF_INVOKE_MILLIS = 60_000L

        /** Untimed warm-up passes (weight prep + shader compile) before measurement. */
        private const val BAKEOFF_WARMUP_PASSES = 2

        /** A cold first invoke may compile for minutes; that is setup, not inference. */
        private const val BAKEOFF_WARMUP_MILLIS = 180_000L

        /** How long a batch waits while the debug bake-off owns the model before retrying. */
        private const val BAKEOFF_WAIT_MILLIS = 5_000L
    }
}

/**
 * YuNet 2023mar (ONNX, 232 KB): CPU is plenty. Input `input` [1,3,640,640] BGR 0..255.
 *
 * The `-lm` suffix is a producer bump for a decoder fix, not new weights: the previous decoder
 * reordered YuNet's five landmarks into a mirror correspondence with the ArcFace template, which
 * corrupted every crop (see [Geometry.decodeYuNet]). Re-detecting rewrites the stored landmark
 * blobs; that in turn re-seeds `face.embed` with the new upstream digest.
 */
class YuNetFaceDetector(packs: ModelPackManager) :
    FileSlot(
        SlotIds.Faces,
        "yunet@2023mar-lm",
        listOf(ModelCatalog.FaceDetector),
        packs,
        Lane.CpuLittle,
        8 * MB,
        20 * MS,
    ),
    FaceDetector {
    override val inputSize: Int = 640
    @Volatile private var runner: OnnxRunner? = null

    override fun open() {
        runner = OnnxRunner(file().absolutePath, threads = 1)
    }

    override fun release() {
        runner?.close()
        runner = null
    }

    override fun detect(bgr: FloatArray): List<RawFace> {
        val r = checkNotNull(runner) { "not prepared" }
        val out =
            r.run(
                mapOf(
                    r.inputNames[0] to
                        Tensor(bgr, longArrayOf(1, 3, inputSize.toLong(), inputSize.toLong()))
                )
            )
        return Geometry.decodeYuNet(out.mapValues { it.value.data }, inputSize)
    }
}

/**
 * ArcFace (InsightFace buffalo_l, iResNet-50 @ WebFace600K): `[1,3,112,112]` RGB `-1..1` -> 512-D.
 *
 * The graph is 43.6 M parameters (~174 MB fp32); `hotBytes` budgets the weights plus ONNX Runtime's
 * XNNPACK-packing copy and arenas, measured on a Pixel 9. R50 is ~6.3 GFLOPs per face, so it runs
 * on the big-core lane with four intra-op threads: the old MobileFaceNet slot was fine on
 * `CpuLittle` with two. Re-embedding is background bulk work; it is never on a gesture path.
 */
class ArcFaceEmbedder(packs: ModelPackManager) :
    FileSlot(
        SlotIds.FaceEmbed,
        "arcface-r50-w600k@d0971591-rgb",
        listOf(ModelCatalog.FaceEmbedder),
        packs,
        Lane.CpuBig,
        hotBytes = 480 * MB,
        loadNanos = 900 * MS,
    ),
    FaceEmbedder {
    override val dims: Int = 512
    @Volatile private var runner: OnnxRunner? = null

    override fun open() {
        runner = OnnxRunner(file().absolutePath, threads = 4)
    }

    override fun release() {
        runner?.close()
        runner = null
    }

    override fun embed(rgb: FloatArray): FloatArray {
        val r = checkNotNull(runner) { "not prepared" }
        val out = r.run(mapOf(r.inputNames[0] to Tensor(rgb, longArrayOf(1, 3, 112, 112))))
        return Geometry.l2Normalize(out.values.first().data.copyOf(dims))
    }
}

/**
 * EdgeTAM image mode (SAM-2 contract) as two ONNX graphs. Encoder outputs are fed to the decoder by
 * name; the point/label inputs are found by name (`*point*`, `*label*`). *(verify the
 * onnx-community export names on first run; the matching is deliberately tolerant.)*
 */
class EdgeTamSegmenter(packs: ModelPackManager) :
    FileSlot(
        SlotIds.SegEncoder,
        "edgetam@9c77c7bf",
        listOf(
            ModelCatalog.EdgeTamEncoder,
            ModelCatalog.EdgeTamEncoderData,
            ModelCatalog.EdgeTamDecoder,
            ModelCatalog.EdgeTamDecoderData,
        ),
        packs,
        Lane.CpuBig,
        hotBytes = 160 * MB,
        loadNanos = 400 * MS,
    ),
    Segmenter {
    override val inputSize: Int = 1024
    @Volatile private var encoder: OnnxRunner? = null
    @Volatile private var decoder: OnnxRunner? = null

    override fun open() {
        encoder = OnnxRunner(file(0).absolutePath, threads = 4)
        decoder = OnnxRunner(file(2).absolutePath, threads = 2)
    }

    override fun release() {
        encoder?.close()
        decoder?.close()
        encoder = null
        decoder = null
    }

    override fun encode(rgb: FloatArray): SegEmbedding {
        val e = checkNotNull(encoder) { "not prepared" }
        val out =
            e.run(
                mapOf(
                    e.inputNames[0] to
                        Tensor(rgb, longArrayOf(1, 3, inputSize.toLong(), inputSize.toLong()))
                )
            )
        return SegEmbedding(out.mapValues { it.value.data }, out.mapValues { it.value.shape })
    }

    override fun decode(embedding: SegEmbedding, points: FloatArray, labels: IntArray): SegOutput {
        val d = checkNotNull(decoder) { "not prepared" }
        val n = labels.size.toLong()
        val floats = HashMap<String, Tensor>()
        val longs = HashMap<String, Pair<LongArray, LongArray>>()
        for (name in d.inputNames) {
            val emb = embedding.tensors[name]
            when {
                emb != null -> floats[name] = Tensor(emb, embedding.shapes.getValue(name))
                name.contains("point") -> floats[name] = Tensor(points, longArrayOf(1, 1, n, 2))
                name.contains("label") ->
                    longs[name] =
                        LongArray(labels.size) { labels[it].toLong() } to longArrayOf(1, 1, n)
            }
        }
        val out = d.run(floats, longs)
        val masks = out.entries.firstOrNull { it.key.contains("mask") }?.value ?: out.values.first()
        val ious = out.entries.firstOrNull { it.key.contains("iou") }?.value
        val count = ious?.data?.size ?: 1
        var best = 0
        if (ious != null) for (i in 1 until count) if (ious.data[i] > ious.data[best]) best = i
        val side = masks.shape.last().toInt()
        val plane = side * side
        val logits = masks.data.copyOfRange(best * plane, (best + 1) * plane)
        return SegOutput(logits, side, ious?.data?.get(best) ?: 0f)
    }
}

/** BiRefNet_lite fp16 ONNX: [1,3,1024,1024] ImageNet-normalized -> logits; sigmoid -> alpha. */
class BiRefNetMatte(packs: ModelPackManager) :
    FileSlot(
        SlotIds.Matte,
        "birefnet_lite@de15b22b",
        listOf(ModelCatalog.BiRefNetLite),
        packs,
        Lane.CpuBig,
        600 * MB,
        1_500 * MS,
    ),
    SubjectMatte {
    override val inputSize: Int = 1024
    @Volatile private var runner: OnnxRunner? = null

    override fun open() {
        runner = OnnxRunner(file().absolutePath, threads = 4)
    }

    override fun release() {
        runner?.close()
        runner = null
    }

    override fun matte(rgb: FloatArray): FloatArray {
        val r = checkNotNull(runner) { "not prepared" }
        val out =
            r.run(
                mapOf(
                    r.inputNames[0] to
                        Tensor(rgb, longArrayOf(1, 3, inputSize.toLong(), inputSize.toLong()))
                )
            )
        // The last output is the finest prediction.
        val logits = out.getValue(r.outputNames.last()).data
        return FloatArray(logits.size) { Geometry.sigmoid(logits[it]) }
    }
}

/**
 * Low-end segmentation slot: MediaPipe Interactive Segmenter "MagicTouch" (CPU). Stateful by nature
 * (whole pipeline per tap), so [encode] only keeps the image; [decode] segments at the first
 * positive point. *(verify category-mask polarity against the model card.)*
 */
class MagicTouchSegmenter(private val context: android.content.Context, packs: ModelPackManager) :
    FileSlot(
        SlotIds.SegLowEnd,
        "magictouch@int8",
        listOf(ModelCatalog.MagicTouch),
        packs,
        Lane.CpuLittle,
        60 * MB,
        300 * MS,
    ),
    Segmenter {
    override val inputSize: Int = 768
    @Volatile private var segmenter: InteractiveSegmenter? = null

    override fun open() {
        val buffer =
            RandomAccessFile(file(), "r").use { raf ->
                raf.channel.map(FileChannel.MapMode.READ_ONLY, 0, raf.length())
            }
        val options =
            InteractiveSegmenter.InteractiveSegmenterLegacyOptions.builder()
                .setBaseOptions(BaseOptions.builder().setModelAssetBuffer(buffer).build())
                .setOutputCategoryMask(true)
                .setOutputConfidenceMasks(false)
                .build()
        segmenter = InteractiveSegmenter.createFromOptions(context, options)
    }

    override fun release() {
        segmenter?.close()
        segmenter = null
    }

    override fun encode(rgb: FloatArray): SegEmbedding =
        SegEmbedding(
            mapOf("rgb" to rgb),
            mapOf("rgb" to longArrayOf(1, 3, inputSize.toLong(), inputSize.toLong())),
        )

    override fun decode(embedding: SegEmbedding, points: FloatArray, labels: IntArray): SegOutput {
        val s = checkNotNull(segmenter) { "not prepared" }
        val rgb = embedding.tensors.getValue("rgb")
        val plane = inputSize * inputSize
        val pixels =
            IntArray(plane) { i ->
                val r = (rgb[i] * 255f).toInt().coerceIn(0, 255)
                val g = (rgb[plane + i] * 255f).toInt().coerceIn(0, 255)
                val b = (rgb[2 * plane + i] * 255f).toInt().coerceIn(0, 255)
                (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
        val bitmap = Bitmap.createBitmap(pixels, inputSize, inputSize, Bitmap.Config.ARGB_8888)
        val idx = labels.indexOfFirst { it == 1 }.coerceAtLeast(0)
        val roi =
            InteractiveSegmenter.RegionOfInterest.create(
                NormalizedKeypoint.create(
                    points[2 * idx] / inputSize,
                    points[2 * idx + 1] / inputSize,
                )
            )
        val result = s.segment(BitmapImageBuilder(bitmap).build(), roi)
        bitmap.recycle()
        val mask =
            result.categoryMask().orElse(null)
                ?: return SegOutput(FloatArray(plane) { -10f }, inputSize, 0f)
        val bytes = ByteBufferExtractor.extract(mask)
        val w = mask.width
        val logits =
            FloatArray(w * mask.height) { i -> if (bytes.get(i).toInt() != 0) 10f else -10f }
        return SegOutput(logits, w, 0.5f)
    }
}

/**
 * Producer identity recorded with every OCR result and folded into the `ocr.latin` node key: a new
 * pin, preprocessing or vocabulary changes this string, which invalidates stale rows instead of
 * silently mixing old and new output.
 *
 * Must stay identical to the catalog's producer constant (`app.luma.core.model.AnalysisVersions`,
 * currently mid-edit on the catalog side). The runtime keeps its own copy so `:core:ml` does not
 * depend on which catalog file survives that edit; consolidate once it lands.
 */
object OcrProducer {
    const val PP_OCRV6_SMALL: String = "ocr.ppocrv6s@3e5c5c6"
}

/**
 * Text-pack presence for the DAG. `AnalysisDag.OCR_LATIN` declares `ocr.latin` as its model, and
 * the runtime enables a node only when that model is on disk, so the pack is represented under that
 * id. It opens nothing (the engine slots below own the sessions), so it costs no RAM and cannot
 * compete for the memory budget; a skipped OCR row is re-armed when all three files verify.
 */
class TextPackSlot(packs: ModelPackManager) :
    FileSlot(
        SlotIds.OcrPack,
        OcrProducer.PP_OCRV6_SMALL,
        listOf(ModelCatalog.OcrDetector, ModelCatalog.OcrRecognizer, ModelCatalog.OcrVocabulary),
        packs,
        Lane.CpuLittle,
        hotBytes = 0L,
        loadNanos = 0L,
    ) {
    override fun open() = Unit

    override fun release() = Unit
}

/**
 * PP-OCRv6 Small DB detector: `[1,3,640,640]` BGR NCHW in, `[1,1,640,640]` probability map out.
 *
 * CPU on purpose. The model card validates Android GPU only with explicit FP32 GPU options;
 * [LiteRtRunner] requests the accelerator without them, so a GPU claim here would be false. CPU is
 * the accepted fallback and the only path this build offers.
 */
class PpOcrDetectorSlot(
    packs: ModelPackManager,
    private val gpu: (File) -> Boolean = { false },
    private val qualifications: EmbeddingQualificationStore = EmbeddingQualificationStore.None,
) :
    FileSlot(
        SlotIds.OcrDet,
        OcrProducer.PP_OCRV6_SMALL,
        listOf(ModelCatalog.OcrDetector),
        packs,
        Lane.CpuBig,
        hotBytes = 32 * MB,
        loadNanos = 300 * MS,
    ),
    OcrTextDetector {
    override val inputSize: Int = DET_SIDE

    @Volatile private var runner: LiteRtRunner? = null
    @Volatile private var reference: LiteRtRunner? = null
    @Volatile private var gpuActive = false
    @Volatile private var parityChecked = false

    override fun open() {
        parityChecked = false
        gpuActive = gpu(file())
        if (gpuActive) {
            val attempt = runCatching {
                LiteRtRunner(file().absolutePath, gpu = true)
            }
            val gpuRunner = attempt.getOrNull()
            if (gpuRunner == null) {
                android.util.Log.w(
                    "LumaBackend",
                    "ocr.det GPU open failed; CPU fallback",
                    attempt.exceptionOrNull(),
                )
                qualifications.recordFailure(file(), ResolvedBackend.Gpu, vision = false)
                gpuActive = false
            } else {
                runner = gpuRunner
                reference = runCatching {
                    LiteRtRunner(file().absolutePath, gpu = false)
                }.getOrNull()
                if (reference == null) {
                    // Cannot prove parity without a CPU reference; never publish unverified GPU.
                    runCatching { gpuRunner.close() }
                    runner = null
                    gpuActive = false
                }
            }
        }
        if (runner == null) {
            runner = LiteRtRunner(file().absolutePath, gpu = false)
            reference = null
            gpuActive = false
        }
    }

    override fun release() {
        runner?.close()
        reference?.close()
        runner = null
        reference = null
        gpuActive = false
        parityChecked = false
    }

    override fun warmUp() {
        detect(FloatArray(3 * DET_SIDE * DET_SIDE))
    }

    override fun detect(nchw: FloatArray): FloatArray {
        require(nchw.size == 3 * DET_SIDE * DET_SIDE) { "detector input must be 1x3x640x640" }
        val primary = checkNotNull(runner) { "not prepared" }
        val output = primary.run(nchw)
        if (!gpuActive || parityChecked || nchw.all { it == 0f }) return output
        val cpu = reference ?: return output
        val cpuOutput = cpu.run(nchw)
        val parity = ocrTensorParity(output, cpuOutput)
        parityChecked = true
        if (parity.passes(text = false)) {
            qualifications.recordPass(
                file(),
                ResolvedBackend.Gpu,
                vision = false,
                fullCosine = parity.cosine,
                storedCosine = parity.cosine,
            )
            android.util.Log.i(
                "LumaIndex",
                "ocr.det parity PASS cosine=${parity.cosine} maxAbs=${parity.maxAbs}",
            )
            reference?.close()
            reference = null
            return output
        }
        qualifications.recordFailure(file(), ResolvedBackend.Gpu, vision = false)
        runCatching { primary.close() }
        runner = cpu
        reference = null
        gpuActive = false
        android.util.Log.w(
            "LumaIndex",
            "ocr.det parity FAIL cosine=${parity.cosine} maxAbs=${parity.maxAbs}; CPU fallback",
        )
        return cpuOutput
    }

    companion object {
        const val DET_SIDE: Int = 640
    }
}

/**
 * PP-OCRv6 Small CTC recognizer: `[1,3,48,320]` BGR NCHW in, `[1,40,18710]` probabilities out.
 * Opens the vocabulary beside the graph so the two can never come from different packs.
 */
class PpOcrRecognizerSlot(
    packs: ModelPackManager,
    private val gpu: (File) -> Boolean = { false },
    private val qualifications: EmbeddingQualificationStore = EmbeddingQualificationStore.None,
) :
    FileSlot(
        SlotIds.OcrRec,
        OcrProducer.PP_OCRV6_SMALL,
        listOf(ModelCatalog.OcrRecognizer, ModelCatalog.OcrVocabulary),
        packs,
        Lane.CpuLittle,
        hotBytes = 48 * MB,
        loadNanos = 400 * MS,
    ),
    OcrTextRecognizer {
    override val inputHeight: Int = REC_HEIGHT
    override val inputWidth: Int = REC_WIDTH
    override val classes: Int = REC_CLASSES

    @Volatile private var runner: LiteRtRunner? = null
    @Volatile private var reference: LiteRtRunner? = null
    @Volatile private var tokens: List<String>? = null
    @Volatile private var gpuActive = false
    @Volatile private var parityChecked = false

    override val vocabulary: List<String>
        get() = checkNotNull(tokens) { "not prepared" }

    override fun open() {
        val parsed = app.luma.core.ml.models.ocr.OcrVocabulary.parse(file(1).readBytes())
        require(parsed.size == REC_CLASSES) { "unexpected vocabulary: ${parsed.size} tokens" }
        require(app.luma.core.ml.models.ocr.OcrVocabulary.isValid(parsed)) {
            "unexpected vocabulary layout (expected blank first, space last)"
        }
        tokens = parsed
        parityChecked = false
        gpuActive = gpu(file(0))
        if (gpuActive) {
            val attempt = runCatching {
                LiteRtRunner(file(0).absolutePath, gpu = true)
            }
            val gpuRunner = attempt.getOrNull()
            if (gpuRunner == null) {
                android.util.Log.w(
                    "LumaBackend",
                    "ocr.rec GPU open failed; CPU fallback",
                    attempt.exceptionOrNull(),
                )
                qualifications.recordFailure(file(0), ResolvedBackend.Gpu, vision = false)
                gpuActive = false
            } else {
                runner = gpuRunner
                reference = runCatching {
                    LiteRtRunner(file(0).absolutePath, gpu = false)
                }.getOrNull()
                if (reference == null) {
                    runCatching { gpuRunner.close() }
                    runner = null
                    gpuActive = false
                }
            }
        }
        if (runner == null) {
            runner = LiteRtRunner(file(0).absolutePath, gpu = false)
            reference = null
            gpuActive = false
        }
    }

    override fun release() {
        runner?.close()
        reference?.close()
        runner = null
        reference = null
        tokens = null
        gpuActive = false
        parityChecked = false
    }

    override fun warmUp() {
        recognize(FloatArray(3 * REC_HEIGHT * REC_WIDTH))
    }

    override fun recognize(nchw: FloatArray): OcrRecognition {
        require(nchw.size == 3 * REC_HEIGHT * REC_WIDTH) {
            "recognizer input must be 1x3x48x320"
        }
        val primary = checkNotNull(runner) { "not prepared" }
        val out = primary.run(nchw)
        val steps = out.size / REC_CLASSES
        require(steps > 0 && steps * REC_CLASSES == out.size) {
            "unexpected recognizer output: ${out.size} values"
        }
        if (!gpuActive || parityChecked || nchw.all { it == 0f }) {
            return OcrRecognition(out, steps, REC_CLASSES)
        }
        val cpu = reference ?: return OcrRecognition(out, steps, REC_CLASSES)
        val cpuOut = cpu.run(nchw)
        val parity = ocrTensorParity(out, cpuOut, steps = steps, classes = REC_CLASSES)
        parityChecked = true
        if (parity.passes(text = true)) {
            qualifications.recordPass(
                file(0),
                ResolvedBackend.Gpu,
                vision = false,
                fullCosine = parity.cosine,
                storedCosine = parity.cosine,
            )
            android.util.Log.i(
                "LumaIndex",
                "ocr.rec parity PASS cosine=${parity.cosine} maxAbs=${parity.maxAbs} " +
                    "argmaxEqual=${parity.argmaxEqual}",
            )
            reference?.close()
            reference = null
            return OcrRecognition(out, steps, REC_CLASSES)
        }
        qualifications.recordFailure(file(0), ResolvedBackend.Gpu, vision = false)
        runCatching { primary.close() }
        runner = cpu
        reference = null
        gpuActive = false
        android.util.Log.w(
            "LumaIndex",
            "ocr.rec parity FAIL cosine=${parity.cosine} maxAbs=${parity.maxAbs} " +
                "argmaxEqual=${parity.argmaxEqual}; CPU fallback",
        )
        return OcrRecognition(cpuOut, steps, REC_CLASSES)
    }

    companion object {
        const val REC_HEIGHT: Int = 48
        const val REC_WIDTH: Int = 320
        const val REC_CLASSES: Int = 18710
    }
}
