package app.luma.core.ml.pipeline

import android.graphics.Bitmap
import app.luma.core.ml.api.InteractiveWork
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.models.EmbeddingBackendResolver
import app.luma.core.ml.models.EmbeddingGemmaSlot
import app.luma.core.ml.models.EmbeddingInvokeTimeout
import app.luma.core.ml.models.EmbeddingModel
import app.luma.core.ml.models.EmbeddingRole
import app.luma.core.ml.models.FaceEmbedder
import app.luma.core.ml.models.ObjectDetector
import app.luma.core.ml.models.ResolvedBackend
import app.luma.core.ml.models.SlotIds
import app.luma.core.ml.models.spaceFor
import app.luma.core.ml.scheduler.AnalysisDag
import app.luma.core.ml.scheduler.BulkNodeExecutor
import app.luma.core.ml.scheduler.BulkOutcome
import app.luma.core.ml.scheduler.CheckpointRequested
import app.luma.core.ml.scheduler.ClaimedItem
import app.luma.core.ml.scheduler.CostModel
import app.luma.core.ml.scheduler.CpuStages
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.LaneCost
import app.luma.core.ml.scheduler.NodeKeys
import app.luma.core.ml.scheduler.NodeOutput
import app.luma.core.ml.scheduler.QuantumKind
import app.luma.core.ml.scheduler.QuantumScope
import app.luma.core.ml.scheduler.QuantumSpec
import app.luma.core.ml.scheduler.SkipReasons
import app.luma.core.ml.scheduler.prefetchEach
import app.luma.core.ml.space.MixedSpaceException
import app.luma.core.ml.space.SpaceGate
import app.luma.core.ml.space.SpacePausedException
import app.luma.core.ml.space.SpaceState
import app.luma.core.ml.vector.VectorIndex
import app.luma.core.ml.vector.VectorSpaceIndex
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException

internal fun digestOf(block: (MessageDigest) -> Unit): String {
    val md = MessageDigest.getInstance("SHA-256")
    block(md)
    return NodeKeys.hex(md.digest(), 12)
}

/**
 * Per-item failure isolation: one unreadable photo fails alone; cancellation (supersession,
 * checkpoint, process stop) always propagates so the runtime releases the leases.
 */
internal inline fun outcome(item: ClaimedItem, block: () -> BulkOutcome): BulkOutcome =
    try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: CheckpointRequested) {
        // A priority yield is not this item's failure: release the batch, do not burn an attempt.
        throw e
    } catch (e: OutOfMemoryError) {
        FloatPool.clear()
        throw CheckpointRequested(30_000L)
    } catch (e: Exception) {
        BulkOutcome.Fail(item.fp, crashAttributed = false, message = e.javaClass.simpleName)
    }

/**
 * embed.image: grid-thumbnail bytes (decode lane) -> EmbeddingGemma vision (one invoke per quantum;
 * LiteRT-LM takes one image per call) -> 256-D int8 + sign bits appended to the index WAL, fsynced
 * once per batch before the runtime commits the ledger.
 *
 * The vision invoke exceeds the 30 ms Still cap on the supported GPU/CPU paths, so in the
 * foreground this node only runs where calibration measured it under the cap (NPU builds);
 * otherwise it waits for a WorkManager / Finish-now window, exactly as section 1.4 prescribes. Each
 * invoke requests only its live backend's lane: CPU admission must never bypass GPU/NPU governor
 * restrictions.
 */
