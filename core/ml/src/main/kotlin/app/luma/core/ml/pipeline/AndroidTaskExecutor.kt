package app.luma.core.ml.pipeline

import android.graphics.Bitmap
import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.api.DetectKind
import app.luma.core.ml.api.Detection
import app.luma.core.ml.api.Hint
import app.luma.core.ml.api.Mask
import app.luma.core.ml.api.MlResult
import app.luma.core.ml.api.MlTask
import app.luma.core.ml.api.Prompt
import app.luma.core.ml.api.Query
import app.luma.core.ml.api.RankedHits
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.api.Scope
import app.luma.core.ml.api.SegSession
import app.luma.core.ml.api.TextBlock
import app.luma.core.ml.api.TextLayout
import app.luma.core.ml.api.UnavailableReason
import app.luma.core.ml.api.Vector
import app.luma.core.ml.models.EmbeddingBackendResolver
import app.luma.core.ml.models.EmbeddingGemmaSlot
import app.luma.core.ml.models.EmbeddingModel
import app.luma.core.ml.models.EmbeddingQueryBusy
import app.luma.core.ml.models.EmbeddingRole
import app.luma.core.ml.models.FaceDetector
import app.luma.core.ml.models.ObjectDetector
import app.luma.core.ml.models.OcrTextDetector
import app.luma.core.ml.models.OcrTextRecognizer
import app.luma.core.ml.models.ResolvedBackend
import app.luma.core.ml.models.RfDetrNanoDetector
import app.luma.core.ml.models.Segmenter
import app.luma.core.ml.models.SlotIds
import app.luma.core.ml.models.SubjectMatte
import app.luma.core.ml.models.spaceFor
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.HintPlan
import app.luma.core.ml.scheduler.JobClass
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.LaneCost
import app.luma.core.ml.scheduler.ModelId
import app.luma.core.ml.scheduler.QuantumKind
import app.luma.core.ml.scheduler.QuantumScope
import app.luma.core.ml.scheduler.QuantumSpec
import app.luma.core.ml.scheduler.ResultKey
import app.luma.core.ml.scheduler.StreamId
import app.luma.core.ml.scheduler.TaskExecutor
import app.luma.core.ml.scheduler.TrimLevel
import app.luma.core.ml.space.MixedSpaceException
import app.luma.core.ml.space.SpaceGate
import app.luma.core.ml.space.SpacePausedException
import app.luma.core.ml.vector.VectorIndex
import app.luma.core.ml.vector.VectorSpaceIndex
import app.luma.core.model.NormBox
import app.luma.core.model.NormRect
import java.io.File
import java.nio.ByteBuffer

/** Calibration priors (ns) until the device profile has measurements (section 4.6). */
internal object Priors {
    const val MS = 1_000_000L
    const val DECODE = 25 * MS
    const val TEXT_GPU = 20 * MS
    const val TEXT_CPU = 45 * MS
    /**
     * NPU placeholders until a calibrated NPU profile exists. The cost model learns the real p95
     * after the first quanta; these only size the first admissions and must not be read as a claim.
     */
    const val TEXT_NPU = 18 * MS
    const val IMAGE_GPU = 120 * MS
    const val IMAGE_NPU = 90 * MS
    const val IMAGE_CPU = 175 * MS
    const val SCAN = 8 * MS
    const val DETECT = 18 * MS
    const val FACE_DETECT = 10 * MS

    /**
     * ArcFace R50 @ 112x112 on four big-core threads. Provisional until the on-device measurement
     * recorded in `docs/features/people.md`; the cost model learns the real p95 after the first
     * quanta, so this only sizes the first admissions.
     */
    const val FACE_EMBED = 40 * MS
    const val SEG_ENCODE = 450 * MS
    const val SEG_DECODE = 30 * MS
    /**
     * ormbg (ISNet) on the GPU delegate. The card's 246 ms Pixel 8a invoke + readback plus our
     * resize/NCHW/upscale is ~360 ms wall; the ~1.5 s BiRefNet prior was ONNX CPU. GPU-resident
     * node count is documented, wall time on a G4 is still UNVERIFIED.
     */
    const val MATTE = 360 * MS

    /**
     * PP-OCRv6 Small on CPU. The model card measured 61.6 ms (det 640) and 4.7 ms (rec 320) medians
     * on a Samsung S26; these priors are deliberately larger and are not a claim for this device.
     */
    const val OCR_PRE = 30 * MS
    const val OCR_DET = 90 * MS
    const val OCR_POST = 25 * MS
    const val OCR_CROP = 3 * MS
    const val OCR_REC = 10 * MS
}

/**
 * The `:ml` process's [TaskExecutor]: every interactive task, each step a quantum on its calibrated
 * lane. Pixels never leave this process; masks return as buffers the transport moves through
 * SharedMemory.
 */
