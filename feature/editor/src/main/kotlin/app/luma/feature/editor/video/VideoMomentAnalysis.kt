package app.luma.feature.editor.video

import app.luma.core.data.ml.RuntimeSnapshot
import app.luma.core.model.IndexingPhase
import app.luma.core.model.WaitReason
import kotlin.math.abs
import kotlinx.coroutines.yield

internal const val SAMPLE_SIZE = 64

internal data class MomentFrame(val timeMs: Long, val group: Int)

/** Uniform coverage until the gap would hide short events. Then compare only within bursts. */
internal fun momentPlan(durationMs: Long, state: RuntimeSnapshot?): List<MomentFrame> {
    val constrained =
        state == null ||
            state.phase == IndexingPhase.Running ||
            state.phase == IndexingPhase.FinishingNow ||
            state.waitingFor == WaitReason.Thermal ||
            state.waitingFor == WaitReason.PowerSaver ||
            state.waitingFor == WaitReason.BatteryLow
    val limit = if (constrained) 15 else 24
    val count = (durationMs / 750L).coerceIn(9L, limit.toLong()).toInt()
    if (durationMs <= count * 2_500L) {
        return List(count) { MomentFrame(durationMs * (2 * it + 1) / (2 * count), 0) }
    }
    val groups = limit / 3
    return List(limit) { i ->
        val group = i / 3
        val center = durationMs * (2 * group + 1) / (2 * groups)
        MomentFrame(center + (i % 3 - 1) * 1_500L, group)
    }
}

/** The decoder writes packed RGB into the supplied buffer and returns the valid pixel count. */
internal suspend fun analyzeFrames(
    plan: List<MomentFrame>,
    durationMs: Long,
    decode: (Long, IntArray) -> Int,
): VideoMomentResult {
    var previous = IntArray(SAMPLE_SIZE * SAMPLE_SIZE)
    var current = IntArray(previous.size)
    var previousSize = 0
    var previousTime = 0L
    var previousGroup = -1
    var decoded = 0
    val samples = ArrayList<VideoMomentMath.MotionSample>(plan.size)
    for (frame in plan) {
        yield()
        val size = decode(frame.timeMs, current)
        if (size == 0) {
            previousSize = 0
            continue
        }
        decoded++
        var clipped = 0
        var signed = 0
        var absolute = 0
        val compare = previousSize == size && previousGroup == frame.group
        for (i in 0 until size) {
            val rgb = current[i]
            val luma =
                (77 * (rgb shr 16 and 255) + 150 * (rgb shr 8 and 255) + 29 * (rgb and 255)) shr 8
            current[i] = luma
            if (compare) {
                val delta = luma - previous[i]
                signed += delta
                absolute += abs(delta)
                if (luma !in 10..245 || previous[i] !in 10..245) clipped++
            }
        }
        if (compare) {
            // A global exposure ramp changes most pixels in one direction. Prefer changes
            // with both signs and usable midtones. Keep the raw measurement for the UI.
            val motion = absolute / (255f * size)
            val residual = (absolute - abs(signed)) / (255f * size)
            val activity = residual.coerceAtMost(0.25f) * (1f - clipped.toFloat() / size)
            samples +=
                VideoMomentMath.MotionSample(
                    (previousTime + frame.timeMs) / 2,
                    motion,
                    activity,
                    frame.group,
                )
        }
        val swap = previous
        previous = current
        current = swap
        previousSize = size
        previousTime = frame.timeMs
        previousGroup = frame.group
    }
    if (samples.size < 3) return VideoMomentResult.Failed("Too few frames could be read.")
    val suggestion =
        VideoMomentMath.suggestion(samples, durationMs) ?: return VideoMomentResult.None
    return VideoMomentResult.Found(suggestion.copy(sampledFrames = decoded))
}
