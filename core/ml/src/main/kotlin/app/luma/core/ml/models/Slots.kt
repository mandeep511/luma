package app.luma.core.ml.models

import android.graphics.Bitmap
import app.luma.core.ml.models.backend.LiteRtRunner
import app.luma.core.ml.models.backend.OnnxRunner
import app.luma.core.ml.models.backend.Tensor
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.ModelId
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.InputData
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.ByteBufferExtractor
import com.google.mediapipe.tasks.components.containers.NormalizedKeypoint
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.interactivesegmenterlegacy.InteractiveSegmenterLegacy as InteractiveSegmenter
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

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
 * LiteRT-LM takes separate text and vision backends. The pinned file declares a CPU-only vision
 * adapter, so [EmbeddingBackendResolver] may run text on the GPU while image embedding stays on
 * CPU. Accelerator initialization and the first invoke are guarded: a failure closes the engine and
 * retries once on CPU, and a later invoke failure degrades the same way rather than stalling the
 * indexer.
 */
class EmbeddingGemmaSlot
internal constructor(
    packs: ModelPackManager,
    private val backends: EmbeddingBackendResolver,
    private val engines: EmbeddingEngineFactory = RealEmbeddingEngines,
) :
    FileSlot(
        SlotIds.Semantic,
        "embeddinggemma-2-tv-440m@e301f74d",
        listOf(ModelCatalog.Semantic),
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

    /** The plan the live engine was opened with (for diagnostics/tests). */
    internal val activePlan: BackendPlan
        get() = backends.plan

    override fun open() {
        synchronized(lock) {
            val plan = backends.resolve(file())
            android.util.Log.i(
                "LumaIndex",
                "EmbeddingGemma.open text=${plan.text} vision=${plan.vision} (${plan.reason})",
            )
            engine =
                runCatching { openEngine(plan) }
                    .getOrElse { error ->
                        if (error is OutOfMemoryError) throw error
                        if (plan.isCpuOnly) throw error
                        android.util.Log.w(
                            "LumaBackend",
                            "embedding init failed on ${plan.text}/${plan.vision}; retrying CPU once",
                            error,
                        )
                        backends.noteFallback(error)
                        openEngine(backends.plan)
                    }
        }
    }

    private fun openEngine(plan: BackendPlan): EmbeddingEngineHandle {
        val config =
            EmbeddingEngineConfig(
                modelPath = file().absolutePath,
                backend = backends.lmBackend(plan.text),
                visionBackend = backends.lmBackend(plan.vision),
            )
        val e = engines.create(config)
        try {
            e.initialize()
        } catch (t: Throwable) {
            runCatching { e.close() }
            throw t
        }
        return e
    }

    override fun release() {
        synchronized(lock) {
            runCatching { engine?.close() }
            engine = null
        }
    }

    override fun warmUp() {
        android.util.Log.i("LumaIndex", "EmbeddingGemma.warmUp begin")
        // warmUp() -> embedText() carries the same CPU fallback as inference; a CPU failure is a
        // genuine model failure and propagates to the runtime's per-batch failure handling.
        embedText(QUERY_PREFIX + "warm up")
        android.util.Log.i("LumaIndex", "EmbeddingGemma.warmUp done")
    }

    override fun embedText(text: String): FloatArray = compute(InputData.Text(text), vision = false)

    override fun embedImage(encoded: ByteArray): FloatArray =
        compute(InputData.Image(encoded), vision = true)

    private fun compute(input: InputData, vision: Boolean): FloatArray =
        synchronized(lock) {
            val backend = if (vision) backends.plan.vision else backends.plan.text
            val current = checkNotNull(engine) { "not prepared" }
            try {
                current.computeEmbedding(listOf(input))
            } catch (t: Throwable) {
                if (t is OutOfMemoryError) throw t
                if (backend == ResolvedBackend.Cpu) throw t
                val what = if (vision) "vision" else "text"
                android.util.Log.w(
                    "LumaBackend",
                    "embedding $what invoke failed on $backend; restarting on CPU",
                    t,
                )
                release()
                backends.noteFallback(t)
                engine = openEngine(backends.plan)
                checkNotNull(engine) { "not prepared" }.computeEmbedding(listOf(input))
            }
        }

    companion object {
        /** Task prefixes from the LiteRT-LM embedding guide; trim input before prefixing. */
        const val QUERY_PREFIX = "task: search query | text: "
        const val DOCUMENT_PREFIX = "task: search result | text: "
    }
}

/**
 * YOLO26n LiteRT export: input [1,640,640,3] 0..1, end-to-end output [1,300,6]
 * (x1,y1,x2,y2,score,cls).
 */
