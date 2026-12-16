package app.luma.feature.editor.video

import androidx.media3.common.Effect
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.GlMatrixTransformation
import kotlinx.serialization.Serializable

/** Source time survives trimming. Pan is the fraction of available travel right or down. */
@Serializable
data class MotionKey(
    val sourceMs: Long,
    val zoom: Float = 1f,
    val x: Float = 0f,
    val y: Float = 0f,
)

internal const val MaxMotionKeys = 64

internal fun validMotion(motion: List<MotionKey>): Boolean =
    motion.size <= MaxMotionKeys && motion.indices.all { i ->
        val key = motion[i]
        key.sourceMs >= 0 && (i == 0 || key.sourceMs > motion[i - 1].sourceMs) &&
            key.zoom in 1f..4f && key.x in -1f..1f && key.y in -1f..1f
    }

/** Hold outside the track and ease to rest at each key. Inline so rendering creates no pose objects. */
private inline fun <T> sampleMotion(
    keys: List<MotionKey>,
    ms: Double,
    result: (Float, Float, Float) -> T,
): T {
    if (keys.isEmpty()) return result(1f, 0f, 0f)
    var low = 0
    var high = keys.lastIndex
    while (low < high) {
        val mid = (low + high) ushr 1
        if (keys[mid].sourceMs < ms) low = mid + 1 else high = mid
    }
    val b = keys[low]
    if (low == 0 || ms >= b.sourceMs) return result(b.zoom, b.x, b.y)
    val a = keys[low - 1]
    val u = ((ms - a.sourceMs) / (b.sourceMs - a.sourceMs)).toFloat()
    val t = u * u * (3f - 2f * u)
    return result(
        a.zoom + (b.zoom - a.zoom) * t,
        a.x + (b.x - a.x) * t,
        a.y + (b.y - a.y) * t,
    )
}

internal fun keyAt(keys: List<MotionKey>, ms: Long): MotionKey =
    sampleMotion(keys, ms.toDouble()) { zoom, x, y -> MotionKey(ms, zoom, x, y) }

@androidx.annotation.OptIn(UnstableApi::class)
internal fun motionEffect(motion: List<MotionKey>, sourceStart: Long, rate: Float): Effect {
    // MatrixTransformation's default conversion allocates an array per frame. Supply GL directly.
    val matrix = FloatArray(16)
    matrix[10] = 1f
    matrix[15] = 1f
    return GlMatrixTransformation { timeUs ->
        sampleMotion(motion, sourceStart + timeUs / 1000.0 * rate) { zoom, x, y ->
            matrix[0] = zoom
            matrix[5] = zoom
            // NDC is Y-up. Limit translation to the overscan to keep every edge covered.
            matrix[12] = (1f - zoom) * x
            matrix[13] = (zoom - 1f) * y
            matrix
        }
    }
}
