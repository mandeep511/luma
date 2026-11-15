package app.luma.core.ml.pipeline

import android.graphics.Bitmap
import app.luma.core.ml.models.EmbeddingBackendResolver
import app.luma.core.ml.models.EmbeddingGemmaSlot
import app.luma.core.ml.models.EmbeddingInvokeTimeout
import app.luma.core.ml.models.EmbeddingModel
import app.luma.core.ml.models.FaceEmbedder
import app.luma.core.ml.models.ObjectDetector
import app.luma.core.ml.models.ResolvedBackend
import app.luma.core.ml.models.SlotIds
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
import app.luma.core.ml.vector.VectorIndex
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
    } catch (e: OutOfMemoryError) {
        FloatPool.clear()
        BulkOutcome.Fail(item.fp, crashAttributed = false, message = "oom")
    } catch (e: Exception) {
        BulkOutcome.Fail(item.fp, crashAttributed = false, message = e.javaClass.simpleName)
    }

/**
 * embed.image: grid-thumbnail bytes (decode lane) -> EmbeddingGemma vision (one invoke per quantum;
 * LiteRT-LM takes one image per call) -> 256-D int8 + sign bits appended to the index WAL, fsynced
 * once per batch before the runtime commits the ledger.
 *
 * The ~100-175 ms vision invoke cannot fit the 30 ms Still cap, so in the foreground this node only
 * runs where calibration measured it under the cap (NPU builds); otherwise it waits for a
 * WorkManager / Finish-now window, exactly as section 1.4 prescribes. Each invoke requests only its
 * live backend's lane: CPU admission must never bypass GPU/NPU governor restrictions.
 */
class EmbedImageExecutor
internal constructor(
    private val images: ImageSource,
    private val model: EmbeddingModel,
    private val index: VectorIndex,
    private val costs: CostModel,
    private val flight: app.luma.core.ml.service.FlightRecorder?,
    private val backends: EmbeddingBackendResolver,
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
        android.util.Log.i("LumaIndex", "EmbedImage.run items=${items.size}")
        val lease =
            scope.acquire(SlotIds.Semantic)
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
            // Only one future image is retained. Decode admission can overlap the current
            // accelerator invoke, while ordered consumption keeps index/WAL publication stable.
            val out =
                mapWithEmbeddingPrefetch(
                    items = items,
                    prepare = { item ->
                        val started = System.nanoTime()
                        try {
                            scope.quantum(
                                QuantumSpec.single(
                                    QuantumKind.Decode,
                                    Lane.Decode,
                                    Priors.DECODE,
                                    "decode.embed",
                                )
                            ) {
                                images.encodedForEmbedding(item.asset)
                            }
                        } finally {
                            CpuStages.record("embed.image.decode", System.nanoTime() - started)
                        }
                    },
                    consume = { item, prepared ->
                        val itemStart = System.nanoTime()
                        outcome(item) {
                            val bytes = prepared.getOrThrow()
                            val lanes = visionLanes()
                            val raw =
                                try {
                                    scope.quantum(
                                        QuantumSpec(
                                            QuantumKind.Invoke,
                                            lanes,
                                            "embed.image",
                                            costKey = embeddingImageCostKey(model.imageCalibrationPending),
                                        )
                                    ) {
                                        flight?.mark(item.fp.hex, "embed.image")
                                        android.util.Log.i(
                                            "LumaIndex",
                                            "EmbedImage invoke ${item.asset.id.value}",
                                        )
                                        val started = System.nanoTime()
                                        val v = synchronized(model) { model.embedImage(bytes) }
                                        CpuStages.record(
                                            "embed.image.invoke",
                                            System.nanoTime() - started,
                                        )
                                        v.also {
                                            android.util.Log.i(
                                                "LumaIndex",
                                                "EmbedImage done ${item.asset.id.value} dims=${it.size}",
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
                            val seq = index.append(item.assetIds, v)
                            var cos = 0f
                            for (d in v.indices) cos += v[d] * probe[d]
                            val texty =
                                item.asset.isScreenshot ||
                                    item.asset.likelyText ||
                                    cos > TEXT_PROBE_THRESHOLD
                            val digest = digestOf { md ->
                                for (x in v) md.update((x * 127f).toInt().toByte())
                            }
                            CpuStages.record(
                                "embed.image.append",
                                System.nanoTime() - appendStart,
                            )
                            BulkOutcome.Done(
                                item.fp,
                                NodeOutput(
                                    seq,
                                    digest,
                                    mapOf(AnalysisDag.FACT_TEXTY to if (texty) 1 else 0),
                                ),
                            )
                        }.also { CpuStages.record("embed.image.item", System.nanoTime() - itemStart) }
                    },
                )
            // WAL before commit: one fsync per batch.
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

    private suspend fun computeProbe(scope: QuantumScope): FloatArray {
        val raw =
            scope.quantum(
                QuantumSpec(
                    QuantumKind.Invoke,
                    textLanes(),
                    "embed.text",
                    costKey = "embed.text",
                )
            ) {
                synchronized(model) {
                    model.embedText(EmbeddingGemmaSlot.DOCUMENT_PREFIX + TEXT_PROBE)
                }
            }
        return app.luma.core.ml.api.Vector.truncateNormalized(raw, index.dims).toFloatArray()
    }

    private companion object {
        const val TEXT_PROBE = "a screenshot or document with lots of text"
        /** Gate for OCR (section 3.1 "texty?"); tune on the eval set. */
        const val TEXT_PROBE_THRESHOLD = 0.32f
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

    override fun predictedNanos(batch: Int): Long = Priors.FACE_EMBED * 3 * batch

    /** Rolling diagnostic: total faces and invoke nanos since the process started. */
    private var timedFaces = 0
    private var timedNanos = 0L

    override suspend fun run(scope: QuantumScope, items: List<ClaimedItem>): List<BulkOutcome> {
        val lease =
            scope.acquire(SlotIds.FaceEmbed)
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
