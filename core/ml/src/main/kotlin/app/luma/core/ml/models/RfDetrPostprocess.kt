package app.luma.core.ml.models

import kotlin.math.max
import kotlin.math.min

/** One RF-DETR detection: normalized `xyxy` in the displayed image, already clamped to [0,1]. */
class RfDetrBox(
    val x1: Float,
    val y1: Float,
    val x2: Float,
    val y2: Float,
    val score: Float,
    /** Contiguous COCO-80 id, the indexing `CocoLabels` (`core/ml/pipeline`) uses. */
    val classId: Int,
) {
    override fun toString(): String =
        "RfDetrBox(${classId} $score [${x1},${y1},${x2},${y2}])"
}

/**
 * RF-DETR Nano host post-processing, pure and Android-free so it is unit-tested on the JVM.
 *
 * Graph A (`enc_class[1,576,91]`, `enc_coord[1,576,4]`, `memory[1,576,256]`): rank queries by their
 * best class logit and hand the top [SELECT] coordinate rows to graph B as `refpoint_ts`.
 * Graph B (`boxes[1,300,4]` cxcywh, `logits[1,300,91]`): sigmoid each row's best logit, threshold,
 * cxcywh -> xyxy, per-class NMS, then map COCO-91 ids to the contiguous COCO-80 ids `CocoLabels`
 * expects. Boxes are clamped to the frame because the executor square-stretches the full image (no
 * letterbox padding), so normalized model coordinates are already displayed-image coordinates.
 *
 * COCO-91 convention (the one DETR/RF-DETR exports use): column 0 is the unused "N/A" slot, ids
 * 1..90 are the COCO categories, and 12/26/29/30/45/66/68/69/71/83 are unused holes. If a future
 * export instead emits 91 contiguous 0-based labels, pass a different [classMap] — a shift by one
 * would otherwise label people as bicycles. This is called out as a device-parity check in the
 * build report.
 */
object RfDetrPostprocess {
    /** COCO-91 category ids of the 80 COCO-80 names, in `CocoLabels` order. */
    val COCO80_IDS: IntArray =
        buildList {
                addAll(1..11)
                addAll(13..25)
                addAll(27..28)
                addAll(31..44)
                addAll(46..65)
                add(67)
                add(70)
                addAll(72..82)
                addAll(84..90)
            }
            .toIntArray()

    /** COCO-91 id -> COCO-80 index; `-1` for the N/A slot and every unused hole. */
    val COCO80_BY_COCO91: IntArray =
        IntArray(91) { -1 }.also { table ->
            COCO80_IDS.forEachIndexed { coco80, coco91 -> table[coco91] = coco80 }
        }

    /** The unused COCO-91 ids, kept explicit so the 91->80 test can pin them. */
    val COCO91_HOLES: IntArray = intArrayOf(0, 12, 26, 29, 30, 45, 66, 68, 69, 71, 83)

    /** RF-DETR Nano's fixed proposal count and class width. */
    const val SELECT: Int = 300
    const val CLASSES: Int = 91

    /** Per-model threshold (the YOLO 0.25 in `Yolo26Detector` must not be reused here). */
    const val SCORE_THRESHOLD: Float = 0.45f
    const val NMS_IOU: Float = 0.6f

    /** Blob/consumer bound; RF-DETR's NMS output is already small. */
    const val MAX_DETECTIONS: Int = 100

    /** Indices of the [k] rows whose best class logit is highest, best first. */
    fun topK(logits: FloatArray, rows: Int, classes: Int, k: Int): IntArray {
        require(rows >= 0 && classes > 0)
        require(logits.size >= rows * classes) {
            "logits hold ${logits.size} values, need ${rows * classes}"
        }
        val n = k.coerceIn(0, rows)
        if (n == 0) return IntArray(0)
        val best = FloatArray(rows)
        for (r in 0 until rows) {
            var value = Float.NEGATIVE_INFINITY
            val base = r * classes
            for (c in 0 until classes) {
                val v = logits[base + c]
                if (v > value) value = v
            }
            best[r] = value
        }
        val ranked = (0 until rows).sortedByDescending { best[it] }
        return IntArray(n) { ranked[it] }
    }

