package app.luma.feature.diagnostics.data

import app.luma.core.telemetry.HistogramData
import app.luma.core.telemetry.Level
import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.model.Status
import kotlin.math.ln

/** What every builder needs. Cheap to create; built once per tick on an IO thread. */
class BuildCtx(
    val src: MetricSource,
    /** Current recording level, so slots can say "Recording is off" or "needs Full". */
    val level: Int,
    val nowMs: Long,
    /** Frame deadline in microseconds, from `frame.refresh_hz` (60 Hz until known). */
    val deadlineUs: Double,
    val live: LiveBuffers? = null,
) {
    fun gate(hasData: Boolean, needsFull: Boolean = false): Gate =
        when {
            level == Level.OFF && !src.hasAnyData -> Gate.LevelOff
            needsFull && level < Level.FULL && !hasData -> Gate.NeedsFull
            !hasData -> Gate.NoData
            else -> Gate.Open
        }
}

/** Rolling 60-sample buffers for Live sparklines (Live has no windows to read back). */
class LiveBuffers(val size: Int = 60) {
    private val thermal = FloatArray(size)
    private var thermalN = 0

    fun pushThermal(v: Float) {
        if (thermalN < size) thermal[thermalN++] = v
        else {
            System.arraycopy(thermal, 1, thermal, 0, size - 1)
            thermal[size - 1] = v
        }
    }

    fun thermalSnapshot(): FloatArray = thermal.copyOf(thermalN)
}

/** Frames recorded while Diagnostics itself was on screen never count toward product numbers. */
val Product: LabelFilter = { it.getOrNull(0) != "Diagnostics" }

internal fun HistogramData?.q(p: Double): Double =
    if (this == null || count <= 0L) Double.NaN else percentile(p)

/** Overrun below the first bucket is "no overrun" (the histogram clamps zero into bucket 0). */
internal fun overrunUs(v: Double): Double = if (v.isNaN()) v else if (v < 300.0) 0.0 else v

internal fun ratio(n: Long, d: Long): Double = if (d <= 0L) Double.NaN else n.toDouble() / d

internal fun clamp01(v: Double): Float = if (v.isNaN()) 0f else v.coerceIn(0.0, 1.0).toFloat()

/** Log scale 0..1 for counts spanning orders of magnitude (queue depth bars). */
internal fun logFraction(n: Long, full: Long = 1000L): Float =
    clamp01(ln(1.0 + n) / ln(1.0 + full))

internal fun statusOfRatio(v: Double, target: Double): Status =
    when {
        v.isNaN() -> Status.None
        v <= target * 0.7 -> Status.Ok
        v <= target -> Status.Near
        else -> Status.Over
    }

/** Sum of the live or stored gauge across every series of [name]; null when none was ever set. */
internal fun MetricSource.gaugeSum(name: String): Long? {
    var total = 0L
    var any = false
    for (labels in seriesOf(name)) {
        val v = gauge(key(name, *labels.toTypedArray())) ?: continue
        total += v
        any = true
    }
    return if (any) total else null
}

internal val ClassNames = listOf("Interactive", "Visible", "Speculative", "Bulk", "Opportunistic")
