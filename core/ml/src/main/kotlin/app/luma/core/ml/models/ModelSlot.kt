package app.luma.core.ml.models

import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.ModelDescriptor
import app.luma.core.ml.scheduler.ModelHost
import app.luma.core.ml.scheduler.ModelId
import java.io.File

/**
 * A model slot (ml-runtime.md preamble): stable id, declared costs and a residency lifecycle. The
 * scheduler only ever sees slots; candidates (YOLO26 vs RF-DETR, ArcFace vs SFace, EdgeTAM vs
 * MobileSAM) plug in by implementing the typed sub-interface for their role.
 *
 * Lifecycle contract: [stepUp]/[stepDown] move exactly one [ResidencyLevel], are idempotent, and
 * are called on the slot's lane thread (instances created there inherit its nice value). Typed
 * inference methods are blocking and are only ever called inside a quantum on a lane thread.
 */
interface ModelSlot {
    val id: ModelId
    val version: String
    val files: List<PackFile>
    val descriptor: ModelDescriptor

    fun stepUp(from: ResidencyLevel)

    fun stepDown(from: ResidencyLevel)
}

/** embedder.semantic: EmbeddingGemma 2 text + vision, one shared 768-D space (Matryoshka). */
interface EmbeddingModel : ModelSlot {
    /**
     * First image may also qualify the accelerator; its cold cost is not steady-state inference.
     */
    val imageCalibrationPending: Boolean
        get() = false

    /** Unnormalized full-width embedding of [text] (prefix already applied by the caller). */
    fun embedText(text: String): FloatArray = embedText(text, EmbeddingRole.Query)

    /** Embedding of an encoded image (JPEG/PNG/HEIF bytes; the runtime scales internally). */
    fun embedImage(encoded: ByteArray): FloatArray = embedImage(encoded, EmbeddingRole.Index)

    /**
     * Explicit role for the engine shape. Both roles share one engine in production (see
     * `pinnedTo`), so this is a declaration of intent, not a request to reopen: what the caller
     * knows is which *space* its vector belongs to and which modality it needs.
     */
    fun embedText(text: String, role: EmbeddingRole): FloatArray

    fun embedImage(encoded: ByteArray, role: EmbeddingRole): FloatArray

    /** Declare the next role before acquiring the slot; the switch happens on open/invoke. */
    fun requestRole(role: EmbeddingRole) {}

    /**
     * True when a query is waiting for the engine. The bulk item loop polls this **before** each
     * item's invoke and yields the engine there; a result already being computed is never
     * cancelled.
     */
    fun queryWaiting(): Boolean = false
}

/** detector.object: letterboxed RGB float input, NMS-free output. */
interface ObjectDetector : ModelSlot {
    val inputSize: Int

    /** [rgb] is `inputSize^2 * 3` floats in 0..1, NHWC. Boxes in input pixel space. */
    fun detect(rgb: FloatArray): List<RawBox>
}

/** detector.face: boxes + 5 landmarks. */
interface FaceDetector : ModelSlot {
    val inputSize: Int

    /** [bgr] is `3 * inputSize^2` floats 0..255, NCHW (YuNet convention). */
    fun detect(bgr: FloatArray): List<RawFace>
}

/** embedder.face: aligned 112x112 crops -> identity vector. */
interface FaceEmbedder : ModelSlot {
    val dims: Int

    /** [rgb] is `3 * 112 * 112` floats normalized to -1..1, NCHW. */
    fun embed(rgb: FloatArray): FloatArray
}

/**
 * detector.ocr: PP-OCRv6 Small DB text detection. [nchw] is `3 * inputSize^2` floats, BGR NCHW,
 * already normalized and letterboxed to a square; the result is the `inputSize^2` probability map.
 * The model post-process and crop geometry live in `models/ocr`, not in the backend.
 */
interface OcrTextDetector : ModelSlot {
    val inputSize: Int

    fun detect(nchw: FloatArray): FloatArray
}

/**
 * recognizer.ocr: PP-OCRv6 Small CTC recognition. [nchw] is `3 * inputHeight * inputWidth` floats,
 * BGR NCHW with `(v - 127.5) / 127.5` normalization. Output probabilities are already softmaxed
 * (`steps x classes`, step-major), classes map 1:1 onto [vocabulary].
 */
interface OcrTextRecognizer : ModelSlot {
    val inputHeight: Int
    val inputWidth: Int
    val classes: Int

    /** CTC vocabulary: index 0 is the blank, the last token is a space. */
    val vocabulary: List<String>

    fun recognize(nchw: FloatArray): OcrRecognition
}

