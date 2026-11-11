package app.luma.core.ml.models

import android.graphics.Bitmap
import android.util.Log
import app.luma.core.ml.models.backend.MultiTensorRunner
import app.luma.core.ml.models.backend.TfTensor
import app.luma.core.ml.scheduler.Lane

private const val MB = 1024L * 1024L
private const val MS = 1_000_000L

/**
 * Verified pins for RF-DETR Nano LiteRT (`docs/development/model-decision-2026-11-11.md`).
 *
 * These are local constants until the object pack is registered in `ModelCatalog`: a [PackFile]
 * only resolves through [ModelPackManager] when the *identical* value is part of a catalogued
 * [ModelPack], because `ModelPackManager.fileFor` looks the file up by pack membership. Register
 * [pack] (or [GraphA] and [GraphB]) in the catalog before adding the slot, otherwise `diskLevel()`
 * throws `NoSuchElementException` during residency registration.
 */
object RfDetrPins {
    const val REPO: String = "litert-community/RF-DETR-Nano-LiteRT"
    const val REVISION: String = "de052d53117ab26ccae6718713628ab6fe1683c5"

    /** Slot version string: `model@revision-prefix`, the convention every slot uses. */
    const val VERSION: String = "rfdetr-nano@de052d53"

    val GraphA: PackFile =
        PackFile.hf(
            repo = REPO,
            revision = REVISION,
            path = "rfdetr_graphA_fp16.tflite",
            sha256 = "de71a9c0c3fb2e1c617f3a79b2ce3541ea33b7ceb9bd5e7edd752b067efe33a1",
            bytes = 48_634_176,
        )

    val GraphB: PackFile =
        PackFile.hf(
            repo = REPO,
            revision = REVISION,
            path = "rfdetr_graphB_fp16.tflite",
            sha256 = "ced9a6b29f8196c6d66c9864a11f4fd2d7e23bb5ab2d0d83f49101f85321fc86",
            bytes = 7_594_960,
        )

    val files: List<PackFile> = listOf(GraphA, GraphB)

    /**
     * Ready-to-register pack. It is intentionally *not* referenced by `ModelCatalog` yet: the pack
     * owner adds it (or appends [files] to the search pack) and replaces the unpinned YOLO entry.
     */
    val pack: ModelPack =
        ModelPack(
            id = "objects",
            displayName = "objects pack",
            files = files,
            license = "Apache-2.0 (RF-DETR Nano)",
        )
}

/** Resolved graph A I/O: one image input, class logits, encoder coords and encoder memory. */
internal class RfDetrGraphA(
    val input: TfTensor,
    val classLogits: TfTensor,
    val coords: TfTensor,
    val memory: TfTensor,
) {
    val queries: Int = classLogits.shape[1]
    val classes: Int = classLogits.shape[2]
}

/** Resolved graph B I/O: encoder memory + gathered reference points -> boxes and logits. */
internal class RfDetrGraphB(
    val memory: TfTensor,
    val refpoints: TfTensor,
    val boxes: TfTensor,
    val logits: TfTensor,
) {
    val select: Int = refpoints.shape[1]
}

/**
 * Binds RF-DETR's two split graphs by **name and shape**, never by index. Names are read from the
 * TFLite flatbuffer, so a re-export with different names still binds as long as the documented
 * shapes match; an export that changes the shapes fails loudly and lists what it found.
 */
internal object RfDetrTensors {
    private const val MEMORY_DIM = 256
    private const val COORD_DIM = 4