class AndroidTaskExecutor
internal constructor(
    private val images: ImageSource,
    private val refs: RefCache,
    private val semanticIndex: VectorSpaceIndex,
    private val faceIndex: VectorIndex?,
    private val slots: Map<ModelId, Any>,
    private val sessions: SegSessions = SegSessions(),
    /** Resolved text/vision backends; drives the accelerator lane preference. */
    private val backends: EmbeddingBackendResolver,
    /**
     * Detector input fitting. Defaults to the shipped stretch path; the debug hook can switch to
     * the letterbox experiment without rebuilding.
     */
    private val faceGeometry: () -> FaceDetectorGeometry = { FaceDetectorGeometry.Stretch },
    /** Space identity + guards. Null only in tests that exercise the executor without a corpus. */
    private val space: SpaceGate? = null,
) : TaskExecutor {
    private val queryCache =
        object : LinkedHashMap<String, Vector>(64, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, Vector>?
            ): Boolean = size > 512
        }

    private inline fun <reified T> slot(id: ModelId): T? = slots[id] as? T

    override fun resultKey(task: MlTask<*>): ResultKey? =
        when (task) {
            is MlTask.Detect -> ResultKey("detect:${task.asset.value}:${task.kind}")
            is MlTask.EmbedText -> ResultKey("text:${task.dims}:${task.text}")
            is MlTask.SegmentPrepare -> ResultKey("seg:${task.asset.value}")
            else -> null
        }

    override fun hintPlan(hint: Hint): HintPlan =
        when (hint) {
            Hint.SearchLikely -> {
                // The warm exists to make the *query* encode cheap, so it must open the text-only
                // engine; otherwise the hint pays for a vision engine that the query immediately
                // parks again.
                (slots[SlotIds.Semantic] as? EmbeddingModel)?.requestRole(EmbeddingRole.Query)
                HintPlan(
                    // Prepared is query-ready: it opens and compiles the GPU graph. Hot only adds
                    // the optional warm-up, and climbing to Hot on the GPU lane can hold that lane
                    // while the first C0 query waits for it. Stop at Prepared so the query encodes
                    // immediately.
                    warm = listOf(SlotIds.Semantic to ResidencyLevel.Prepared),
                    warmClass = JobClass.C1,
                )
            }
            is Hint.ViewerDwell ->
                HintPlan(speculative = listOf(MlTask.Detect(hint.asset, DetectKind.Objects)))
            is Hint.EditorLikely ->
                HintPlan(
                    warm = listOf(SlotIds.SegEncoder to ResidencyLevel.Prepared),
                    warmClass = JobClass.C1,
                )
            Hint.PeopleOpen ->
                HintPlan(
                    streamBoost =
                        mapOf(
                            StreamId(AnalysisDag.DETECT_FACES) to 4.0,
                            StreamId(AnalysisDag.EMBED_FACES) to 4.0,
                        )
                )
            Hint.WardrobeBuilder -> HintPlan.None
            Hint.MatteLikely ->
                HintPlan(
                    // Prepared opens and compiles the GPU graph; Hot would only add a warm-up that
                    // this slot does not implement. The caller's C1 bounded wait owns the rest.
                    warm = listOf(SlotIds.Matte to ResidencyLevel.Prepared),
                    warmClass = JobClass.C1,
                )
        }

    override suspend fun onForget(assets: List<AssetId>) {
        val ids = assets.map { it.value }
        semanticIndex.forget(ids)
        faceIndex?.forget(ids.flatMap { faceKeysOf(it) })
    }

    override suspend fun onHidden(assets: List<AssetId>, hidden: Boolean) {
        val ids = assets.map { it.value }
        semanticIndex.setHidden(ids, hidden)
        faceIndex?.setHidden(ids.flatMap { faceKeysOf(it) }, hidden)
    }

    override fun onTrim(level: TrimLevel) {
        sessions.clear()
        FloatPool.clear()
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <R> execute(
        scope: QuantumScope,
        task: MlTask<R>,
        emit: suspend (value: R, stage: Int) -> Unit,
    ): MlResult<R> =
        when (task) {
            is MlTask.EmbedText -> embedText(scope, task.text, task.dims) as MlResult<R>
            is MlTask.EmbedImage -> queryImage(scope, task) as MlResult<R>
            is MlTask.Search ->
                search(scope, task, emit as suspend (RankedHits, Int) -> Unit) as MlResult<R>
            is MlTask.Similar -> similar(scope, task) as MlResult<R>
            is MlTask.Detect -> detect(scope, task) as MlResult<R>
            is MlTask.SegmentPrepare -> segmentPrepare(scope, task.asset) as MlResult<R>
            is MlTask.SegmentPoint ->
                segmentPoint(scope, task, emit as suspend (Mask, Int) -> Unit) as MlResult<R>
            is MlTask.SubjectMatte -> matte(scope, task) as MlResult<R>
            is MlTask.Ocr -> ocr(scope, task.asset) as MlResult<R>
            is MlTask.Generate -> MlResult.Unavailable(UnavailableReason.NotSupported)
        }

    // ------------------------------------------------------------------ embeddings / search

    private fun textLanes(): List<LaneCost> {
        val backend = backends.plan.text
        return embeddingLanes(
            backend,
            Lane.CpuBig,
            when (backend) {
                ResolvedBackend.Npu -> Priors.TEXT_NPU
                ResolvedBackend.Gpu -> Priors.TEXT_GPU
                ResolvedBackend.Cpu -> Priors.TEXT_CPU
            },
        )
    }

    private fun imageLanes(): List<LaneCost> {
        val backend = backends.plan.vision
        return embeddingLanes(
            backend,
            Lane.CpuBig,
            when (backend) {
                ResolvedBackend.Npu -> Priors.IMAGE_NPU
                ResolvedBackend.Gpu -> Priors.IMAGE_GPU
                ResolvedBackend.Cpu -> Priors.IMAGE_CPU
            },
        )
    }

    private suspend fun embedText(scope: QuantumScope, text: String, dims: Int): MlResult<Vector> {
        val produced = backends.plan.spaceFor(EmbeddingRole.Query, vision = false, dims)
        // Refuse before paying an engine open: a query produced in another space (a CPU fallback
        // under a GPU corpus, or a rebuild that has not been published) is never ranked.
        if (!semanticAllowed(produced)) return MlResult.Unavailable(UnavailableReason.Rebuilding)
        val key = "${produced.marker()}|$dims:${text.trim()}"
        synchronized(queryCache) { queryCache[key] }
            ?.let {
                return MlResult.Ok(it)
            }
        val model =
            slot<EmbeddingModel>(SlotIds.Semantic)
                ?: return MlResult.Unavailable(UnavailableReason.NotSupported)
        model.requestRole(EmbeddingRole.Query)
        val lease =
            scope.acquire(SlotIds.Semantic, ResidencyLevel.Prepared)
                ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
        try {
            val started = System.nanoTime()
            // No outer monitor and no role switch: the slot takes its fair invoke mutex, preempting
            // an indexing batch at its next item boundary, and the query encodes on the same
            // engine.
            // It is bounded (EmbeddingGemmaSlot.QUERY_ENGINE_WAIT_MILLIS), so an indexing invoke
            // can
            // delay this query but never host it hostage.
            val raw =
                try {
                    scope.quantum(
                        QuantumSpec(
                            QuantumKind.Invoke,
                            textLanes(),
                            "embed.text",
                            costKey = "embed.text",
                        )
                    ) {
                        model.embedText(
                            EmbeddingGemmaSlot.QUERY_PREFIX + text.trim(),
                            EmbeddingRole.Query,
                        )
                    }
                } catch (busy: EmbeddingQueryBusy) {
                    android.util.Log.i(
                        "LumaSearch",
                        "text encode could not preempt indexing: ${busy.message}",
                    )
                    return MlResult.Unavailable(UnavailableReason.Throttled)
                }
            val v = Vector.truncateNormalized(raw, dims)
            android.util.Log.i(
                "LumaIndex",
                "embed.text role=Query backend=${backends.plan.text} " +
                    "ms=${(System.nanoTime() - started) / 1_000_000} dims=${v.dims}",
            )
            // The engine may have fallen back mid-invoke; the vector that came back is then not in
            // the space this query promised. Never cache or rank it.
            val executed = backends.plan.spaceFor(EmbeddingRole.Query, vision = false, dims)
            if (executed != produced || !semanticAllowed(executed))
                return MlResult.Unavailable(UnavailableReason.Rebuilding)
            synchronized(queryCache) { queryCache[key] = v }
            return MlResult.Ok(v)
        } finally {
            lease.close()
        }
    }

    /** True when [space] may be ranked right now; logs why not, once per refusal. */
    private fun semanticAllowed(request: app.luma.core.ml.space.VectorSpace): Boolean {
        val gate = space ?: return true
        return try {
            gate.requireSemantic(request)
            true
        } catch (mixed: MixedSpaceException) {
            android.util.Log.i("LumaSpace", "semantic refused: ${mixed.message}")
            false
        } catch (paused: SpacePausedException) {
            android.util.Log.i("LumaSpace", "semantic refused: ${paused.message}")
            false
        }
    }

    private suspend fun queryImage(scope: QuantumScope, task: MlTask.EmbedImage): MlResult<Vector> {
        val ref = refs.get(task.asset) ?: return MlResult.Unavailable(UnavailableReason.NotIndexed)
        return when (val result = embedImage(scope, ref, task.region)) {
            is MlResult.Ok ->
                MlResult.Ok(Vector.truncateNormalized(result.value.toFloatArray(), task.dims))
            is MlResult.Unavailable -> result
            is MlResult.Failed -> result
        }
    }

    private suspend fun embedImage(
        scope: QuantumScope,
        ref: AssetRef,
        region: NormRect?,
    ): MlResult<Vector> {
        val model =
            slot<EmbeddingModel>(SlotIds.Semantic)
                ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
        // A region crop is embedded by the query role, which now shares the corpus engine's shape,
        // so
        // its vector is in the same space as the corpus (see pinnedTo).
        model.requestRole(EmbeddingRole.Query)
        val bytes =
            try {
                scope.quantum(
                    QuantumSpec.single(
                        QuantumKind.Decode,
                        Lane.Decode,
                        Priors.DECODE,
                        "decode.embed",
                    )
                ) {
                    if (region == null) images.encodedForEmbedding(ref)
                    else cropEncoded(ref, region)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                // The source is gone, unreadable or not a decodable image: a fact about this photo,
                // not a runtime failure.
                android.util.Log.w(
                    "LumaIndex",
                    "query image decode failed type=${t.javaClass.simpleName}",
                )
                return MlResult.Unavailable(UnavailableReason.NotIndexed)
            }
        val lease =
            scope.acquire(SlotIds.Semantic)
                ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
        try {
            val raw =
                try {
                    scope.quantum(
                        QuantumSpec(
                            QuantumKind.Invoke,
                            imageLanes(),
                            "embed.image",
                            costKey = "embed.image.c0",
                        )
                    ) {
                        model.embedImage(bytes, EmbeddingRole.Query)
                    }
                } catch (busy: EmbeddingQueryBusy) {
                    android.util.Log.i(
                        "LumaIndex",
                        "image query could not preempt indexing: ${busy.message}",
                    )
                    return MlResult.Unavailable(UnavailableReason.Throttled)
                }
            val executed =
                backends.plan.spaceFor(EmbeddingRole.Query, vision = true, semanticIndex.dims)
            if (!semanticAllowed(executed))
                return MlResult.Unavailable(UnavailableReason.Rebuilding)
            return MlResult.Ok(Vector.truncateNormalized(raw, semanticIndex.dims))
        } finally {
            lease.close()
        }
    }

    private fun cropEncoded(ref: AssetRef, r: NormRect): ByteArray {
        val bmp = images.decode(ref, 1600)
        try {
            val x = ((r.cx - r.w / 2) * bmp.width).toInt().coerceIn(0, bmp.width - 1)
            val y = ((r.cy - r.h / 2) * bmp.height).toInt().coerceIn(0, bmp.height - 1)
            val w = (r.w * bmp.width).toInt().coerceIn(1, bmp.width - x)
            val h = (r.h * bmp.height).toInt().coerceIn(1, bmp.height - y)
            val crop = Bitmap.createBitmap(bmp, x, y, w, h)
            val out = java.io.ByteArrayOutputStream()
            crop.compress(Bitmap.CompressFormat.JPEG, 90, out)
            if (crop !== bmp) crop.recycle()
            return out.toByteArray()
        } finally {
            bmp.recycle()
        }
    }

    private suspend fun scan(
        scope: QuantumScope,
        q: FloatArray,
        sc: Scope,
        k: Int,
        exclude: Long,
        emit: (suspend (RankedHits, Int) -> Unit)?,
    ): RankedHits {
        var coarse: RankedHits? = null
        val hits =
            scope.quantum(
                QuantumSpec.single(
                    QuantumKind.Invoke,
                    Lane.CpuBig,
                    Priors.SCAN,
                    "search.scan",
                    costKey = "search.scan",
                )
            ) {
                semanticIndex.search(q, sc, k, exclude, onCoarse = { coarse = it })
            }
        coarse?.let { emit?.invoke(it, 1) }
        return hits
    }

    private suspend fun search(
        scope: QuantumScope,
        task: MlTask.Search,
        emit: suspend (RankedHits, Int) -> Unit,
    ): MlResult<RankedHits> {
        val (vector, exclude) =
            when (val q = task.query) {
                is Query.Text ->
                    when (val r = embedText(scope, q.text, semanticIndex.dims)) {
                        is MlResult.Ok -> r.value to Long.MIN_VALUE
                        is MlResult.Unavailable -> return r
                        is MlResult.Failed -> return r
                    }
                is Query.Embedding -> {
                    // A caller-supplied vector (cached chip) still has to be the active space's.
                    val produced =
                        backends.plan.spaceFor(
                            EmbeddingRole.Query,
                            vision = false,
                            dims = semanticIndex.dims,
                        )
                    if (!semanticAllowed(produced)) {
                        return MlResult.Unavailable(UnavailableReason.Rebuilding)
                    }
                    q.vector to Long.MIN_VALUE
                }
                is Query.Image -> {
                    // A stored whole-frame vector belongs to the **index** space; a region crop is
                    // embedded by the same engine shape the corpus uses, so it is produced in the
                    // same space and may be ranked against it.
                    val gateSpace =
                        if (q.region == null) space?.record()?.active
                        else backends.plan.spaceFor(EmbeddingRole.Query, true, semanticIndex.dims)
                    if (gateSpace != null && !semanticAllowed(gateSpace))
                        return MlResult.Unavailable(UnavailableReason.Rebuilding)
                    val stored =
                        if (q.region == null)
                            semanticIndex.activeVectorOf(q.asset.value)?.let {
                                Vector.truncateNormalized(it, semanticIndex.dims)
                            }
                        else null
                    val v: Vector =
                        stored
                            ?: run {
                                val ref =
                                    refs.get(q.asset)
                                        ?: return MlResult.Unavailable(UnavailableReason.NotIndexed)
                                when (val embedded = embedImage(scope, ref, q.region)) {
                                    is MlResult.Ok -> embedded.value
                                    is MlResult.Unavailable -> return embedded
                                    is MlResult.Failed -> return embedded
                                }
                            }
                    v to q.asset.value
                }
            }
        val active = space?.record()?.active
        if (active != null) {
            // The mmap index must be the published space too; a stale header (a crashed migration,
            // a rollback) refuses the scan instead of ranking two corpora together.
            try {
                semanticIndex.requireSpace(active)
            } catch (mixed: MixedSpaceException) {
                android.util.Log.i("LumaSpace", "scan refused: ${mixed.message}")
                return MlResult.Unavailable(UnavailableReason.Rebuilding)
            }
        }
        val q = FloatArray(semanticIndex.dims).also { vector.copyInto(it) }
        return MlResult.Ok(scan(scope, q, task.scope, task.k, exclude, emit))
    }

    private suspend fun similar(scope: QuantumScope, task: MlTask.Similar): MlResult<RankedHits> {
        val gateSpace =
            if (task.region == null) space?.record()?.active
            else backends.plan.spaceFor(EmbeddingRole.Query, vision = true, semanticIndex.dims)
        if (gateSpace != null && !semanticAllowed(gateSpace)) {
            return MlResult.Unavailable(UnavailableReason.Rebuilding)
        }
        // Indexed photo, whole frame: a vector lookup, zero inference (section 10.1). An unindexed
        // photo or a region is encoded now with the query role; "find similar" never refuses just
        // because this particular photo has not been learned yet.
        val stored =
            if (task.region == null)
                semanticIndex.activeVectorOf(task.asset.value)?.let {
                    Vector.truncateNormalized(it, semanticIndex.dims)
                }
            else null
        val v: Vector =
            stored
                ?: run {
                    val ref =
                        refs.get(task.asset)
                            ?: return MlResult.Unavailable(UnavailableReason.NotIndexed)
                    when (val embedded = embedImage(scope, ref, task.region)) {
                        is MlResult.Ok -> embedded.value
                        is MlResult.Unavailable -> return embedded
                        is MlResult.Failed -> return embedded
                    }
                }
        val active = space?.record()?.active
        if (active != null) {
            try {
                semanticIndex.requireSpace(active)
            } catch (mixed: MixedSpaceException) {
                android.util.Log.i("LumaSpace", "similar refused: ${mixed.message}")
                return MlResult.Unavailable(UnavailableReason.Rebuilding)
            }
        }
        val q = FloatArray(semanticIndex.dims).also { v.copyInto(it) }
        return MlResult.Ok(scan(scope, q, task.scope, 200, task.asset.value, null))
    }

    // ------------------------------------------------------------------ detection

    private suspend fun detect(
        scope: QuantumScope,
        task: MlTask.Detect,
    ): MlResult<List<Detection>> {
        val ref = refs.get(task.asset) ?: return MlResult.Unavailable(UnavailableReason.OutOfScope)
        return when (task.kind) {
            DetectKind.Objects -> {
                val det =
                    slot<ObjectDetector>(SlotIds.Objects)
                        ?: return MlResult.Unavailable(UnavailableReason.NotSupported)
                val size = det.inputSize
                val rfDetr = det is RfDetrNanoDetector
                val input = FloatPool.take(size * size * 3)
                try {
                    val letterbox =
                        scope.quantum(
                            QuantumSpec.single(
                                QuantumKind.Decode,
                                Lane.Decode,
                                Priors.DECODE,
                                "decode.detect",
                            )
                        ) {
                            val bmp = images.decode(ref, size)
                            try {
                                if (rfDetr) {
                                    (det as RfDetrNanoDetector).preprocess(bmp, input)
                                    null
                                } else Tensors.letterboxRgb01(bmp, size, input)
                            } finally {
                                bmp.recycle()
                            }
                        }
                    val lease =
                        scope.acquire(SlotIds.Objects)
                            ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
                    val raw =
                        try {
                            scope.quantum(
                                QuantumSpec(
                                    QuantumKind.Invoke,
                                    listOf(
                                        LaneCost(Lane.CpuBig, Priors.DETECT),
                                        LaneCost(Lane.CpuLittle, Priors.DETECT * 2),
                                    ),
                                    "detect.obj",
                                    costKey = "detect.obj",
                                )
                            ) {
                                synchronized(det) { det.detect(input) }
                            }
                        } finally {
                            lease.close()
                        }
                    MlResult.Ok(
                        raw.map {
                            val b =
                                if (rfDetr)
                                    NormBox(
                                        it.x1 / size,
                                        it.y1 / size,
                                        it.x2 / size,
                                        it.y2 / size,
                                    )
                                else
                                    NormBox(
                                        letterbox!!.normX(it.x1),
                                        letterbox.normY(it.y1),
                                        letterbox.normX(it.x2),
                                        letterbox.normY(it.y2),
                                    )
                            Detection(b, CocoLabels.of(it.classId), it.classId, it.score)
                        }
                    )
                } finally {
                    FloatPool.give(input)
                }
            }
            DetectKind.Faces -> {
                val faces =
                    detectFaces(scope, ref)
                        ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
                MlResult.Ok(
                    faces.map { f ->
                        Detection(
                            NormBox(f.box[0], f.box[1], f.box[2], f.box[3]),
                            "face",
                            0,
                            f.score,
                            f.landmarks.toList(),
                        )
                    }
                )
            }
            DetectKind.Garments -> MlResult.Unavailable(UnavailableReason.NotSupported)
        }
    }

    /**
     * YuNet on a 640 input; results normalized to the displayed image.
     * [FaceDetectorGeometry.Stretch] is the shipped path; [FaceDetectorGeometry.Letterbox]
     * preserves aspect and is an experiment. Both feed the same normalized output contract, so
     * downstream alignment does not change.
     */
    internal suspend fun detectFaces(scope: QuantumScope, ref: AssetRef): List<StoredFace>? {
        val det = slot<FaceDetector>(SlotIds.Faces) ?: return null
        val size = det.inputSize
        val input = FloatPool.take(3 * size * size)
        val dump = FaceStageDump.matches(ref.id.value)
        try {
            var mapping: Letterbox? = null
            scope.quantum(
                QuantumSpec.single(QuantumKind.Decode, Lane.Decode, Priors.DECODE, "decode.face")
            ) {
                val bmp = images.decode(ref, 1280)
                try {
                    dump?.let { FaceStageDump.writePpm(File(it.dir, "decoded.ppm"), bmp) }
                    if (faceGeometry() == FaceDetectorGeometry.Letterbox) {
                        mapping = Tensors.letterboxBgr255(bmp, size, input)
                    } else {
                        Tensors.nchw(
                            bmp,
                            size,
                            input,
                            Tensors.ZERO,
                            Tensors.ONE,
                            bgr = true,
                            raw255 = true,
                        )
                    }
                } finally {
                    bmp.recycle()
                }
            }
            dump?.let {
                FaceStageDump.writeFloats(File(it.dir, "detector.f32"), input)
                FaceStageDump.writeText(
                    File(it.dir, "detector.txt"),
                    "size=$size geometry=${faceGeometry()} layout=NCHW BGR 0..255 " +
                        "bytes=${input.size * 4} le=true\n",
                )
            }
            val lease = scope.acquire(SlotIds.Faces) ?: return null
            val raw =
                try {
                    scope.quantum(
                        QuantumSpec.single(
                            QuantumKind.Invoke,
                            Lane.CpuLittle,
                            Priors.FACE_DETECT,
                            "detect.face",
                            costKey = "detect.face",
                        )
                    ) {
                        synchronized(det) { det.detect(input) }
                    }
                } finally {
                    lease.close()
                }
            val lb = mapping
            val s = size.toFloat()
            fun nx(x: Float): Float = lb?.normX(x) ?: (x / s).coerceIn(0f, 1f)
            fun ny(y: Float): Float = lb?.normY(y) ?: (y / s).coerceIn(0f, 1f)
            val stored = raw.map { f ->
                StoredFace(
                    floatArrayOf(nx(f.x), ny(f.y), nx(f.x + f.w), ny(f.y + f.h)),
                    FloatArray(10) { i ->
                        if (i % 2 == 0) nx(f.landmarks[i]) else ny(f.landmarks[i])
                    },
                    f.score,
                )
            }
            if (raw.isEmpty()) FaceStageDump.pending = null
            dump?.let { request ->
                val largest = raw.indices.maxByOrNull { raw[it].w * raw[it].h }
                if (largest != null) {
                    val face = raw[largest]
                    val mapped = stored[largest]
                    FaceStageDump.writeText(
                        File(request.dir, "landmarks.txt"),
                        buildString {
                            appendLine(
                                "size=$size geometry=${faceGeometry()} " +
                                    "srcW=${lb?.srcW ?: 0} srcH=${lb?.srcH ?: 0} " +
                                    "scale=${lb?.scale ?: (s)} padX=${lb?.padX ?: 0f} " +
                                    "padY=${lb?.padY ?: 0f}"
                            )
                            appendLine("largestIndex=$largest")
                            appendLine("score=${face.score}")
                            appendLine("rawBox=${face.x},${face.y},${face.w},${face.h}")
                            appendLine("rawLandmarks=${face.landmarks.joinToString(",")}")
                            appendLine("mappedBox=${mapped.box.joinToString(",")}")
                            appendLine("mappedLandmarks=${mapped.landmarks.joinToString(",")}")
                        },
                    )
                }
            }
            return stored
        } finally {
            FloatPool.give(input)
        }
    }

    // ------------------------------------------------------------------ segmentation

    private fun segmenter(): Pair<ModelId, Segmenter>? {
        slot<Segmenter>(SlotIds.SegEncoder)?.let {
            return SlotIds.SegEncoder to it
        }
        slot<Segmenter>(SlotIds.SegLowEnd)?.let {
            return SlotIds.SegLowEnd to it
        }
        return null
    }

    private suspend fun segmentPrepare(scope: QuantumScope, asset: AssetId): MlResult<SegSession> {
        val ref = refs.get(asset) ?: return MlResult.Unavailable(UnavailableReason.OutOfScope)
        sessions.find(asset.value, ref.revision)?.let {
            return MlResult.Ok(SegSession(it.id, asset, ref.revision, it.width, it.height))
        }
        val candidates =
            listOfNotNull(
                slot<Segmenter>(SlotIds.SegEncoder)?.let { SlotIds.SegEncoder to it },
                slot<Segmenter>(SlotIds.SegLowEnd)?.let { SlotIds.SegLowEnd to it },
            )
        var loadFailed = false
        for ((id, seg) in candidates) {
            val lease =
                try {
                    scope.acquire(id)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    loadFailed = true
                    android.util.Log.w(
                        "LumaCutout",
                        "segmenter load failed model=${id.value}",
                        failure,
                    )
                    null
                } ?: continue
            try {
                val size = seg.inputSize
                val input = FloatArray(3 * size * size)
                val lowEnd = id == SlotIds.SegLowEnd
                scope.quantum(
                    QuantumSpec.single(QuantumKind.Decode, Lane.Decode, Priors.DECODE, "decode.seg")
                ) {
                    val bmp = images.decode(ref, size)
                    try {
                        if (lowEnd) Tensors.nchw(bmp, size, input, Tensors.ZERO, Tensors.ONE)
                        else
                            Tensors.nchw(
                                bmp,
                                size,
                                input,
                                Tensors.IMAGENET_MEAN,
                                Tensors.IMAGENET_STD,
                            )
                    } finally {
                        bmp.recycle()
                    }
                }
                val emb =
                    scope.quantum(
                        QuantumSpec.single(
                            QuantumKind.InvokeSegment,
                            Lane.CpuBig,
                            Priors.SEG_ENCODE,
                            "seg.encode",
                            costKey = "seg.encode.${id.value}",
                        )
                    ) {
                        synchronized(seg) { seg.encode(input) }
                    }
                val e = sessions.put(asset.value, ref.revision, emb, ref.width, ref.height, lowEnd)
                return MlResult.Ok(SegSession(e.id, asset, ref.revision, ref.width, ref.height))
            } finally {
                lease.close()
            }
        }
        return if (loadFailed)
            MlResult.Failed(
                app.luma.core.ml.api.MlError(
                    app.luma.core.ml.api.MlError.Code.Backend,
                    "Unable to load a cutout model",
                )
            )
        else MlResult.Unavailable(UnavailableReason.ModelAbsent)
    }

    private suspend fun segmentPoint(
        scope: QuantumScope,
        task: MlTask.SegmentPoint,
        emit: suspend (Mask, Int) -> Unit,
    ): MlResult<Mask> {
        val entry =
            sessions.get(task.session.id)
                ?: return MlResult.Unavailable(UnavailableReason.NotIndexed)
        val (id, seg) =
            (if (entry.lowEnd) slot<Segmenter>(SlotIds.SegLowEnd)?.let { SlotIds.SegLowEnd to it }
            else segmenter()) ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
        val size = seg.inputSize.toFloat()
        val pts = ArrayList<Float>()
        val labels = ArrayList<Int>()
        for (p in task.prompts) {
            when (p) {
                is Prompt.Point -> {
                    pts += p.x * size
                    pts += p.y * size
                    labels += if (p.positive) 1 else 0
                }
                is Prompt.Box -> {
                    pts += p.box.left * size
                    pts += p.box.top * size
                    labels += 2
                    pts += p.box.right * size
                    pts += p.box.bottom * size
                    labels += 3
                }
            }
        }
        val lease = scope.acquire(id) ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
        val out =
            try {
                scope.quantum(
                    QuantumSpec.single(
                        QuantumKind.Invoke,
                        Lane.CpuBig,
                        Priors.SEG_DECODE,
                        "seg.decode",
                        costKey = "seg.decode.${id.value}",
                    )
                ) {
                    synchronized(seg) {
                        seg.decode(entry.embedding, pts.toFloatArray(), labels.toIntArray())
                    }
                }
            } finally {
                lease.close()
            }
        // Anytime partial: the low-res logits as a mask in about one frame.
        emit(maskOf(out.logits, out.size, out.size, out.size, out.score, lowRes = true), 1)
        val side = 1024
        return MlResult.Ok(maskOf(out.logits, out.size, side, side, out.score, lowRes = false))
    }

    /** Bilinear upsample of [logits] ([src]^2) to [w] x [h], threshold at 0 with a soft edge. */
    private fun maskOf(
        logits: FloatArray,
        src: Int,
        w: Int,
        h: Int,
        score: Float,
        lowRes: Boolean,
    ): Mask {
        val buf = ByteBuffer.allocateDirect(w * h)
        val sx = src.toFloat() / w
        val sy = src.toFloat() / h
        for (y in 0 until h) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, src - 1f)
            val y0 = fy.toInt()
            val y1 = minOf(y0 + 1, src - 1)
            val ty = fy - y0
            for (x in 0 until w) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, src - 1f)
                val x0 = fx.toInt()
                val x1 = minOf(x0 + 1, src - 1)
                val tx = fx - x0
                val v =
                    (logits[y0 * src + x0] * (1 - tx) + logits[y0 * src + x1] * tx) * (1 - ty) +
                        (logits[y1 * src + x0] * (1 - tx) + logits[y1 * src + x1] * tx) * ty
                buf.put((app.luma.core.ml.models.Geometry.sigmoid(v * 4f) * 255f).toInt().toByte())
            }
        }
        buf.flip()
        return Mask(w, h, buf, score, lowRes)
    }

    private suspend fun matte(scope: QuantumScope, task: MlTask.SubjectMatte): MlResult<Mask> {
        val m =
            slot<SubjectMatte>(SlotIds.Matte)
                ?: return MlResult.Unavailable(UnavailableReason.NotSupported)
        val ref = refs.get(task.asset) ?: return MlResult.Unavailable(UnavailableReason.OutOfScope)
        val size = m.inputSize
        val input = FloatArray(3 * size * size)
        scope.quantum(
            QuantumSpec.single(QuantumKind.Decode, Lane.Decode, Priors.DECODE, "decode.matte")
        ) {
            val bmp = images.decode(ref, size)
            try {
                // ormbg: RGB, x/255, no mean/std (model card). The old ImageNet transform was
                // BiRefNet's and would feed ormbg an out-of-distribution input.
                Tensors.nchw(bmp, size, input, Tensors.ZERO, Tensors.ONE)
            } finally {
                bmp.recycle()
            }
        }
        val lease =
            scope.acquire(SlotIds.Matte)
                ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
        val alpha =
            try {
                scope.quantum(
                    QuantumSpec.single(
                        QuantumKind.InvokeSegment,
                        Lane.Gpu,
                        Priors.MATTE,
                        "matte",
                        costKey = "matte",
                    )
                ) {
                    synchronized(m) { m.matte(input) }
                }
            } finally {
                lease.close()
            }
        val buf = ByteBuffer.allocateDirect(size * size)
        val r = task.region
        for (y in 0 until size) for (x in 0 until size) {
            var a = alpha[y * size + x]
            if (r != null) {
                val nx = x / size.toFloat()
                val ny = y / size.toFloat()
                if (
                    nx < r.cx - r.w / 2 ||
                        nx > r.cx + r.w / 2 ||
                        ny < r.cy - r.h / 2 ||
                        ny > r.cy + r.h / 2
                )
                    a = 0f
            }
            buf.put((a * 255f).toInt().coerceIn(0, 255).toByte())
        }
        buf.flip()
        return MlResult.Ok(Mask(size, size, buf, 1f, lowRes = false))
    }

    // ------------------------------------------------------------------ text in photos

    /**
     * One-photo OCR for the Viewer: the same pipeline as the bulk `ocr.latin` node, returned as
     * [TextLayout] blocks (decoded text, normalized axis-aligned box, mean CTC confidence).
     *
     * `NotSupported` only when a slot is not registered on this build; a registered slot whose
     * weights are not on disk is `ModelAbsent`. The scripts set is ignored on purpose: PP-OCRv6 is
     * one multi-script vocabulary, so asking for a subset cannot narrow the model.
     */
    private suspend fun ocr(scope: QuantumScope, asset: AssetId): MlResult<TextLayout> {
        val ref = refs.get(asset) ?: return MlResult.Unavailable(UnavailableReason.OutOfScope)
        val detector =
            slot<OcrTextDetector>(SlotIds.OcrDet)
                ?: return MlResult.Unavailable(UnavailableReason.NotSupported)
        val recognizer =
            slot<OcrTextRecognizer>(SlotIds.OcrRec)
                ?: return MlResult.Unavailable(UnavailableReason.NotSupported)
        val detectorLease =
            scope.acquire(SlotIds.OcrDet)
                ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
        try {
            val recognizerLease =
                scope.acquire(SlotIds.OcrRec)
                    ?: return MlResult.Unavailable(UnavailableReason.ModelAbsent)
            try {
                val bitmap =
                    scope.quantum(
                        QuantumSpec.single(
                            QuantumKind.Decode,
                            Lane.Decode,
                            Priors.DECODE * 2,
                            "decode.ocr",
                        )
                    ) {
                        images.decode(ref, OCR_MAX_SIDE)
                    }
                val result =
                    try {
                        OcrEngine(detector, recognizer).run(scope, bitmap)
                    } finally {
                        bitmap.recycle()
                    }
                return MlResult.Ok(
                    TextLayout(
                        blocks =
                            result.lines.map { line ->
                                TextBlock(line.text, line.box(), line.confidence)
                            },
                        complete = true,
                    )
                )
            } finally {
                recognizerLease.close()
            }
        } finally {
            detectorLease.close()
        }
    }

    companion object {
        /** Face-index row key: asset id in the high bits, face index in the low 8 bits. */
        fun faceKey(asset: Long, index: Int): Long = (asset shl 8) or (index.toLong() and 0xff)

        fun faceKeysOf(asset: Long): List<Long> = List(MAX_FACES) { faceKey(asset, it) }

        const val MAX_FACES = 32

        /** Interactive OCR decode cap: enough for screenshot text, bounded for the heap. */
        const val OCR_MAX_SIDE = 1280
    }
}

/** COCO-80 labels for YOLO26 class ids (static strings). */
internal object CocoLabels {
    private val names =
        ("person,bicycle,car,motorcycle,airplane,bus,train,truck,boat,traffic light,fire hydrant,stop sign," +
                "parking meter,bench,bird,cat,dog,horse,sheep,cow,elephant,bear,zebra,giraffe,backpack,umbrella,handbag," +
                "tie,suitcase,frisbee,skis,snowboard,sports ball,kite,baseball bat,baseball glove,skateboard,surfboard," +
                "tennis racket,bottle,wine glass,cup,fork,knife,spoon,bowl,banana,apple,sandwich,orange,broccoli,carrot," +
                "hot dog,pizza,donut,cake,chair,couch,potted plant,bed,dining table,toilet,tv,laptop,mouse,remote," +
                "keyboard,cell phone,microwave,oven,toaster,sink,refrigerator,book,clock,vase,scissors,teddy bear," +
                "hair drier,toothbrush")
            .split(',')

    fun of(id: Int): String = names.getOrElse(id) { "object" }
}