/** Raw recognition output; [probabilities] has `steps * classes` finite values. */
class OcrRecognition(val probabilities: FloatArray, val steps: Int, val classes: Int) {
    init {
        require(steps > 0 && classes > 0) { "empty recognition output" }
        require(probabilities.size == steps * classes) { "recognition output shape" }
    }
}

/** segmenter.encoder/decoder: SAM-2 contract (encoder once per image, decoder per prompt). */
interface Segmenter : ModelSlot {
    val inputSize: Int

    /** [rgb] is `3 * inputSize^2` normalized floats, NCHW. Returns an opaque embedding. */
    fun encode(rgb: FloatArray): SegEmbedding

    /**
     * Points in input pixel space with labels (1 positive, 0 negative; a box is points with labels
     * 2 and 3). Returns the best mask logits (low-res, [SegOutput.size]^2) and its IoU score.
     */
    fun decode(embedding: SegEmbedding, points: FloatArray, labels: IntArray): SegOutput
}

/** subject.matte: one-tap subject lift with soft alpha. */
interface SubjectMatte : ModelSlot {
    val inputSize: Int

    /** Returns alpha 0..1 at `inputSize^2`. */
    fun matte(rgb: FloatArray): FloatArray
}

class RawBox(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val score: Float,
    val classId: Int,
)

class RawFace(
    val x: Float,
    val y: Float,
    val w: Float,
    val h: Float,
    val score: Float,
    val landmarks: FloatArray,
)

/** Encoder output held in RAM for the current image only (never persisted, ~8-12 MB). */
class SegEmbedding(val tensors: Map<String, FloatArray>, val shapes: Map<String, LongArray>) {
    val bytes: Long
        get() = tensors.values.sumOf { it.size * 4L }
}

class SegOutput(val logits: FloatArray, val size: Int, val score: Float)

/**
 * Base for file-backed slots: OnDisk -> Mapped checks the files, Mapped -> Prepared opens the
 * session, Prepared -> AccelResident compiles for the accelerator (no-op on CPU), AccelResident ->
 * Hot runs a warm-up. Downward steps release in reverse.
 */
abstract class FileSlot(
    final override val id: ModelId,
    final override val version: String,
    final override val files: List<PackFile>,
    private val packs: ModelPackManager,
    lane: Lane,
    hotBytes: Long,
    loadNanos: Long,
    /**
     * Drain priority; see [ModelDescriptor.priority]. The embedding engine is the window's engine.
     */
    priority: Int = 0,
    sharingGroup: String? = null,
    residencyGroup: String? = null,
) : ModelSlot {
    final override val descriptor: ModelDescriptor =
        ModelDescriptor(
            id = id,
            version = version,
            bytesAt = longArrayOf(0, 0, hotBytes / 8, hotBytes * 3 / 4, hotBytes * 7 / 8, hotBytes),
            climbNanos = longArrayOf(0, 1_000_000, loadNanos, loadNanos / 4, loadNanos / 4),
            lane = lane,
            small = hotBytes < 30L * 1024 * 1024,
            priority = priority,
            sharingGroup = sharingGroup,
            residencyGroup = residencyGroup,
        )

    protected fun file(i: Int = 0): File = packs.fileFor(files[i])

    protected abstract fun open()

    protected abstract fun release()

    protected open fun compile() = Unit

    protected open fun warmUp() = Unit

    @Synchronized
    final override fun stepUp(from: ResidencyLevel) {
        when (from) {
            ResidencyLevel.Absent -> error("weights absent: ${id.value}")
            ResidencyLevel.OnDisk ->
                check(files.all { packs.isVerified(it) }) { "pack not verified: ${id.value}" }
            ResidencyLevel.Mapped ->
                if (!opened) {
                    open()
                    opened = true
                }
            ResidencyLevel.Prepared -> compile()
            ResidencyLevel.AccelResident -> warmUp()
            ResidencyLevel.Hot -> Unit
        }
    }

    @Synchronized
    final override fun stepDown(from: ResidencyLevel) {
        if (from == ResidencyLevel.Prepared && opened) {
            release()
            opened = false
        }
    }

    private var opened = false

    fun diskLevel(): ResidencyLevel =
        if (files.all { packs.isVerified(it) }) ResidencyLevel.OnDisk else ResidencyLevel.Absent
}

/** [ModelHost] over the registered slots. */
class SlotHost(private val slots: Map<ModelId, ModelSlot>) : ModelHost {
    override suspend fun stepUp(model: ModelId, from: ResidencyLevel) {
        slots.getValue(model).stepUp(from)
    }

    override fun stepDown(model: ModelId, from: ResidencyLevel) {
        slots[model]?.stepDown(from)
    }

    override fun diskLevel(model: ModelId): ResidencyLevel =
        (slots[model] as? FileSlot)?.diskLevel() ?: ResidencyLevel.Absent
}