    fun graphA(inputs: List<TfTensor>, outputs: List<TfTensor>, size: Int): RfDetrGraphA {
        val input =
            inputs.singleOrNull {
                it.shape.size == 4 &&
                    it.shape[0] == 1 &&
                    it.shape[1] == 3 &&
                    it.shape[2] == size &&
                    it.shape[3] == size
            }
                ?: error(
                    "graph A needs exactly one [1,3,$size,$size] input; found ${describe(inputs)}"
                )
        val logits =
            pick(
                outputs.filter { it.shape.size == 3 && it.shape[2] == RfDetrPostprocess.CLASSES },
                listOf("class", "logit", "cls"),
                "class-logit output",
                outputs,
            )
        val coords =
            pick(
                outputs.filter { it.shape.size == 3 && it.shape[2] == COORD_DIM },
                listOf("coord", "box", "ref"),
                "coordinate output",
                outputs,
            )
        val memory =
            pick(
                outputs.filter { it.shape.size == 3 && it.shape[2] == MEMORY_DIM },
                listOf("memory", "enc", "feature"),
                "encoder-memory output",
                outputs,
            )
        val queries = logits.shape[1]
        require(coords.shape[1] == queries) {
            "coords have ${coords.shape[1]} rows but logits have $queries"
        }
        require(memory.shape[1] == queries) {
            "memory has ${memory.shape[1]} rows but logits have $queries"
        }
        return RfDetrGraphA(input, logits, coords, memory)
    }

    fun graphB(inputs: List<TfTensor>, outputs: List<TfTensor>, classes: Int): RfDetrGraphB {
        val memory =
            pick(
                inputs.filter { it.shape.size == 3 && it.shape[2] == MEMORY_DIM },
                listOf("memory", "enc", "feature"),
                "encoder-memory input",
                inputs,
            )
        val refpoints =
            pick(
                inputs.filter { it.shape.size == 3 && it.shape[2] == COORD_DIM },
                listOf("ref", "point", "coord", "box"),
                "reference-point input",
                inputs,
            )
        val boxes =
            pick(
                outputs.filter { it.shape.size == 3 && it.shape[2] == COORD_DIM },
                listOf("box", "coord"),
                "box output",
                outputs,
            )
        val logits =
            pick(
                outputs.filter { it.shape.size == 3 && it.shape[2] == classes },
                listOf("logit", "class", "cls"),
                "class-logit output",
                outputs,
            )
        val select = refpoints.shape[1]
        check(boxes.shape[1] == select) {
            "boxes have ${boxes.shape[1]} rows but refpoints have $select"
        }
        check(logits.shape[1] == select) {
            "logits have ${logits.shape[1]} rows but refpoints have $select"
        }
        return RfDetrGraphB(memory, refpoints, boxes, logits)
    }

    private fun pick(
        candidates: List<TfTensor>,
        hints: List<String>,
        what: String,
        all: List<TfTensor>,
    ): TfTensor {
        if (candidates.size == 1) return candidates[0]
        if (candidates.isEmpty()) error("$what not found; graph has ${describe(all)}")
        val named = candidates.filter { t -> hints.any { t.name.lowercase().contains(it) } }
        return named.singleOrNull()
            ?: error("ambiguous $what; candidates ${describe(candidates)}")
    }

    private fun describe(tensors: List<TfTensor>): String =
        if (tensors.isEmpty()) "no tensors" else tensors.joinToString(", ") { it.describe() }
}

/**
 * RF-DETR Nano LiteRT object detector for the `detector.object` slot (two graphs, CPU).
 *
 * **Input contract:** [detect] and [detectNormalized] take an *already preprocessed* buffer —
 * `3 * inputSize^2` floats, NCHW, RGB, ImageNet-normalized (see [RfDetrPreprocess]). This differs
 * from the `ObjectDetector` KDoc that still describes YOLO's `0..1` NHWC input; RF-DETR cannot use
 * that convention, and pixel decoding belongs to the executor's Decode lane. The interface comment
 * should be updated to per-model input contracts when the model owner touches `ModelSlot.kt`.
 *
 * **Output contract:** [detect] returns [RawBox] in *input pixel space* (`0..inputSize`), matching
 * the interface and keeping `AndroidTaskExecutor`'s existing normalization working.
 * [detectNormalized] returns the same boxes normalized to the frame (`0..1`, clamped), which is what
 * `RfDetrObjectsExecutor` writes to the blob.
 *
 * CPU only: [gpu] is a single switch for a later qualifier, never a performance claim.
 */