class EmbedImageExecutor
internal constructor(
    private val images: ImageSource,
    private val model: EmbeddingModel,
    private val index: VectorSpaceIndex,
    private val costs: CostModel,
    private val flight: app.luma.core.ml.service.FlightRecorder?,
    private val backends: EmbeddingBackendResolver,
    /** Space identity + guards; null only in tests that exercise the executor without a corpus. */
    private val space: SpaceGate? = null,
) : BulkNodeExecutor {
    override val node: String = AnalysisDag.EMBED_IMAGE

    @Volatile private var textProbe: FloatArray? = null

    private fun itemNanos(): Long =
        costs.p95(
            "embed.image.bulk",
            when (backends.plan.vision) {
                ResolvedBackend.Npu -> Priors.IMAGE_NPU
                ResolvedBackend.Gpu -> Priors.IMAGE_GPU
                ResolvedBackend.Cpu -> Priors.IMAGE_CPU
            },
        )

    private fun visionLanes(): List<LaneCost> =
        embeddingLanes(backends.plan.vision, Lane.CpuLittle, itemNanos())

    private fun textLanes(): List<LaneCost> {
        val backend = backends.plan.text
        return embeddingLanes(
            backend,
            Lane.CpuLittle,
            when (backend) {
                ResolvedBackend.Npu -> Priors.TEXT_NPU
                ResolvedBackend.Gpu -> Priors.TEXT_GPU
                ResolvedBackend.Cpu -> Priors.TEXT_CPU
            },
        )
    }

    override fun predictedNanos(batch: Int): Long = itemNanos() * batch

    override suspend fun run(scope: QuantumScope, items: List<ClaimedItem>): List<BulkOutcome> {
        // A paused space claims nothing: release the batch, wait, and let the loop retry later. The
        // rows stay Queued (no attempt is burned) and nothing is appended on another backend.
        if (space?.state() == SpaceState.Paused) {
            kotlinx.coroutines.delay(SPACE_PAUSED_BACKOFF_MILLIS)
            throw CheckpointRequested()
        }
        // Role first: the residency open must build the index engine, not a query-only one.
        model.requestRole(EmbeddingRole.Index)
        // A query that is already waiting is served before this batch costs anything. The batch is
        // already claimed here, so this only decides whether to start it now or after the encode.
        // The model slot sees a query only once it reaches the engine. InteractiveWork is set
        // earlier, while the C0 request is still waiting for admission, so the item loop stands
        // down before the next invoke instead of making the query wait out the batch.
        val q =
            QueryYield(queryWaiting = { InteractiveWork.isActive || model.queryWaiting() })
        q.awaitClear("embed.image")
        android.util.Log.i("LumaIndex", "EmbedImage.run items=${items.size}")
        // Prepared (engine open), never Hot (warm-up paid): the warm-up ladder is an optimization
        // a tight memory budget may refuse for whole windows — on 18 November the drain parked
        // with the engine open, because `acquire` defaulted to Hot and the last 87 MB step was
        // `no-victim` under a 2 MB budget. Invokes run fine on a Prepared engine; the first one
        // pays the vision setup the warm-up would have paid.
        val lease =
            scope.acquire(SlotIds.Semantic, ResidencyLevel.Prepared)
                ?: return items.map {
                    android.util.Log.w("LumaIndex", "EmbedImage no lease -> skip ${it.fp.hex}")
                    BulkOutcome.Skip(it.fp, SkipReasons.MODEL_ABSENT)
                }
        android.util.Log.i("LumaIndex", "EmbedImage lease acquired")
        try {
            val probe =
                try {
                    textProbe ?: computeProbe(scope).also { textProbe = it }
                } catch (t: EmbeddingInvokeTimeout) {
                    // The engine watchdog fired. This is not the asset's fault: release the batch
                    // (no attempt is burned) and let the loop retry once the engine is on CPU.
                    throw CheckpointRequested()
                } catch (t: IllegalStateException) {
                    // A residency step-down (or the debug bake-off) closed the engine between the
                    // lease and the invoke. Transient, not a bad image: release instead of failing
                    // the row permanently (200 rows were lost this way on 12 November).
                    if (t.message?.contains("not prepared") == true) throw CheckpointRequested()
                    throw t
                }
            val out = ArrayList<BulkOutcome>(items.size)
            prefetchEach(
                items,
                decode = { item -> decodeForEmbedding(scope, item) },
                // The preemption boundary. An item that never starts is never appended: the runtime
                // releases it and the ledger re-claims it after the query is done. An item whose
                // invoke already ran is persisted and kept ΓÇö cheaper and safer than discarding
                // it.
                stop = { q.stopBeforeItem(items.size) },
            ) { _, item, decoded ->
                val itemStart = System.nanoTime()
                out +=
                    outcome(item) {
                        val bytes = decoded.getOrThrow()
                        val lanes = visionLanes()
                        val raw =
                            try {
                                scope.quantum(
                                    QuantumSpec(
                                        QuantumKind.Invoke,
                                        lanes,
                                        "embed.image",
                                        costKey = "embed.image.bulk",
                                    )
                                ) {
                                    flight?.mark(item.fp.hex, "embed.image")
                                    android.util.Log.i(
                                        "LumaIndex",
                                        "EmbedImage invoke ${item.asset.id.value}",
                                    )
                                    val started = System.nanoTime()
                                    // No outer monitor: the slot owns the one fair invoke mutex, so
                                    // a
                                    // query queues behind an in-flight invoke on a fair lock
                                    // instead
                                    // of an unspecified JVM monitor.
                                    val v = model.embedImage(bytes, EmbeddingRole.Index)
                                    CpuStages.record(
                                        "embed.image.invoke",
                                        System.nanoTime() - started,
                                    )
                                    v.also {
                                        android.util.Log.i(
                                            "LumaIndex",
                                            "EmbedImage done ${item.asset.id.value} " +
                                                "dims=${it.size}",
                                        )
                                        flight?.clear()
                                    }
                                }
                            } catch (t: EmbeddingInvokeTimeout) {
                                throw CheckpointRequested()
                            } catch (t: IllegalStateException) {
                                if (t.message?.contains("not prepared") == true)
                                    throw CheckpointRequested()
                                throw t
                            }
                        val appendStart = System.nanoTime()
                        val v =
                            app.luma.core.ml.api.Vector.truncateNormalized(raw, index.dims)
                                .toFloatArray()
                        // Recompute the space *after* the invoke: a mid-batch accelerator fallback
                        // changes the live plan, and a CPU vector must never be tagged with the
                        // GPU space it was promised for.
                        val produced =
                            try {
                                space?.let { gate ->
                                    backends.plan
                                        .spaceFor(EmbeddingRole.Index, vision = true, index.dims)
                                        .also { gate.requireAppend(it) }
                                }
                            } catch (paused: SpacePausedException) {
                                throw CheckpointRequested()
                            } catch (mixed: MixedSpaceException) {
                                // The live plan no longer produces the write space (a CPU fallback,
                                // or a backend preference that disagrees with the active corpus).
                                // Pause durably and release the batch; never fail the asset.
                                space?.pause()
                                android.util.Log.w(
                                    "LumaBackend",
                                    "embed.image space mismatch; space paused: ${mixed.message}",
                                )
                                throw CheckpointRequested()
                            }
                        val seq =
                            try {
                                index.append(item.assetIds, v, produced)
                            } catch (mixed: MixedSpaceException) {
                                // The index header belongs to another space. Pause durably and
                                // release the batch; never write into a corpus we cannot produce.
                                space?.pause()
                                android.util.Log.w(
                                    "LumaBackend",
                                    "embed.image refusing a mixed append; space paused: " +
                                        mixed.message,
                                )
                                throw CheckpointRequested()
                            }
                        var cos = 0f
                        for (d in v.indices) cos += v[d] * probe[d]
                        val texty =
                            item.asset.isScreenshot ||
                                item.asset.likelyText ||
                                cos > TEXT_PROBE_THRESHOLD
                        val digest = digestOf { md ->
                            for (x in v) md.update((x * 127f).toInt().toByte())
                        }
                        CpuStages.record("embed.image.append", System.nanoTime() - appendStart)
                        BulkOutcome.Done(
                            item.fp,
                            NodeOutput(
                                seq,
                                digest,
                                mapOf(AnalysisDag.FACT_TEXTY to if (texty) 1 else 0),
                            ),
                        )
                    }
                CpuStages.record("embed.image.item", System.nanoTime() - itemStart)
            }
            // WAL before commit: one fsync per batch. A batch that yielded still flushes what it
            // appended, so the ledger commit that follows covers exactly the durable rows.
            scope.quantum(
                QuantumSpec.single(QuantumKind.Commit, Lane.Decode, 3_000_000L, "vec.flush")
            ) {
                index.flush()
            }
            if (q.yielded) {
                android.util.Log.i(
                    "LumaIndex",
                    "EmbedImage yielded after ${out.size}/${items.size} items; " +
                        "${items.size - out.size} stay pending",
                )
            }
            return out
        } finally {
            lease.close()
        }
    }

    /**
     * One bounded Decode-lane quantum for one asset: grid-thumbnail bytes when present, else a
     * 512-px JPEG re-encode. Issued one item ahead of the invoke ([prefetchEach]) so the read sits
     * under the vision call instead of in front of it; the bytes and the result are identical
     * either way.
     */
    private suspend fun decodeForEmbedding(scope: QuantumScope, item: ClaimedItem): ByteArray {
        val started = System.nanoTime()
        var workNanos = 0L
        try {
            return scope.quantum(
                QuantumSpec.single(
                    QuantumKind.Decode,
                    Lane.Decode,
                    Priors.DECODE,
                    "decode.embed",
                )
            ) {
                val workStarted = System.nanoTime()
                try {
                    images.encodedForEmbedding(item.asset)
                } finally {
                    workNanos = System.nanoTime() - workStarted
                    CpuStages.record("embed.image.decode.work", workNanos)
                }
            }
        } finally {
            val totalNanos = System.nanoTime() - started
            // Retain the existing end-to-end stage, but distinguish decoder work from conductor
            // admission and dispatcher waits. A long queued quantum is not a slow image decode.
            CpuStages.record("embed.image.decode", totalNanos)
            CpuStages.record("embed.image.decode.wait", (totalNanos - workNanos).coerceAtLeast(0))
        }
    }

    private suspend fun computeProbe(scope: QuantumScope): FloatArray {
        // A gate heuristic (is this photo a screenshot/document?), not a ranked query. It runs on
        // the index engine's text stage so a batch never pays a role switch per photo; its cosine
        // is
        // compared with a fixed threshold below, never used to order results.
        val raw =
            scope.quantum(
                QuantumSpec(
                    QuantumKind.Invoke,
                    textLanes(),
                    "embed.text",
                    costKey = "embed.text",
                )
            ) {
                model.embedText(
                    EmbeddingGemmaSlot.DOCUMENT_PREFIX + TEXT_PROBE,
                    EmbeddingRole.Index,
                )
            }
        return app.luma.core.ml.api.Vector.truncateNormalized(raw, index.dims).toFloatArray()
    }

    private companion object {
        const val TEXT_PROBE = "a screenshot or document with lots of text"
        /** Gate for OCR (section 3.1 "texty?"); tune on the eval set. */
        const val TEXT_PROBE_THRESHOLD = 0.32f

        /** A paused (accelerator-lost) space is re-checked at this cadence, not on every claim. */
        const val SPACE_PAUSED_BACKOFF_MILLIS = 30_000L
    }
}

