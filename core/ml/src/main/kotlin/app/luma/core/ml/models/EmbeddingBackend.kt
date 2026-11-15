package app.luma.core.ml.models

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.google.ai.edge.litertlm.Backend as LmBackend
import com.google.ai.edge.litertlm.BackendType
import com.google.ai.edge.litertlm.Modality
import com.google.ai.edge.litertlm.ModelInfo
import com.google.ai.edge.litertlm.NpuBrand
import java.io.File
import java.io.RandomAccessFile

private const val LUMA_BACKEND_TAG = "LumaBackend"

/** Bump with gradle/libs.versions.toml `litertlm`; cache and qualification keys include it. */
internal const val LITERTLM_RUNTIME_VERSION = "0.19.1"

/**
 * Explicit accelerator request. [Auto] resolves NPU -> GPU -> CPU on every fresh probe. Selecting
 * an accelerator is separate from qualifying its vectors against the portable model. [Gpu] is a
 * real choice for vision: the container declares the 5.2 MB vision encoder as CPU+GPU and only the
 * 11.8 KB adapter as CPU, and `EmbeddingGemmaSlot` bounds every accelerated invoke with a watchdog
 * before falling back through [EmbeddingBackendResolver.noteFallback]. Persisted as
 * `embedding_backend` in the `luma_ml_runtime` prefs (case-insensitive enum name).
 */
enum class EmbeddingBackend {
    Auto,
    Npu,
    Gpu,
    Cpu,
}

/**
 * An accelerated invoke did not return inside its watchdog. Never retried in place: the native call
 * may still own the engine, so the slot marks the engine poisoned, records the fallback on
 * [EmbeddingBackendResolver] and only closes it once the call has returned. The embed executor
 * turns this into a retryable checkpoint rather than an asset failure.
 */
internal class EmbeddingInvokeTimeout(message: String) : RuntimeException(message)

/**
 * A query could not take the engine inside its bound because an indexing invoke held it. Never a
 * failure: the executor answers with whatever is already embedded and the UI says indexing
 * continues. Distinct from [EmbeddingInvokeTimeout], which is a hung *invoke* that must not be
 * retried in place.
 */
internal class EmbeddingQueryBusy(message: String) : IllegalStateException(message)

/** Backend actually handed to LiteRT-LM for one modality. */
enum class ResolvedBackend {
    Npu,
    Gpu,
    Cpu,
}

/**
 * Persisted device qualification. An `Auto` plan may use an accelerator only when this exact
 * model/runtime/fingerprint/backend/modality has a recorded parity pass. `None` is the test and
 * fail-closed default; a missing record means CPU.
 */
interface EmbeddingQualificationStore {
    fun isQualified(model: File, backend: ResolvedBackend, vision: Boolean): Boolean

    fun recordPass(
        model: File,
        backend: ResolvedBackend,
        vision: Boolean,
        fullCosine: Double,
        storedCosine: Double,
    )

    fun recordFailure(model: File, backend: ResolvedBackend, vision: Boolean)

    /** Drives the unset-preference default: Auto only after some current pass exists. */
    fun hasCurrentPass(): Boolean

    object None : EmbeddingQualificationStore {
        override fun isQualified(model: File, backend: ResolvedBackend, vision: Boolean) = false

        override fun recordPass(
            model: File,
            backend: ResolvedBackend,
            vision: Boolean,
            fullCosine: Double,
            storedCosine: Double,
        ) = Unit

        override fun recordFailure(model: File, backend: ResolvedBackend, vision: Boolean) = Unit

        override fun hasCurrentPass() = false
    }
}

internal const val QUALIFICATION_MIN_COSINE = 0.995