class Yolo26Detector(packs: ModelPackManager, private val gpu: Boolean = false) :
    FileSlot(
        SlotIds.Objects,
        "yolo26n@fp16",
        listOf(ModelCatalog.ObjectDetector),
        packs,
        Lane.CpuLittle,
        24 * MB,
        150 * MS,
    ),
    ObjectDetector {
    override val inputSize: Int = 640
    @Volatile private var runner: LiteRtRunner? = null

    override fun open() {
        runner = LiteRtRunner(file().absolutePath, gpu)
    }

    override fun release() {
        runner?.close()
        runner = null
    }

    override fun warmUp() {
        detect(FloatArray(inputSize * inputSize * 3))
    }

    override fun detect(rgb: FloatArray): List<RawBox> {
        val out = checkNotNull(runner) { "not prepared" }.run(rgb)
        val boxes = ArrayList<RawBox>()
        val rows = out.size / 6
        for (i in 0 until rows) {
            val score = out[i * 6 + 4]
            if (score < SCORE_THRESHOLD) continue
            boxes +=
                RawBox(
                    out[i * 6],
                    out[i * 6 + 1],
                    out[i * 6 + 2],
                    out[i * 6 + 3],
                    score,
                    out[i * 6 + 5].toInt(),
                )
        }
        return boxes
    }

    companion object {
        const val SCORE_THRESHOLD = 0.25f
    }
}

/** YuNet 2023mar (ONNX, 232 KB): CPU is plenty. Input `input` [1,3,640,640] BGR 0..255. */
class YuNetFaceDetector(packs: ModelPackManager) :
    FileSlot(
        SlotIds.Faces,
        "yunet@2023mar",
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

/** ArcFace (InsightFace buffalo_s MobileFaceNet): [1,3,112,112] -1..1 -> 512-D. */
class ArcFaceEmbedder(packs: ModelPackManager) :
    FileSlot(
        SlotIds.FaceEmbed,
        "arcface-buffalo_s@0ff17518-bgr",
        listOf(ModelCatalog.FaceEmbedder),
        packs,
        Lane.CpuLittle,
        40 * MB,
        60 * MS,
    ),
    FaceEmbedder {
    override val dims: Int = 512
    @Volatile private var runner: OnnxRunner? = null

    override fun open() {
        runner = OnnxRunner(file().absolutePath, threads = 2)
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
 * the runtime enables a node only when that model is on disk, so the pack is represented under
 * that id. It opens nothing (the engine slots below own the sessions), so it costs no RAM and
 * cannot compete for the memory budget; a skipped OCR row is re-armed when all three files verify.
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
class PpOcrDetectorSlot(packs: ModelPackManager) :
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

    override fun open() {
        runner = LiteRtRunner(file().absolutePath, gpu = false)
    }

    override fun release() {
        runner?.close()
        runner = null
    }

    override fun warmUp() {
        detect(FloatArray(3 * DET_SIDE * DET_SIDE))
    }

    override fun detect(nchw: FloatArray): FloatArray {
        require(nchw.size == 3 * DET_SIDE * DET_SIDE) { "detector input must be 1x3x640x640" }
        return checkNotNull(runner) { "not prepared" }.run(nchw)
    }

    companion object {
        const val DET_SIDE: Int = 640
    }
}

/**
 * PP-OCRv6 Small CTC recognizer: `[1,3,48,320]` BGR NCHW in, `[1,40,18710]` probabilities out.
 * Opens the vocabulary beside the graph so the two can never come from different packs.
 */
class PpOcrRecognizerSlot(packs: ModelPackManager) :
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
    @Volatile private var tokens: List<String>? = null

    override val vocabulary: List<String>
        get() = checkNotNull(tokens) { "not prepared" }

    override fun open() {
        val parsed = app.luma.core.ml.models.ocr.OcrVocabulary.parse(file(1).readBytes())
        require(parsed.size == REC_CLASSES) { "unexpected vocabulary: ${parsed.size} tokens" }
        require(app.luma.core.ml.models.ocr.OcrVocabulary.isValid(parsed)) {
            "unexpected vocabulary layout (expected blank first, space last)"
        }
        tokens = parsed
        runner = LiteRtRunner(file(0).absolutePath, gpu = false)
    }

    override fun release() {
        runner?.close()
        runner = null
        tokens = null
    }

    override fun warmUp() {
        recognize(FloatArray(3 * REC_HEIGHT * REC_WIDTH))
    }

    override fun recognize(nchw: FloatArray): OcrRecognition {
        require(nchw.size == 3 * REC_HEIGHT * REC_WIDTH) {
            "recognizer input must be 1x3x48x320"
        }
        val out = checkNotNull(runner) { "not prepared" }.run(nchw)
        val steps = out.size / REC_CLASSES
        require(steps > 0 && steps * REC_CLASSES == out.size) {
            "unexpected recognizer output: ${out.size} values"
        }
        return OcrRecognition(out, steps, REC_CLASSES)
    }

    companion object {
        const val REC_HEIGHT: Int = 48
        const val REC_WIDTH: Int = 320
        const val REC_CLASSES: Int = 18710
    }
}
