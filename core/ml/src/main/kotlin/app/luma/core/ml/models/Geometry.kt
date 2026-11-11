package app.luma.core.ml.models

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Pure post-processing math (host-testable, no Android). */
object Geometry {
    /**
     * YuNet 2023mar decode (OpenCV FaceDetectorYN): per stride s in {8,16,32}, a grid of
     * `(size/s)^2` priors; score = sqrt(cls * obj); box centre `(col + dx) * s`, size `exp(dw) *
     * s`; landmarks `(col + kx) * s`. Then NMS.
     */
    fun decodeYuNet(
        outputs: Map<String, FloatArray>,
        size: Int,
        scoreThreshold: Float = 0.6f,
        nmsThreshold: Float = 0.3f,
    ): List<RawFace> {
        val faces = ArrayList<RawFace>()
        for (s in intArrayOf(8, 16, 32)) {
            val cls = outputs["cls_$s"] ?: continue
            val obj = outputs["obj_$s"] ?: continue
            val bbox = outputs["bbox_$s"] ?: continue
            val kps = outputs["kps_$s"] ?: continue
            val cols = size / s
            val n = minOf(cls.size, cols * cols)
            for (i in 0 until n) {
                val score = sqrt(cls[i].coerceIn(0f, 1f) * obj[i].coerceIn(0f, 1f))
                if (score < scoreThreshold) continue
                val r = i / cols
                val c = i % cols
                val cx = (c + bbox[i * 4]) * s
                val cy = (r + bbox[i * 4 + 1]) * s
                val w = exp(bbox[i * 4 + 2]) * s
                val h = exp(bbox[i * 4 + 3]) * s
                val raw = FloatArray(10)
                for (k in 0 until 5) {
                    raw[2 * k] = (c + kps[i * 10 + 2 * k]) * s
                    raw[2 * k + 1] = (r + kps[i * 10 + 2 * k + 1]) * s
                }
                // YuNet emits (right eye, left eye, nose, right mouth, left mouth); ArcFace's
                // template is (left eye, right eye, nose, left mouth, right mouth). Mapping the
                // wrong order mirrors/distorts the crop and produces near-random identities.
                val lm =
                    floatArrayOf(
                        raw[2],
                        raw[3],
                        raw[0],
                        raw[1],
                        raw[4],
                        raw[5],
                        raw[8],
                        raw[9],
                        raw[6],
                        raw[7],
                    )
                faces += RawFace(cx - w / 2, cy - h / 2, w, h, score, lm)
            }
        }
        return nms(faces, nmsThreshold)
    }

    fun nms(faces: List<RawFace>, iouThreshold: Float): List<RawFace> {
        val sorted = faces.sortedByDescending { it.score }
        val keep = ArrayList<RawFace>()
        for (f in sorted) if (keep.none { iou(it, f) > iouThreshold }) keep += f
        return keep
    }

    fun iou(a: RawFace, b: RawFace): Float {
        val ix = max(0f, min(a.x + a.w, b.x + b.w) - max(a.x, b.x))
        val iy = max(0f, min(a.y + a.h, b.y + b.h) - max(a.y, b.y))
        val inter = ix * iy
        val union = a.w * a.h + b.w * b.h - inter
        return if (union <= 0f) 0f else inter / union
    }

    /** ArcFace 112x112 reference landmarks (eyes, nose, mouth corners). */
    val ARCFACE_TEMPLATE: FloatArray =
        floatArrayOf(
            38.2946f,
            51.6963f,
            73.5318f,
            51.5014f,
            56.0252f,
            71.7366f,
            41.5493f,
            92.3655f,
            70.7299f,
            92.2041f,
        )

    /**
     * Least-squares similarity transform (Umeyama, no reflection) mapping [src] points onto [dst].
     * Returns `[a, b, tx, ty]` for `x' = a*x - b*y + tx`, `y' = b*x + a*y + ty`.
     */
    fun similarity(src: FloatArray, dst: FloatArray): FloatArray {
        val n = src.size / 2
        var sx = 0.0
        var sy = 0.0
        var dx = 0.0
        var dy = 0.0
        for (i in 0 until n) {
            sx += src[2 * i]
            sy += src[2 * i + 1]
            dx += dst[2 * i]
            dy += dst[2 * i + 1]
        }
        sx /= n
        sy /= n
        dx /= n
        dy /= n
        var num1 = 0.0
        var num2 = 0.0
        var den = 0.0
        for (i in 0 until n) {
            val px = src[2 * i] - sx
            val py = src[2 * i + 1] - sy
            val qx = dst[2 * i] - dx
            val qy = dst[2 * i + 1] - dy
            num1 += px * qx + py * qy
            num2 += px * qy - py * qx
            den += px * px + py * py
        }
        if (den == 0.0) return floatArrayOf(1f, 0f, 0f, 0f)
        val a = num1 / den
        val b = num2 / den
        val tx = dx - (a * sx - b * sy)
        val ty = dy - (b * sx + a * sy)
        return floatArrayOf(a.toFloat(), b.toFloat(), tx.toFloat(), ty.toFloat())
    }

    fun l2Normalize(v: FloatArray): FloatArray {
        var ss = 0.0
        for (x in v) ss += x.toDouble() * x
        if (ss <= 0.0) return v
        val inv = (1.0 / sqrt(ss)).toFloat()
        for (i in v.indices) v[i] *= inv
        return v
    }

    fun sigmoid(x: Float): Float = 1f / (1f + exp(-x))
}