/** Stable identity of a verified model artifact: pinned hash marker, else size + mtime. */
internal fun embeddingModelIdentity(model: File): String {
    val pinned =
        runCatching { File(model.parentFile, model.name + ".ok").readText().trim() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    val content = pinned ?: "${model.length()}-${model.lastModified()}"
    return "${model.name}|$content"
}

/**
 * Backends a `.litertlm` file declares per modality. Produced from the container header (the same
 * `backend_constraint` metadata LiteRT-LM's `ModelInfo` reads) without loading a model section.
 *
 * [vision] is the effective capability of the vision path: the vision *encoder* section's own
 * declaration when one is present (the 5.2 MB graph that dominates the work), else the adapter's.
 * [visionEncoder]/[visionAdapter] keep the two sections apart for the log line and the bake-off; a
 * CPU-only adapter must not veto a GPU-capable encoder, because LiteRT-LM applies
 * `backend_constraint` per section and keeps that 11.8 KB adapter on the CPU by itself.
 */
internal data class ModelBackends(
    val text: Set<BackendType>,
    val vision: Set<BackendType>,
    val npuBrand: NpuBrand? = null,
    val socName: String? = null,
    /** `tf_lite_vision_encoder` section declaration, when the container has one. */
    val visionEncoder: Set<BackendType>? = null,
    /** `tf_lite_vision_adapter` section declaration, when the container has one. */
    val visionAdapter: Set<BackendType>? = null,
) {
    fun textSupports(backend: BackendType): Boolean = backend in text

    fun visionSupports(backend: BackendType): Boolean = backend in vision
}

/**
 * The resolved plan for the embedding engine. Text and vision are separate because LiteRT-LM takes
 * separate `backend` / `visionBackend` values. Vision follows the vision encoder's declaration (see
 * [ModelBackends.vision]); the adapter's CPU constraint is a per-section constraint the runtime
 * applies itself, not a veto on the encoder.
 */
internal data class BackendPlan(
    val requested: EmbeddingBackend,
    val text: ResolvedBackend,
    val vision: ResolvedBackend,
    val reason: String,
    val declared: ModelBackends? = null,
    /** Directory containing a packaged LiteRT NPU dispatch library, when one was found. */
    val npuLibraryDir: String? = null,
) {
    val isCpuOnly: Boolean
        get() = text == ResolvedBackend.Cpu && vision == ResolvedBackend.Cpu

    /**
     * Whether this file can execute the selected plan. An NPU-only AOT bundle must never be
     * reopened as CPU after an accelerator failure; the slot must select its portable file. Unknown
     * metadata is not evidence that a targeted bundle can execute on the CPU.
     */
    val supportsSelectedBackends: Boolean
        get() {
            val capabilities = declared ?: return false
            return capabilities.textSupports(text.type) &&
                (capabilities.vision.isEmpty() || capabilities.visionSupports(vision.type))
        }

    /**
     * What the native engine is actually built as. Two callers that resolve to the same shape share
     * one open engine; `reason` is prose, not shape, so it is deliberately excluded.
     */
    val shape: EngineShape
        get() = EngineShape(text, vision, npuLibraryDir)
}

/**
 * The identity of an open engine. Role pinning no longer changes it (see `pinnedTo`), so this is
 * what decides whether a query has to reopen the engine or can encode on the corpus producer's.
 */
internal data class EngineShape(
    val text: ResolvedBackend,
    val vision: ResolvedBackend,
    val npuLibraryDir: String?,
) {
    override fun toString(): String =
        "text=${text.name.lowercase()},vision=${vision.name.lowercase()}"
}

private val ResolvedBackend.type: BackendType
    get() =
        when (this) {
            ResolvedBackend.Npu -> BackendType.NPU
            ResolvedBackend.Gpu -> BackendType.GPU
            ResolvedBackend.Cpu -> BackendType.CPU
        }

/** Device facts that gate accelerator use. Captured once; the model probe is separate. */
internal data class DeviceProfile(
    val abi: String,
    val sdkInt: Int,
    val socManufacturer: String,
    val socModel: String,
    val nativeLibraryDir: String?,
    val glEsVersion: Int,
) {
    val isArm64: Boolean
        get() = abi.startsWith("arm64")

    val isTensor: Boolean
        get() =
            socManufacturer.contains("google", ignoreCase = true) &&
                socModel.contains("tensor", ignoreCase = true)

    val gpuCapable: Boolean
        get() =
            sdkInt >= 29 && glEsVersion >= GLES_3_0 && (isArm64 || abi == "x86_64" || abi == "x86")

    companion object {
        private const val GLES_3_0 = 0x0003_0000

        fun current(context: Context): DeviceProfile = runCatching {
            val am = context.getSystemService(ActivityManager::class.java)
            val socManufacturer =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MANUFACTURER else ""
            val socModel =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else ""
            DeviceProfile(
                abi = Build.SUPPORTED_ABIS.firstOrNull() ?: Build.CPU_ABI,
                sdkInt = Build.VERSION.SDK_INT,
                socManufacturer = socManufacturer,
                socModel = socModel,
                nativeLibraryDir = context.applicationInfo?.nativeLibraryDir,
                glEsVersion = am?.deviceConfigurationInfo?.reqGlEsVersion ?: 0,
            )
        }
            .getOrElse {
                // A device-info failure must not keep the ML host from starting.
                DeviceProfile(
                    abi = Build.SUPPORTED_ABIS.firstOrNull() ?: Build.CPU_ABI,
                    sdkInt = Build.VERSION.SDK_INT,
                    socManufacturer = "",
                    socModel = "",
                    nativeLibraryDir = null,
                    glEsVersion = 0,
                )
            }
    }
}

/** Reads the declared backends from a model file. Kept injectable so selection is unit-testable. */
internal fun interface LmModelProbe {
    fun read(model: File): ModelBackends?
}

/** The runtime's authoritative NPU brand/capability check; only used for NPU candidates. */
private fun runtimeNpuBackends(model: File): ModelBackends? = runCatching {
    val info = ModelInfo.from(model.absolutePath)
    try {
        ModelBackends(
            text = info.supportedBackends(Modality.TEXT).toSet(),
            vision = info.supportedBackends(Modality.VISION).toSet(),
            npuBrand = info.npuBrand(Modality.TEXT),
            socName = info.socName(Modality.TEXT),
        )
    } finally {
        info.close()
    }
}
    .getOrNull()

/**
 * Resolves the embedding backend from (1) the model's declared `backend_constraint` metadata, (2)
 * device/OS/ABI, and (3) packaged NPU dispatch libraries. Results are cached per model path;
 * [resolve] must never be called on the main thread (it may read the model header and, only for an
 * NPU candidate, ask the runtime's `ModelInfo` for the authoritative brand).
 *
 * Selection is NPU -> GPU -> CPU for [EmbeddingBackend.Auto] and [EmbeddingBackend.Npu]; an
 * unavailable accelerator degrades instead of failing. The chosen plan and reason are logged with
 * tag [LUMA_BACKEND_TAG].
 */
internal class EmbeddingBackendResolver(
    private val requested: () -> EmbeddingBackend,
    private val device: DeviceProfile,
    private val probe: LmModelProbe = LiteRtLmHeader,
    /** Expensive runtime check used only when the header declares NPU but no brand. */
    private val runtimeNpuProbe: ((File) -> ModelBackends?)? = ::runtimeNpuBackends,
    private val qualifications: EmbeddingQualificationStore = EmbeddingQualificationStore.None,
    private val log: (String) -> Unit = { android.util.Log.i(LUMA_BACKEND_TAG, it) },
) {
    /** Last resolved plan. Safe to read from any lane thread. */
    @Volatile
    var plan: BackendPlan =
        BackendPlan(
            requested = EmbeddingBackend.Auto,
            text = ResolvedBackend.Cpu,
            vision = ResolvedBackend.Cpu,
            reason = "not probed",
        )
        private set

    /** Fired after a fresh probe or a fallback, so the residence descriptor can be refreshed. */
    @Volatile var onResolved: ((BackendPlan) -> Unit)? = null

    private val lock = Any()
    private var cachedPath: String? = null
    private var cachedPlan: BackendPlan? = null

    /** Probe once, off the main thread, before the runtime starts consuming bulk work. */
    fun prefetch(model: File?) {
        resolve(model)
    }

    fun resolve(model: File?): BackendPlan =
        synchronized(lock) {
            val path = model?.absolutePath
            val hit = cachedPlan
            val req = requested()
            if (hit != null && cachedPath == path && hit.requested == req) return hit
            val declared = model?.let { runCatching { probe.read(it) }.getOrNull() }
            val npuDir = findNpuLibraryDir(device.nativeLibraryDir)
            val resolved = choose(req, model, declared, npuDir)
            cachedPath = path
            cachedPlan = resolved
            publish(resolved)
            resolved
        }

    /** The engine could not use an accelerator: degrade to CPU and keep indexing. */
    fun noteFallback(cause: Throwable) {
        synchronized(lock) {
            if (plan.isCpuOnly) return
            val fallback =
                plan.copy(
                    text = ResolvedBackend.Cpu,
                    vision = ResolvedBackend.Cpu,
                    reason =
                        "CPU fallback after ${cause.javaClass.simpleName}" +
                            (cause.message?.let { ": $it" } ?: ""),
                )
            plan = fallback
            cachedPlan = fallback
            log(
                "fallback text=cpu vision=cpu after ${cause.javaClass.simpleName}: ${cause.message}"
            )
            onResolved?.invoke(fallback)
        }
    }

    /** A pack changed on disk: the next resolve re-reads its header. Never probes by itself. */
    fun invalidate() {
        synchronized(lock) {
            cachedPath = null
            cachedPlan = null
        }
    }

    /** Record a parity pass; `Auto` may use this modality on the next resolve/open. */
    fun recordQualification(
        model: File?,
        backend: ResolvedBackend,
        vision: Boolean,
        fullCosine: Double,
        storedCosine: Double,
    ) {
        if (model == null || backend == ResolvedBackend.Cpu) return
        qualifications.recordPass(model, backend, vision, fullCosine, storedCosine)
        invalidate()
        log(
            "qualification pass model=${model.name} backend=${backend.name.lowercase()} " +
                "vision=$vision full=$fullCosine stored=$storedCosine"
        )
    }

    /** A previously qualified artifact failed parity: remove the stale pass. */
    fun recordQualificationFailure(model: File?, backend: ResolvedBackend, vision: Boolean) {
        if (model == null || backend == ResolvedBackend.Cpu) return
        qualifications.recordFailure(model, backend, vision)
        invalidate()
        log(
            "qualification failure model=${model.name} backend=${backend.name.lowercase()} " +
                "vision=$vision"
        )
    }

    fun hasCurrentQualification(): Boolean = qualifications.hasCurrentPass()

    fun lmBackend(backend: ResolvedBackend): LmBackend =
        when (backend) {
            ResolvedBackend.Npu -> LmBackend.NPU(device.nativeLibraryDir.orEmpty())
            ResolvedBackend.Gpu -> LmBackend.GPU()
            // The CPU delegate takes a thread count and the app has always passed nothing, leaving
            // the delegate default. It is the only speed knob on every non-accelerated device and on
            // the CPU fallback, so it is settable (debug switch + sweep) rather than hardcoded.
            ResolvedBackend.Cpu -> LmBackend.CPU(threadCount = EmbeddingConfigOverride.cpuThreads())
        }

    private fun choose(
        req: EmbeddingBackend,
        model: File?,
        declared: ModelBackends?,
        npuDir: String?,
    ): BackendPlan {
        if (declared == null) {
            val why =
                if (model == null) "model not downloaded or not verified"
                else "model header unreadable"
            return plan(
                req,
                ResolvedBackend.Cpu,
                ResolvedBackend.Cpu,
                "$why; CPU is the safe default",
                declared,
                npuDir,
            )
        }

        val npuRejection = npuRejection(model, declared, npuDir)
        val npuOk = npuRejection == null
        val textGpu = declared.textSupports(BackendType.GPU)
        val visionGpu = declared.visionSupports(BackendType.GPU)
        val textNpu = declared.textSupports(BackendType.NPU) && npuOk
        val visionNpu = declared.visionSupports(BackendType.NPU) && npuOk

        val text =
            if (req == EmbeddingBackend.Auto) {
                pickAuto(model, textNpu, textGpu, vision = false)
            } else {
                pick(req, textNpu, textGpu)
            }
        val vision =
            if (declared.vision.isEmpty()) ResolvedBackend.Cpu
            else if (req == EmbeddingBackend.Auto) {
                pickAuto(model, visionNpu, visionGpu, vision = true)
            } else {
                pairVision(req, declared, visionNpu, visionGpu)
            }

        val autoUnqualified = buildList {
            if (req == EmbeddingBackend.Auto) {
                if (textNpu && text == ResolvedBackend.Cpu) add("text NPU unqualified")
                if (!textNpu && textGpu && text == ResolvedBackend.Cpu) add("text GPU unqualified")
                if (visionNpu && vision == ResolvedBackend.Cpu) add("vision NPU unqualified")
                if (!visionNpu && visionGpu && vision == ResolvedBackend.Cpu)
                    add("vision GPU unqualified")
            }
        }

        val why = buildString {
            append("requested=")
            append(req.name.lowercase())
            append("; text=")
            append(text.name.lowercase())
            append('(')
            append(declared.text.map { it.name.lowercase() }.sorted().joinToString("/"))
            append(')')
            append("; vision=")
            append(vision.name.lowercase())
            if (declared.vision.isEmpty()) append("(not declared)")
            else {
                append("(encoder=")
                append(
                    declared.visionEncoder?.map { it.name.lowercase() }?.sorted()?.joinToString("/")
                        ?: "none"
                )
                append("; adapter=")
                append(
                    declared.visionAdapter?.map { it.name.lowercase() }?.sorted()?.joinToString("/")
                        ?: "none"
                )
                append(')')
            }
            if (
                !npuOk &&
                    (declared.textSupports(BackendType.NPU) ||
                        declared.visionSupports(BackendType.NPU))
            ) {
                append("; NPU rejected: ")
                append(npuRejection)
            }
            if (!device.gpuCapable && (textGpu || visionGpu)) {
                append("; GPU rejected: ABI=")
                append(device.abi)
                append(" API=")
                append(device.sdkInt)
                append(" GLES=0x")
                append(Integer.toHexString(device.glEsVersion))
            }
            if (autoUnqualified.isNotEmpty()) {
                append("; Auto stayed CPU: ")
                append(autoUnqualified.joinToString("/"))
            }
        }
        return plan(req, text, vision, why, declared, npuDir)
    }

    /**
     * `Auto` is qualification-gated per modality. An accelerator is used only after this exact
     * artifact/backend/modality has a persisted parity pass; otherwise CPU is the safe answer.
     * GPU is preferred over CPU only when NPU is unavailable or unqualified.
     */
    private fun pickAuto(
        model: File?,
        npu: Boolean,
        gpu: Boolean,
        vision: Boolean,
    ): ResolvedBackend {
        if (model == null) return ResolvedBackend.Cpu
        if (npu && qualifications.isQualified(model, ResolvedBackend.Npu, vision)) {
            return ResolvedBackend.Npu
        }
        if (
            gpu &&
                device.gpuCapable &&
                qualifications.isQualified(model, ResolvedBackend.Gpu, vision)
        ) {
            return ResolvedBackend.Gpu
        }
        return ResolvedBackend.Cpu
    }

    /**
     * Vision is the encoder's decision, not the adapter's: [ModelBackends.vision] already resolves
     * to the encoder section when one exists. A missing vision declaration still means CPU.
     */
    private fun pairVision(
        req: EmbeddingBackend,
        declared: ModelBackends,
        npu: Boolean,
        gpu: Boolean,
    ): ResolvedBackend {
        if (declared.vision.isEmpty()) return ResolvedBackend.Cpu
        return pick(req, npu, gpu)
    }

    private fun pick(
        req: EmbeddingBackend,
        npu: Boolean,
        gpu: Boolean,
    ): ResolvedBackend =
        when (req) {
            EmbeddingBackend.Cpu -> ResolvedBackend.Cpu
            EmbeddingBackend.Gpu ->
                if (gpu && device.gpuCapable) ResolvedBackend.Gpu else ResolvedBackend.Cpu
            EmbeddingBackend.Npu,
            EmbeddingBackend.Auto ->
                when {
                    npu -> ResolvedBackend.Npu
                    gpu && device.gpuCapable -> ResolvedBackend.Gpu
                    else -> ResolvedBackend.Cpu
                }
        }

    private fun npuRejection(model: File?, declared: ModelBackends, npuDir: String?): String? {
        if (!device.isArm64) return "ABI=${device.abi}"
        if (device.sdkInt < Build.VERSION_CODES.S) return "API=${device.sdkInt}"
        if (device.isTensor && device.sdkInt < 37)
            return "Tensor requires Android 17 (API>=37); API=${device.sdkInt}"
        if (!declared.textSupports(BackendType.NPU) || !declared.visionSupports(BackendType.NPU)) {
            return "model does not declare NPU for text+vision"
        }
        val deviceBrand = deviceNpuBrand() ?: return "device NPU vendor is unknown"
        val headerBrand = declared.npuBrand?.takeUnless { it == NpuBrand.UNKNOWN }
        if (headerBrand != null && headerBrand != deviceBrand) {
            return "model NPU vendor=$headerBrand; device vendor=$deviceBrand"
        }
        if (npuDir == null) return "no matching $deviceBrand dispatch library packaged"

        // Some containers omit target fields. Only the official runtime or a verified catalog
        // probe may supply them; a filename alone is not trusted model compatibility evidence.
        val official =
            if (headerBrand == null || declared.socName.isNullOrBlank()) {
                model?.let { runCatching { runtimeNpuProbe?.invoke(it) }.getOrNull() }
            } else null
        val modelBrand = headerBrand ?: official?.npuBrand
        if (modelBrand != deviceBrand) return "runtime did not confirm NPU vendor=$deviceBrand"
        val modelSoc = declared.socName?.takeIf { it.isNotBlank() } ?: official?.socName
        if (modelSoc.isNullOrBlank()) return "model target SoC is unknown"
        if (normalizedSoc(modelSoc) != normalizedSoc(device.socModel)) {
            return "model SoC=$modelSoc; device SoC=${device.socModel}"
        }
        if (
            official != null &&
                (!official.textSupports(BackendType.NPU) ||
                    !official.visionSupports(BackendType.NPU))
        ) {
            return "runtime did not confirm NPU for text+vision"
        }
        return null
    }

    private fun normalizedSoc(soc: String): String =
        soc.lowercase().filter { it.isLetterOrDigit() }.removePrefix("google")

    private fun deviceNpuBrand(): NpuBrand? {
        val manufacturer = device.socManufacturer.lowercase()
        return when {
            device.isTensor -> NpuBrand.GOOGLE_TENSOR
            manufacturer.contains("qualcomm") -> NpuBrand.QUALCOMM
            manufacturer.contains("mediatek") -> NpuBrand.MEDIATEK
            manufacturer.contains("samsung") -> NpuBrand.SAMSUNG
            manufacturer.contains("intel") -> NpuBrand.INTEL
            else -> null
        }
    }

    private fun plan(
        req: EmbeddingBackend,
        text: ResolvedBackend,
        vision: ResolvedBackend,
        reason: String,
        declared: ModelBackends?,
        npuDir: String?,
    ): BackendPlan {
        val result = BackendPlan(req, text, vision, reason, declared, npuDir)
        log(
            "embedding backend text=${text.name.lowercase()} vision=${vision.name.lowercase()} $reason"
        )
        return result
    }

    private fun publish(p: BackendPlan) {
        plan = p
        onResolved?.invoke(p)
    }

    private fun findNpuLibraryDir(nativeLibraryDir: String?): String? {
        if (nativeLibraryDir.isNullOrBlank()) return null
        val dir = File(nativeLibraryDir)
        val files = dir.listFiles() ?: return null
        val vendorToken =
            when (deviceNpuBrand()) {
                NpuBrand.GOOGLE_TENSOR -> "googletensor"
                NpuBrand.QUALCOMM -> "qualcomm"
                NpuBrand.MEDIATEK -> "mediatek"
                NpuBrand.SAMSUNG -> "samsung"
                NpuBrand.INTEL -> "intel"
                else -> return null
            }
        val dispatch =
            files.firstOrNull {
                it.isFile &&
                    it.name.startsWith("libLiteRtDispatch", ignoreCase = true) &&
                    it.name.endsWith(".so", ignoreCase = true) &&
                    it.name.lowercase().filter { c -> c.isLetterOrDigit() }.contains(vendorToken)
            } ?: return null
        log("found NPU dispatch library ${dispatch.name} in $nativeLibraryDir")
        return dir.absolutePath
    }
}

/**
 * Minimal reader for the LiteRT-LM container header (magic, version, header length, then the
 * `LiteRTLMMetaData` flatbuffer). It extracts only section `model_type` / `backend_constraint` /
 * `soc_name`, mirroring `schema/model_info/model_info.cc` in LiteRT-LM v0.18, without reading any
 * TFLite section payload. Unknown layouts return null so the caller degrades to CPU.
 *
 * Vision keeps its two sections apart. The pinned EmbeddingGemma container has a 5.2 MB
 * `tf_lite_vision_encoder` that declares CPU+GPU (no constraint, `prefer_activation_type=fp16`)
 * followed by an 11.8 KB `tf_lite_vision_adapter` pinned to CPU. Collapsing both into one "last
 * section wins" value made the adapter's constraint veto the encoder and forced vision to CPU for
 * the whole file (docs/development/acceleration-probe-2026-11-11.md section 4.1).
 */
internal object LiteRtLmHeader : LmModelProbe {
    private const val MAGIC = "LITERTLM"
    private const val HEADER_START = 32L
    private const val MAX_HEADER_BYTES = 1 shl 20
    private const val DATA_TFLITE_MODEL = 3
    private const val UNION_STRING = 9

    override fun read(model: File): ModelBackends? = runCatching {
        RandomAccessFile(model, "r").use { raf ->
            if (raf.length() < HEADER_START) return@use null
            val prefix = ByteArray(HEADER_START.toInt())
            raf.readFully(prefix)
            if (String(prefix, 0, 8, Charsets.US_ASCII) != MAGIC) return@use null
            // Major version must be 1 (schema.core.LITERTLM_MAJOR_VERSION).
            if (readU32(prefix, 8) != 1) return@use null
            val headerEnd = readU64(prefix, 24)
            if (headerEnd < HEADER_START || headerEnd - HEADER_START > MAX_HEADER_BYTES.toLong()) {
                return@use null
            }
            val body = ByteArray((headerEnd - HEADER_START).toInt())
            raf.seek(HEADER_START)
            raf.readFully(body)
            parse(body)
        }
    }
        .getOrNull()

    private fun parse(buf: ByteArray): ModelBackends? {
        val root = Table(buf, readU32(buf, 0))
        val sectionMeta = root.table(1) ?: return null
        val objects = sectionMeta.vector(0) ?: return null
        if (objects.count == 0) return null

        val text = ModalityAccumulator(present = true)
        val visionEncoder = ModalityAccumulator(present = false)
        val visionAdapter = ModalityAccumulator(present = false)
        var npuAux = false
        var artisanTensor = false
        var socName: String? = null

        for (i in 0 until objects.count) {
            val section = objects.table(i) ?: continue
            if (section.u8(3) != DATA_TFLITE_MODEL) continue
            val items = section.vector(0)?.let { readItems(it) } ?: emptyMap()
            val modelType = items["model_type"]?.lowercase() ?: ""
            val constraint = items["backend_constraint"].orEmpty()
            val sectionSoc =
                items["soc_name"] ?: items["soc_model"] ?: items["target_soc"] ?: items["soc"]
            if (socName == null && !sectionSoc.isNullOrBlank()) socName = sectionSoc

            when (modelType) {
                "tf_lite_text_encoder",
                "tf_lite_embedder" -> {
                    text.present = true
                    text.constraint = constraint
                }
                "tf_lite_vision_encoder" -> {
                    visionEncoder.present = true
                    visionEncoder.constraint = constraint
                }
                "tf_lite_vision_adapter" -> {
                    visionAdapter.present = true
                    visionAdapter.constraint = constraint
                }
                "tf_lite_aux" -> npuAux = true
            }
        }

        val textConstraint = parseConstraint(text.constraint)
        val encoderConstraint =
            if (visionEncoder.present) parseConstraint(visionEncoder.constraint) else null
        val adapterConstraint =
            if (visionAdapter.present) parseConstraint(visionAdapter.constraint) else null
        if (
            textConstraint.artisanTensor ||
                encoderConstraint?.artisanTensor == true ||
                adapterConstraint?.artisanTensor == true
        ) {
            artisanTensor = true
        }

        // The encoder is the graph that decides the vision path; the adapter is an 11.8 KB
        // per-section CPU constraint the runtime honours on its own. Only fall back to the
        // adapter's declaration when the container has no encoder section at all.
        val visionBackends =
            encoderConstraint?.backends ?: adapterConstraint?.backends ?: emptySet()

        val textBackends =
            if (npuAux) textConstraint.backends + BackendType.NPU else textConstraint.backends
        val brand =
            when {
                artisanTensor -> NpuBrand.GOOGLE_TENSOR
                BackendType.NPU in textBackends && socName?.contains("tensor", true) == true ->
                    NpuBrand.GOOGLE_TENSOR
                else -> null
            }
        return ModelBackends(
            text = textBackends,
            vision = visionBackends,
            npuBrand = brand,
            socName = socName,
            visionEncoder = encoderConstraint?.backends,
            visionAdapter = adapterConstraint?.backends,
        )
    }

    private fun readItems(v: Vector): Map<String, String> {
        val out = HashMap<String, String>()
        for (i in 0 until v.count) {
            val kv = v.table(i) ?: continue
            val key = kv.string(0) ?: continue
            if (kv.u8(1) != UNION_STRING) continue
            val value = kv.table(2)?.string(0) ?: continue
            out[key] = value
        }
        return out
    }

    private data class ParsedConstraint(
        val backends: Set<BackendType>,
        val artisanTensor: Boolean,
    )

    private fun parseConstraint(raw: String): ParsedConstraint {
        if (raw.isBlank()) {
            // LiteRT-LM: an omitted constraint means CPU + GPU, CPU default.
            return ParsedConstraint(setOf(BackendType.CPU, BackendType.GPU), false)
        }
        val out = LinkedHashSet<BackendType>()
        var artisan = false
        for (token in raw.split(',')) {
            when (token.trim().lowercase()) {
                "cpu",
                "cpu_artisan" -> out += BackendType.CPU
                "gpu",
                "gpu_artisan" -> out += BackendType.GPU
                "npu" -> out += BackendType.NPU
                "google_tensor_artisan" -> {
                    out += BackendType.NPU
                    artisan = true
                }
            }
        }
        // An unparseable constraint is not evidence of acceleration.
        return ParsedConstraint(if (out.isEmpty()) setOf(BackendType.CPU) else out, artisan)
    }

    private class ModalityAccumulator(var present: Boolean, var constraint: String = "")

    /** Bounds-checked flatbuffer table accessor. Throws on malformed data; [read] catches it. */
    private class Table(private val b: ByteArray, val pos: Int) {
        private val vt: Int

        init {
            require(pos >= 0 && pos + 4 <= b.size) { "table out of bounds" }
            vt = pos - readI32(b, pos)
            require(vt >= 0 && vt + 4 <= b.size) { "vtable out of bounds" }
        }

        private fun field(index: Int): Int? {
            val vtSize = readU16(b, vt)
            val entry = vt + 4 + index * 2
            if (entry + 2 > vt + vtSize || entry + 2 > b.size) return null
            val off = readU16(b, entry)
            return if (off == 0) null else pos + off
        }

        fun u8(index: Int): Int? {
            val f = field(index) ?: return null
            return if (f < b.size) b[f].toInt() and 0xff else null
        }

        fun table(index: Int): Table? {
            val f = field(index) ?: return null
            if (f + 4 > b.size) return null
            val target = f + readU32(b, f)
            return if (target in 0 until b.size) Table(b, target) else null
        }

        fun string(index: Int): String? {
            val f = field(index) ?: return null
            if (f + 4 > b.size) return null
            val target = f + readU32(b, f)
            if (target + 4 > b.size) return null
            val len = readU32(b, target)
            if (len < 0 || len > 4096 || target + 4 + len > b.size) return null
            return String(b, target + 4, len, Charsets.UTF_8)
        }

        fun vector(index: Int): Vector? {
            val f = field(index) ?: return null
            if (f + 4 > b.size) return null
            val target = f + readU32(b, f)
            if (target + 4 > b.size) return null
            val count = readU32(b, target)
            if (count < 0 || count > 4096 || target + 4 + count * 4L > b.size) return null
            return Vector(b, target + 4, count)
        }
    }

    private class Vector(private val b: ByteArray, private val start: Int, val count: Int) {
        fun table(index: Int): Table? {
            if (index < 0 || index >= count) return null
            val p = start + index * 4
            if (p + 4 > b.size) return null
            val target = p + readU32(b, p)
            return if (target in 0 until b.size) Table(b, target) else null
        }
    }
}

private fun readU16(b: ByteArray, p: Int): Int =
    (b[p].toInt() and 0xff) or ((b[p + 1].toInt() and 0xff) shl 8)

private fun readI32(b: ByteArray, p: Int): Int =
    (b[p].toInt() and 0xff) or
        ((b[p + 1].toInt() and 0xff) shl 8) or
        ((b[p + 2].toInt() and 0xff) shl 16) or
        ((b[p + 3].toInt() and 0xff) shl 24)

private fun readU32(b: ByteArray, p: Int): Int = readI32(b, p)

private fun readU64(b: ByteArray, p: Int): Long =
    (readU32(b, p).toLong() and 0xffff_ffffL) or
        ((readU32(b, p + 4).toLong() and 0xffff_ffffL) shl 32)