/** detect.obj: letterbox 640 (decode lane) -> YOLO26n invoke -> boxes blob. */
class DetectObjectsExecutor(
    private val images: ImageSource,
    private val model: ObjectDetector,
    private val blobs: BlobStore,
    private val costs: CostModel,
) : BulkNodeExecutor {
    override val node: String = AnalysisDag.DETECT_OBJECTS

    override fun predictedNanos(batch: Int): Long =
        costs.p95("detect.obj.bulk", Priors.DETECT * 2) * batch

    override suspend fun run(scope: QuantumScope, items: List<ClaimedItem>): List<BulkOutcome> {
        val lease =
            scope.acquire(SlotIds.Objects)
                ?: return items.map { BulkOutcome.Skip(it.fp, SkipReasons.MODEL_ABSENT) }
        val size = model.inputSize
        val input = FloatPool.take(size * size * 3)
        try {
            return items.map { item ->
                outcome(item) {
                    val lb =
                        scope.quantum(
                            QuantumSpec.single(
                                QuantumKind.Decode,
                                Lane.Decode,
                                Priors.DECODE,
                                "decode.detect",
                            )
                        ) {
                            val bmp = images.decode(item.asset, size)
                            try {
                                Tensors.letterboxRgb01(bmp, size, input)
                            } finally {
                                bmp.recycle()
                            }
                        }
                    val boxes =
                        scope.quantum(
                            QuantumSpec.single(
                                QuantumKind.Invoke,
                                Lane.CpuLittle,
                                predictedNanos(1),
                                "detect.obj",
                                costKey = "detect.obj.bulk",
                            )
                        ) {
                            synchronized(model) { model.detect(input) }
                        }
                    blobs.write(node, item.fp) { out ->
                        out.writeInt(boxes.size)
                        for (b in boxes) {
                            out.writeFloat(lb.normX(b.x1))
                            out.writeFloat(lb.normY(b.y1))
                            out.writeFloat(lb.normX(b.x2))
                            out.writeFloat(lb.normY(b.y2))
                            out.writeFloat(b.score)
                            out.writeInt(b.classId)
                        }
                    }
                    // Early-cutoff digest: class set + boxes on a 1/50 grid (~IoU 0.95).
                    val digest = digestOf { md ->
                        for (b in
                            boxes.sortedBy {
                                it.classId * 10_000 + (lb.normX(it.x1) * 50).toInt()
                            }) {
                            md.update(b.classId.toByte())
                            md.update((lb.normX(b.x1) * 50).toInt().toByte())
                            md.update((lb.normY(b.y1) * 50).toInt().toByte())
                            md.update((lb.normX(b.x2) * 50).toInt().toByte())
                            md.update((lb.normY(b.y2) * 50).toInt().toByte())
                        }
                    }
                    BulkOutcome.Done(
                        item.fp,
                        NodeOutput(null, digest, mapOf("objects" to boxes.size)),
                    )
                }
            }
        } finally {
            FloatPool.give(input)
            lease.close()
        }
    }
}