class RfDetrNanoDetector(packs: ModelPackManager, private val gpu: Boolean = false) :
    FileSlot(
        SlotIds.Objects,
        RfDetrPins.VERSION,
        RfDetrPins.files,
        packs,
        // 48.6 MB + 7.6 MB of fp16 weights plus fp32 activations for 576 queries. A prior, not a
        // measurement; the residency budget only needs the right order of magnitude.
        Lane.CpuBig,
        hotBytes = 140 * MB,
        loadNanos = 1_500 * MS,
    ),
    ObjectDetector {
    override val inputSize: Int = INPUT_SIZE

    private class Plan(
        val graphA: RfDetrGraphA,
        val graphB: RfDetrGraphB,
        val a: MultiTensorRunner,
        val b: MultiTensorRunner,
    )

    @Volatile private var plan: Plan? = null

    override fun open() {
        val a = MultiTensorRunner(file(0).absolutePath, gpu)
        val b =
            try {
                MultiTensorRunner(file(1).absolutePath, gpu)
            } catch (t: Throwable) {
                runCatching { a.close() }
                throw t
            }
        val plan =
            try {
                val graphA = RfDetrTensors.graphA(a.inputs, a.outputs, INPUT_SIZE)
                Plan(graphA, RfDetrTensors.graphB(b.inputs, b.outputs, graphA.classes), a, b)
            } catch (t: Throwable) {
                runCatching { a.close() }
                runCatching { b.close() }
                throw t
            }
        Log.i(
            "LumaIndex",
            "RF-DETR graphs: A ${a.inputs.joinToString { it.describe() }} -> " +
                "${a.outputs.joinToString { it.describe() }}; B " +
                "${b.inputs.joinToString { it.describe() }} -> " +
                "${b.outputs.joinToString { it.describe() }}",
        )
        this.plan = plan
    }

    override fun release() {
        val current = plan
        plan = null
        current?.let {
            runCatching { it.a.close() }
            runCatching { it.b.close() }
        }
    }

    override fun warmUp() {
        detect(FloatArray(RfDetrPreprocess.elements(inputSize)))
    }

    /** Convenience for the Decode lane: fills [out] from a bitmap with the RF-DETR convention. */
    fun preprocess(src: Bitmap, out: FloatArray) {
        RfDetrPreprocess.fillFromBitmap(src, out, inputSize)
    }

    override fun detect(rgb: FloatArray): List<RawBox> {
        val scale = inputSize.toFloat()
        return detectNormalized(rgb).map {
            RawBox(it.x1 * scale, it.y1 * scale, it.x2 * scale, it.y2 * scale, it.score, it.classId)
        }
    }

    /**
     * Full two-graph pass: rank graph A's 576 queries, hand the top 300 coordinate rows to graph B,
     * then threshold/NMS/map to normalized boxes.
     */
    fun detectNormalized(rgb: FloatArray): List<RfDetrBox> {
        val current = checkNotNull(plan) { "not prepared" }
        require(rgb.size == RfDetrPreprocess.elements(inputSize)) {
            "detect() takes ${RfDetrPreprocess.elements(inputSize)} normalized NCHW floats, " +
                "got ${rgb.size}"
        }
        val a = current.a.run(mapOf(current.graphA.input.name to rgb))
        val logits = a.getValue(current.graphA.classLogits.name)
        val coords = a.getValue(current.graphA.coords.name)
        val memory = a.getValue(current.graphA.memory.name)
        val queries = current.graphA.queries
        val classes = current.graphA.classes
        val top = RfDetrPostprocess.topK(logits, queries, classes, current.graphB.select)
        val refpoints =
            RfDetrPostprocess.gatherRows(
                coords,
                rowWidth = 4,
                rows = queries,
                indices = top,
                outRows = current.graphB.select,
            )
        val b =
            current.b.run(
                mapOf(
                    current.graphB.memory.name to memory,
                    current.graphB.refpoints.name to refpoints,
                )
            )
        return RfDetrPostprocess.decode(
            boxes = b.getValue(current.graphB.boxes.name),
            logits = b.getValue(current.graphB.logits.name),
            rows = current.graphB.select,
            classes = classes,
        )
    }

    companion object {
        /** Encoder input side; the pinned graphs are fixed at 384. */
        const val INPUT_SIZE: Int = 384
    }
}
