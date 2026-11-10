package app.luma.core.ml.models

import android.graphics.Bitmap
import app.luma.core.ml.models.backend.LiteRtRunner
import app.luma.core.ml.models.backend.OnnxRunner
import app.luma.core.ml.models.backend.Tensor
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.ModelId
import com.google.ai.edge.litertlm.Backend as LmBackend
import com.google.ai.edge.litertlm.EmbeddingEngine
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
}

/**
 * EmbeddingGemma 2 text+vision 440M via LiteRT-LM (388 MB; publisher memory 427 MB GPU backend, 694
 * MB CPU backend). Engine init can take seconds: it is a Load quantum, admitted only where the
 * mode's cap allows it (C0 always; bulk in background windows).
 */
class EmbeddingGemmaSlot(packs: ModelPackManager, private val gpu: Boolean) :
    FileSlot(
        SlotIds.Semantic,
        "embeddinggemma-2-tv-440m@e301f74d",
        listOf(ModelCatalog.Semantic),
        packs,
        if (gpu) Lane.Gpu else Lane.CpuBig,
        hotBytes = if (gpu) 430 * MB else 700 * MB,
        loadNanos = 4_000 * MS,
    ),
    EmbeddingModel {
    @Volatile private var engine: EmbeddingEngine? = null

    override fun open() {
        val backend = if (gpu) LmBackend.GPU() else LmBackend.CPU()
        android.util.Log.i("LumaIndex", "EmbeddingGemma.open begin gpu=$gpu")
        val e =
            EmbeddingEngine(
                EmbeddingEngineConfig(
                    modelPath = file().absolutePath,
                    backend = backend,
                    visionBackend = backend,
                )
            )
        try {
            e.initialize()
            android.util.Log.i("LumaIndex", "EmbeddingGemma.open done")
        } catch (t: Throwable) {
            android.util.Log.e("LumaIndex", "EmbeddingGemma.open failed", t)
            throw t
        }
        engine = e
    }

    override fun release() {
        engine?.close()
        engine = null
    }

    override fun warmUp() {
        android.util.Log.i("LumaIndex", "EmbeddingGemma.warmUp begin")
        embedText(QUERY_PREFIX + "warm up")
        android.util.Log.i("LumaIndex", "EmbeddingGemma.warmUp done")
    }

    override fun embedText(text: String): FloatArray {
        val raw =
            checkNotNull(engine) { "not prepared" }
                .computeEmbedding(listOf(InputData.Text(text)))
                .embedding
        return FloatArray(raw.size) { raw[it] }
    }

    override fun embedImage(encoded: ByteArray): FloatArray {
        val raw =
            checkNotNull(engine) { "not prepared" }
                .computeEmbedding(listOf(InputData.Image(encoded)))
                .embedding
        return FloatArray(raw.size) { raw[it] }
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
        "arcface-buffalo_s@0ff17518",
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