/** detect.face: YuNet; faces below the minimum size are dropped (quality gate for face.embed). */
class DetectFacesExecutor(
    private val tasks: AndroidTaskExecutor,
    private val blobs: BlobStore,
) : BulkNodeExecutor {
    override val node: String = AnalysisDag.DETECT_FACES

    // Commit each scanned photo before the next admission can yield to heat or another lane.
    override val maxBatch: Int = 1

    override fun predictedNanos(batch: Int): Long = Priors.FACE_DETECT * batch

    override suspend fun run(scope: QuantumScope, items: List<ClaimedItem>): List<BulkOutcome> =
        items.map { item ->
            outcome(item) {
                val faces =
                    tasks.detectFaces(scope, item.asset)
                        ?: return@outcome BulkOutcome.Skip(item.fp, SkipReasons.MODEL_ABSENT)
                val minSide = MIN_FACE_PX / maxOf(item.asset.width, item.asset.height, 1).toFloat()
                val good =
                    faces
                        .filter {
                            (it.box[2] - it.box[0]) >= minSide && (it.box[3] - it.box[1]) >= minSide
                        }
                        .take(AndroidTaskExecutor.MAX_FACES)
                blobs.write(node, item.fp) { FaceBlobs.write(it, good) }
                val digest = digestOf { md ->
                    for (f in good) for (v in f.box) md.update((v * 50).toInt().toByte())
                }
                BulkOutcome.Done(
                    item.fp,
                    NodeOutput(null, digest, mapOf(AnalysisDag.FACT_FACES to good.size)),
                )
            }
        }

    private companion object {
        const val MIN_FACE_PX = 40
    }
}