    /**
     * Copies [indices] rows out of a `rows x rowWidth` table into exactly [outRows] rows, zero
     * padding any shortfall (graph B requires a fixed [SELECT]-row `refpoint_ts`).
     */
    fun gatherRows(
        src: FloatArray,
        rowWidth: Int,
        rows: Int,
        indices: IntArray,
        outRows: Int,
    ): FloatArray {
        require(rowWidth > 0)
        require(rows >= 0)
        require(src.size >= rows * rowWidth) {
            "source holds ${src.size} values, need ${rows * rowWidth}"
        }
        require(indices.all { it in 0 until rows }) { "row index out of range for $rows rows" }
        val out = FloatArray(outRows.coerceAtLeast(0) * rowWidth)
        val copy = minOf(indices.size, outRows)
        for (i in 0 until copy) {
            System.arraycopy(src, indices[i] * rowWidth, out, i * rowWidth, rowWidth)
        }
        return out
    }

    /** Normalized cxcywh -> normalized xyxy, clamped to the frame; degenerate boxes become empty. */
    fun cxcywhToXyxy(cx: Float, cy: Float, w: Float, h: Float): FloatArray {
        val x1 = (cx - w / 2f).coerceIn(0f, 1f)
        val y1 = (cy - h / 2f).coerceIn(0f, 1f)
        val x2 = (cx + w / 2f).coerceIn(0f, 1f)
        val y2 = (cy + h / 2f).coerceIn(0f, 1f)
        return if (x2 <= x1 || y2 <= y1) FloatArray(0) else floatArrayOf(x1, y1, x2, y2)
    }

    /** Graph B rows -> thresholded, class-mapped, per-class-suppressed detections. */
    fun decode(
        boxes: FloatArray,
        logits: FloatArray,
        rows: Int,
        classes: Int = CLASSES,
        scoreThreshold: Float = SCORE_THRESHOLD,
        nmsIou: Float = NMS_IOU,
        classMap: IntArray = COCO80_BY_COCO91,
        maxDetections: Int = MAX_DETECTIONS,
    ): List<RfDetrBox> {
        require(boxes.size >= rows * 4) { "boxes hold ${boxes.size} values, need ${rows * 4}" }
        require(logits.size >= rows * classes) {
            "logits hold ${logits.size} values, need ${rows * classes}"
        }
        val candidates = ArrayList<RfDetrBox>(rows)
        for (r in 0 until rows) {
            var bestClass = -1
            var bestLogit = Float.NEGATIVE_INFINITY
            val base = r * classes
            for (c in 0 until classes) {
                val v = logits[base + c]
                if (v > bestLogit) {
                    bestLogit = v
                    bestClass = c
                }
            }
            if (bestClass < 0) continue
            val classId = classMap.getOrElse(bestClass) { -1 }
            if (classId < 0) continue
            val score = Geometry.sigmoid(bestLogit)
            if (score < scoreThreshold) continue
            val box =
                cxcywhToXyxy(
                    boxes[r * 4],
                    boxes[r * 4 + 1],
                    boxes[r * 4 + 2],
                    boxes[r * 4 + 3],
                )
            if (box.isEmpty()) continue
            candidates += RfDetrBox(box[0], box[1], box[2], box[3], score, classId)
        }
        return nmsPerClass(candidates, nmsIou)
            .sortedByDescending { it.score }
            .take(maxDetections.coerceAtLeast(0))
    }

    /** Greedy NMS inside a class only: a couch and a chair may share pixels, two chairs may not. */
    fun nmsPerClass(detections: List<RfDetrBox>, iouThreshold: Float): List<RfDetrBox> {
        val kept = ArrayList<RfDetrBox>(detections.size)
        for (d in detections.sortedByDescending { it.score }) {
            if (kept.none { it.classId == d.classId && iou(it, d) > iouThreshold }) kept += d
        }
        return kept
    }

    fun iou(a: RfDetrBox, b: RfDetrBox): Float {
        val ix = max(0f, min(a.x2, b.x2) - max(a.x1, b.x1))
        val iy = max(0f, min(a.y2, b.y2) - max(a.y1, b.y1))
        val intersection = ix * iy
        if (intersection <= 0f) return 0f
        val union =
            (a.x2 - a.x1) * (a.y2 - a.y1) + (b.x2 - b.x1) * (b.y2 - b.y1) - intersection
        return if (union <= 0f) 0f else intersection / union
    }
}