/**
 * face.embed: one decode, 5-point alignment to 112x112, ArcFace R50 per face, 512-D face index.
 *
 * The invoke runs on [Lane.CpuBig]: the R50 graph is ~14x the MobileFaceNet FLOPs and four intra-op
 * threads on the performance cores are what keep a 30k-face re-embed in the tens of minutes rather
 * than hours. A face crop is already aligned when it reaches the graph, so the queue holds one
 * invoke per quantum and never blocks a gesture.
 */
class EmbedFacesExecutor(
    private val images: ImageSource,
    private val model: FaceEmbedder,
    private val blobs: BlobStore,
    private val index: VectorIndex,
) : BulkNodeExecutor {
    override val node: String = AnalysisDag.EMBED_FACES

    // Publish all faces of one photo atomically before admitting another photo. A 16-photo
    // claim could lose its entire completed prefix when a thermal/lane-share checkpoint fired.
    override val maxBatch: Int = 1

    override fun predictedNanos(batch: Int): Long = Priors.FACE_EMBED * 3 * batch

    /** Rolling diagnostic: total faces and invoke nanos since the process started. */
    private var timedFaces = 0
    private var timedNanos = 0L

    override suspend fun run(scope: QuantumScope, items: List<ClaimedItem>): List<BulkOutcome> {
        // Prepared, not Hot (19 November 2026): the lane-share slice leases the drain's engine
        // out, and at the measured 392 MB budget ArcFace fits at Prepared (360 MB declared) but
        // never at Hot (480 MB) — a slice spent parked on the warm-up steps would commit nothing.
        // Same shape as the drain's own Prepared acquire (acf48d5).
        val lease =
            scope.acquire(SlotIds.FaceEmbed, ResidencyLevel.Prepared)
                ?: return items.map { BulkOutcome.Skip(it.fp, SkipReasons.MODEL_ABSENT) }
        try {
            val out = items.map { item ->
                outcome(item) {
                    val faces =
                        blobs.read(AnalysisDag.DETECT_FACES, item.fp) { FaceBlobs.read(it) }
                            ?: return@outcome BulkOutcome.Fail(item.fp, false, "faces_missing")
                    val dump = FaceStageDump.matches(item.asset.id.value)
                    val (crops, frameWidth) =
                        scope.quantum(
                            QuantumSpec.single(
                                QuantumKind.Decode,
                                Lane.Decode,
                                Priors.DECODE * 2,
                                "decode.faces",
                            )
                        ) {
                            val bmp: Bitmap = images.decode(item.asset, 1600)
                            try {
                                dump?.let {
                                    FaceStageDump.writePpm(File(it.dir, "embed-decoded.ppm"), bmp)
                                }
                                val width = bmp.width
                                faces.map { f ->
                                    val lm =
                                        FloatArray(10) { i ->
                                            f.landmarks[i] *
                                                if (i % 2 == 0) bmp.width else bmp.height
                                        }
                                    FloatArray(3 * 112 * 112).also {
                                        Tensors.alignedFace(bmp, lm, it)
                                    }
                                } to width
                            } finally {
                                bmp.recycle()
                            }
                        }
                    var last = -1L
                    val md = MessageDigest.getInstance("SHA-256")
                    val embeddings = ArrayList<ByteArray?>(crops.size)
                    crops.forEachIndexed { i, crop ->
                        dump?.let {
                            FaceStageDump.writeCropPpm(File(it.dir, "crop-$i.ppm"), crop, 112)
                        }
                        val started = System.nanoTime()
                        val v =
                            scope
                                .quantum(
                                    QuantumSpec.single(
                                        QuantumKind.Invoke,
                                        Lane.CpuBig,
                                        Priors.FACE_EMBED,
                                        "face.embed",
                                        costKey = "face.embed",
                                    )
                                ) {
                                    synchronized(model) { model.embed(crop) }
                                }
                                .let { values ->
                                    // A bad crop can produce a non-finite identity. Never index or
                                    // persist NaN; keep the face with a zero vector so it lands in
                                    // review instead of poisoning the vector space.
                                    if (values.all { it.isFinite() }) values
                                    else
                                        FloatArray(values.size) {
                                            if (values[it].isFinite()) values[it] else 0f
                                        }
                                }
                        embeddings += FaceResults.bytesOf(v)
                        dump?.let {
                            FaceStageDump.writeFloats(File(it.dir, "arcface-$i.f32"), crop)
                            FaceStageDump.writeFloats(File(it.dir, "embedding-$i.f32"), v)
                            FaceStageDump.writeText(
                                File(it.dir, "arcface-$i.txt"),
                                "size=112 layout=NCHW RGB (x-127.5)/127.5 le=true " +
                                    "embedding=512 l2=true\n",
                            )
                        }
                        for (x in v) md.update((x * 127f).toInt().toByte())
                        last =
                            index.append(
                                item.assetIds.map { AndroidTaskExecutor.faceKey(it, i) },
                                v,
                            )
                        timedFaces++
                        timedNanos += System.nanoTime() - started
                        // Also report the first small slice: a device qualification run may only
                        // re-embed a few dozen faces, and a 256-face cadence would report nothing.
                        if (timedFaces == FIRST_TIMING_FACES || timedFaces % TIMING_EVERY == 0) {
                            android.util.Log.i(
                                "LumaIndex",
                                "face.embed measured faces=$timedFaces " +
                                    "avgMs=${timedNanos / timedFaces / 1_000_000} " +
                                    "totalMs=${timedNanos / 1_000_000}",
                            )
                        }
                    }
                    // One-shot capture: the detector stage and this embed stage have both written.
                    if (dump != null) FaceStageDump.pending = null
                    val record =
                        app.luma.core.model.FaceRecord(
                            assetId = item.asset.id.value,
                            revision = item.asset.revision,
                            faces =
                                faces.mapIndexed { i, f ->
                                    app.luma.core.model.FaceBox(
                                        box =
                                            app.luma.core.model.NormBox(
                                                f.box[0],
                                                f.box[1],
                                                f.box[2],
                                                f.box[3],
                                            ),
                                        landmarks = f.landmarks.toList(),
                                        quality = f.score,
                                        sizePx =
                                            ((f.box[2] - f.box[0]) * frameWidth)
                                                .toInt()
                                                .coerceAtLeast(0),
                                        frontal = true,
                                        sharp = true,
                                        occluded = false,
                                        embedding = embeddings.getOrNull(i),
                                    )
                                },
                            clusterKeys = List(faces.size) { null },
                            version = app.luma.core.model.AnalysisVersions.FacesYuNetArcFaceR50,
                        )
                    if (!FaceResults.write(blobs, item.fp, record))
                        return@outcome BulkOutcome.Fail(item.fp, false, "face_result")
                    BulkOutcome.Done(
                        item.fp,
                        NodeOutput(
                            last.takeIf { it >= 0 },
                            NodeKeys.hex(md.digest(), 12),
                            mapOf(AnalysisDag.FACT_FACES to crops.size),
                        ),
                    )
                }
            }
            scope.quantum(
                QuantumSpec.single(QuantumKind.Commit, Lane.Decode, 3_000_000L, "vec.flush")
            ) {
                index.flush()
            }
            return out
        } finally {
            lease.close()
        }
    }

    private companion object {
        /** First diagnostic sample, so a bounded verification slice still reports latency. */
        const val FIRST_TIMING_FACES = 8

        /** One diagnostic line per this many faces; cheap enough for a 30k-face run. */
        const val TIMING_EVERY = 256
    }
}
