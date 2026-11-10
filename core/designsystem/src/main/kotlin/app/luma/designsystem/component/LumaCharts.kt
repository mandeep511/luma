package app.luma.designsystem.component

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaProbe
import app.luma.designsystem.theme.LumaChartColors
import app.luma.designsystem.theme.LumaTheme
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Diagnostics chart primitives (docs/design/diagnostics.md 4 and 5). Each chart is one Spacer
// drawn with drawWithCache: paths, strokes and hatches are built once per size, and the series is
// re-read in the draw lambda only when its owner commits a tick (at most 4 Hz). Rebuilding a line
// rewinds a cached Path; nothing is allocated per frame or per tick, and nothing recomposes.

// Series

/**
 * A fixed-capacity ring of samples (oldest first), written off the composition and published by
 * [commit]. Writes are not observed; one [commit] per tick invalidates the charts that read it, in
 * draw only. Main thread (or the frame clock) only.
 */
@Stable
class LumaRingSeries(val capacity: Int) {
    private val values = FloatArray(capacity)
    private var head = 0
    /** Samples held (at most [capacity]). */
    var size = 0
        private set

    private var version by mutableIntStateOf(0)

    fun push(value: Float) {
        values[head] = value
        head = (head + 1) % capacity
        if (size < capacity) size++
    }

    /** Publishes everything pushed since the last commit. */
    fun commit() {
        version++
    }

    fun clear() {
        head = 0
        size = 0
        version++
    }

    /** Sample [i], 0 = oldest. */
    operator fun get(i: Int): Float {
        val start = if (size < capacity) 0 else head
        return values[(start + i) % capacity]
    }

    /** Reads the publish counter so a draw lambda re-runs on [commit]. */
    internal fun observe(): Int = version
}

/** Fixed bins (histogram buckets, stacked segments), published by [commit]. */
@Stable
class LumaBarSeries(val count: Int) {
    private val values = FloatArray(count)
    private var version by mutableIntStateOf(0)

    /** Bucket index (fractional) of the deadline, or -1 for none. */
    var deadline = -1f
    /** Percentile markers as fractional bucket positions, or -1 for none. */
    var p50 = -1f
    var p95 = -1f
    var p99 = -1f

    operator fun set(i: Int, value: Float) {
        values[i] = value
    }

    operator fun get(i: Int): Float = values[i]

    fun commit() {
        version++
    }

    internal fun observe(): Int = version
}

/**
 * Lane timeline data (diagnostics.md 4.4): segments on lanes (gpu, npu, cpu-big, cpu-little,
 * decode, net) with a class 0..4, plus preemption markers. Parallel primitive rings, so adding a
 * segment allocates nothing. Times are milliseconds on one monotonic clock; [commit] stamps the
 * draw time.
 */
@Stable
class LumaLaneSeries(val capacity: Int = 2048, val markerCapacity: Int = 64) {
    private val lane = IntArray(capacity)
    private val cls = IntArray(capacity)
    private val start = LongArray(capacity)
    private val duration = FloatArray(capacity)
    private var head = 0
    var size = 0
        private set

    private val markerLane = IntArray(markerCapacity)
    private val markerAt = LongArray(markerCapacity)
    private var markerHead = 0
    var markerCount = 0
        private set

    /** Time (ms) the last [commit] drew up to: the right edge of the chart. */
    var nowMillis = 0L
        private set

    private var version by mutableIntStateOf(0)

    fun add(lane: Int, cls: Int, startMillis: Long, durationMillis: Float) {
        this.lane[head] = lane
        this.cls[head] = cls
        start[head] = startMillis
        duration[head] = durationMillis
        head = (head + 1) % capacity
        if (size < capacity) size++
    }

    fun addPreemption(lane: Int, atMillis: Long) {
        markerLane[markerHead] = lane
        markerAt[markerHead] = atMillis
        markerHead = (markerHead + 1) % markerCapacity
        if (markerCount < markerCapacity) markerCount++
    }

    fun commit(nowMillis: Long) {
        this.nowMillis = nowMillis
        version++
    }

    internal fun observe(): Int = version

    private fun index(i: Int): Int = ((if (size < capacity) 0 else head) + i) % capacity

    internal fun laneAt(i: Int) = lane[index(i)]

    internal fun classAt(i: Int) = cls[index(i)]

    internal fun startAt(i: Int) = start[index(i)]

    internal fun durationAt(i: Int) = duration[index(i)]

    private fun markerIndex(i: Int): Int =
        ((if (markerCount < markerCapacity) 0 else markerHead) + i) % markerCapacity

    internal fun markerLaneAt(i: Int) = markerLane[markerIndex(i)]

    internal fun markerTimeAt(i: Int) = markerAt[markerIndex(i)]
}

// Sparkline

/**
 * Sparkline (diagnostics.md 4.1, 150 x 36dp): a 2dp round line over a 10% area wash, an 8dp end dot
 * with a 2dp surface ring, and an optional [target] hairline. Newest sample at the end edge; the x
 * step comes from the series capacity, so a filling series grows from the end. [min] and [max] null
 * scale to the data.
 */
@Composable
fun LumaSparkline(
    series: LumaRingSeries,
    modifier: Modifier = Modifier,
    min: Float? = null,
    max: Float? = null,
    target: Float? = null,
    showArea: Boolean = true,
    contentDescription: String? = null,
) {
    lumaProbe("LumaSparkline")
    val chart = LumaTheme.components.chart
    Spacer(
        modifier
            .then(
                if (contentDescription != null)
                    Modifier.semantics { this.contentDescription = contentDescription }
                else Modifier
            )
            .drawWithCache {
                val line = Path()
                val area = Path()
                val lineStroke = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val hair = 1.dp.toPx()
                val dot = 4.dp.toPx()
                val ring = 2.dp.toPx()
                // Leave room for the end dot so it is never clipped.
                val pad = dot + ring
                onDrawBehind {
                    series.observe()
                    val n = series.size
                    if (n == 0) return@onDrawBehind
                    var lo = min ?: Float.MAX_VALUE
                    var hi = max ?: -Float.MAX_VALUE
                    if (min == null || max == null) {
                        for (i in 0 until n) {
                            val v = series[i]
                            if (min == null && v < lo) lo = v
                            if (max == null && v > hi) hi = v
                        }
                    }
                    if (hi - lo < 1e-6f) hi = lo + 1f
                    val w = size.width - pad
                    val h = size.height - pad * 2f
                    val step = if (series.capacity > 1) w / (series.capacity - 1) else 0f
                    val x0 = w - (n - 1) * step
                    line.rewind()
                    for (i in 0 until n) {
                        val x = x0 + i * step
                        val y = pad + h * (1f - ((series[i] - lo) / (hi - lo)).coerceIn(0f, 1f))
                        if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
                    }
                    if (target != null) {
                        val ty = pad + h * (1f - ((target - lo) / (hi - lo)).coerceIn(0f, 1f))
                        drawLine(chart.grid, Offset(0f, ty), Offset(size.width, ty), hair)
                    }
                    if (showArea && n > 1) {
                        area.rewind()
                        area.addPath(line)
                        area.lineTo(x0 + (n - 1) * step, pad + h)
                        area.lineTo(x0, pad + h)
                        area.close()
                        drawPath(area, chart.accent, alpha = chart.areaAlpha)
                    }
                    drawPath(line, chart.accent, style = lineStroke)
                    val ex = x0 + (n - 1) * step
                    val ey = pad + h * (1f - ((series[n - 1] - lo) / (hi - lo)).coerceIn(0f, 1f))
                    drawCircle(chart.surface, dot + ring, Offset(ex, ey))
                    drawCircle(chart.accent, dot, Offset(ex, ey))
                }
            }
    )
}

// Histogram

/**
 * Frame-time histogram (diagnostics.md 4.2): bars with 2dp gaps and 2.5dp rounded data ends on a
 * square baseline; log y by default ([logY]). Bars past [LumaBarSeries.deadline] use the hatch fill
 * (alert tint plus 45 degree lines), the deadline is a 1.5dp alert line, p50 and p99 are
 * label-colour markers and p95 an accent 2dp marker with an 8dp dot and a 2dp surface ring. Pair it
 * with a table view for a non-visual path.
 */
@Composable
fun LumaHistogram(
    series: LumaBarSeries,
    modifier: Modifier = Modifier,
    logY: Boolean = true,
    contentDescription: String? = null,
) {
    lumaProbe("LumaHistogram")
    val chart = LumaTheme.components.chart
    Spacer(
        modifier
            .then(
                if (contentDescription != null)
                    Modifier.semantics { this.contentDescription = contentDescription }
                else Modifier
            )
            .drawWithCache {
                val gap = 2.dp.toPx()
                val capR = CornerRadius(2.5.dp.toPx())
                val top = 8.dp.toPx()
                val hatch = hatchLines(size.width, size.height, 4.dp.toPx())
                val hatchStroke = Stroke(1.dp.toPx())
                val deadlineW = 1.5.dp.toPx()
                val markerW = 1.dp.toPx()
                val p95W = 2.dp.toPx()
                val dot = 4.dp.toPx()
                val ring = 2.dp.toPx()
                onDrawBehind {
                    series.observe()
                    val n = series.count
                    if (n == 0) return@onDrawBehind
                    var peak = 0f
                    for (i in 0 until n) peak = max(peak, series[i])
                    val barW = (size.width - gap * (n - 1)) / n
                    val chartH = size.height - top
                    val denom = if (logY) ln(1f + peak) else peak
                    val deadline = series.deadline
                    drawLine(
                        chart.grid,
                        Offset(0f, size.height),
                        Offset(size.width, size.height),
                        markerW,
                    )
                    for (i in 0 until n) {
                        val v = series[i]
                        if (v <= 0f || denom <= 0f) continue
                        val share = (if (logY) ln(1f + v) else v) / denom
                        val h = max(capR.y * 2f, chartH * share)
                        val x = i * (barW + gap)
                        val y = size.height - h
                        val over = deadline >= 0f && i + 0.5f > deadline
                        drawBar(
                            x,
                            y,
                            barW,
                            h,
                            capR,
                            if (over) chart.alert else chart.label,
                            if (over) 0.35f else 0.55f,
                        )
                        if (over) {
                            clipRect(x, y, x + barW, size.height) {
                                drawPath(hatch, chart.alert, alpha = 0.8f, style = hatchStroke)
                            }
                        }
                    }
                    fun xAt(pos: Float) = pos * (barW + gap) - gap / 2f
                    if (deadline >= 0f) {
                        val x = xAt(deadline)
                        drawLine(chart.alert, Offset(x, 0f), Offset(x, size.height), deadlineW)
                    }
                    if (series.p50 >= 0f) {
                        val x = xAt(series.p50)
                        drawLine(chart.label, Offset(x, top), Offset(x, size.height), markerW)
                    }
                    if (series.p99 >= 0f) {
                        val x = xAt(series.p99)
                        drawLine(chart.label, Offset(x, top), Offset(x, size.height), markerW)
                    }
                    if (series.p95 >= 0f) {
                        val x = xAt(series.p95)
                        drawLine(chart.accent, Offset(x, top), Offset(x, size.height), p95W)
                        drawCircle(chart.surface, dot + ring, Offset(x, top))
                        drawCircle(chart.accent, dot, Offset(x, top))
                    }
                }
            }
    )
}

/** A bar with a rounded data end and a square baseline. */
private fun DrawScope.drawBar(
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    r: CornerRadius,
    color: androidx.compose.ui.graphics.Color,
    alpha: Float,
) {
    drawRoundRect(color, Offset(x, y), Size(w, h), r, alpha = alpha)
    val square = min(h, r.y)
    // Square off the baseline corners without overdrawing the bar's own alpha.
    clipRect(x, y + h - square, x + w, y + h) {
        drawRect(color, Offset(x, y + h - square * 2f), Size(w, square * 2f), alpha = alpha)
    }
}

/** 45 degree hatch lines across a w x h area, built once per size. */
private fun hatchLines(w: Float, h: Float, spacing: Float): Path {
    val path = Path()
    var x = -h
    while (x < w) {
        path.moveTo(x, h)
        path.lineTo(x + h, 0f)
        x += spacing
    }
    return path
}

// Lane timeline

/** Lane timeline metrics (diagnostics.md 4.4). */
object LumaLaneTimelineDefaults {
    val LaneHeight: Dp = 22.dp
    val LabelWidth: Dp = 72.dp
    /** A class letter appears once a segment is at least this wide. */
    val LetterMinWidth: Dp = 12.dp
    val MarkerTriangle: Dp = 9.dp
    /** Class letters C0..C4 drawn on wide segments. */
    val ClassLetters: List<String> = listOf("0", "1", "2", "3", "4")
    /** The speculative class, drawn with the hatch overlay. */
    const val HATCHED_CLASS = 2
}

/**
 * The lane timeline (diagnostics.md 4.4): one 22dp row per lane on a shared time axis, the last
 * [windowMillis] up to [LumaLaneSeries.nowMillis] at the end edge. Segments are filled with the
 * class ramp ([LumaChartColors.classes]); the speculative class gets the hatch overlay; a class
 * letter appears on segments at least 12dp wide; a preemption marker is a 1.5dp line through the
 * lane plus a 9dp triangle above it.
 *
 * The canvas redraws only when the series commits (4 Hz). Between commits [nowMillis] (a frame
 * clock read in the graphics layer, or null to step) slides the recorded drawing left, so the
 * timeline eases instead of stepping, with no re-record. Under reduced motion or power saver pass
 * null.
 */
@Composable
fun LumaLaneTimeline(
    series: LumaLaneSeries,
    lanes: List<String>,
    windowMillis: Long,
    modifier: Modifier = Modifier,
    nowMillis: (() -> Long)? = null,
    contentDescription: String? = null,
) {
    lumaProbe("LumaLaneTimeline")
    val chart = LumaTheme.components.chart
    val measurer = rememberTextMeasurer(cacheSize = 8)
    val letterStyle = LumaTheme.typography.knobValue
    val labelStyle = LumaTheme.typography.chartAxis
    val labelColor = chart.label
    val laneCount = lanes.size
    val laneH = LumaLaneTimelineDefaults.LaneHeight
    Row(
        modifier
            .fillMaxWidth()
            .then(
                if (contentDescription != null)
                    Modifier.semantics { this.contentDescription = contentDescription }
                else Modifier
            )
    ) {
        Column(Modifier.width(LumaLaneTimelineDefaults.LabelWidth)) {
            lanes.forEach { name ->
                Box(Modifier.height(laneH), contentAlignment = Alignment.CenterStart) {
                    LumaText(name, style = labelStyle, color = labelColor, maxLines = 1)
                }
            }
        }
        Box(Modifier.weight(1f).height(laneH * laneCount).clipToBounds()) {
            Spacer(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val clock = nowMillis
                        if (clock != null && windowMillis > 0L) {
                            val ahead = (clock() - series.nowMillis).coerceIn(0L, windowMillis)
                            translationX = -size.width * ahead / windowMillis.toFloat()
                        }
                    }
                    .drawWithCache {
                        val rowH = laneH.toPx()
                        val inset = 3.dp.toPx()
                        val hatch = hatchLines(size.width, size.height, 4.dp.toPx())
                        val hatchStroke = Stroke(1.dp.toPx())
                        val letterMin = LumaLaneTimelineDefaults.LetterMinWidth.toPx()
                        val letters =
                            Array(LumaLaneTimelineDefaults.ClassLetters.size) {
                                measurer.measure(
                                    LumaLaneTimelineDefaults.ClassLetters[it],
                                    letterStyle,
                                )
                            }
                        val markerW = 1.5.dp.toPx()
                        val tri = LumaLaneTimelineDefaults.MarkerTriangle.toPx()
                        val triangle =
                            Path().apply {
                                moveTo(-tri / 2f, 0f)
                                lineTo(tri / 2f, 0f)
                                lineTo(0f, tri * 0.8f)
                                close()
                            }
                        val r = CornerRadius(2.dp.toPx())
                        val grid = 1.dp.toPx()
                        onDrawBehind {
                            series.observe()
                            val window = windowMillis.toFloat()
                            if (window <= 0f) return@onDrawBehind
                            val right = series.nowMillis
                            val left = right - windowMillis
                            for (l in 1 until laneCount) {
                                val y = l * rowH
                                drawLine(chart.grid, Offset(0f, y), Offset(size.width, y), grid)
                            }
                            for (i in 0 until series.size) {
                                val lane = series.laneAt(i)
                                if (lane !in 0 until laneCount) continue
                                val s = series.startAt(i)
                                val d = series.durationAt(i)
                                val end = s + d
                                if (end < left || s > right) continue
                                val x0 = ((s - left) / window * size.width).coerceAtLeast(0f)
                                val x1 =
                                    ((end - left) / window * size.width).coerceAtMost(size.width)
                                val w = max(1f, x1 - x0)
                                val y = lane * rowH + inset
                                val h = rowH - inset * 2f
                                val c = series.classAt(i)
                                drawRoundRect(chart.classColor(c), Offset(x0, y), Size(w, h), r)
                                if (c == LumaLaneTimelineDefaults.HATCHED_CLASS) {
                                    clipRect(x0, y, x0 + w, y + h) {
                                        drawPath(
                                            hatch,
                                            chart.classInkColor(c),
                                            alpha = 0.35f,
                                            style = hatchStroke,
                                        )
                                    }
                                }
                                if (w >= letterMin && c in letters.indices) {
                                    val t = letters[c]
                                    drawText(
                                        t,
                                        chart.classInkColor(c),
                                        Offset(
                                            x0 + (w - t.size.width) / 2f,
                                            y + (h - t.size.height) / 2f,
                                        ),
                                    )
                                }
                            }
                            for (i in 0 until series.markerCount) {
                                val lane = series.markerLaneAt(i)
                                if (lane !in 0 until laneCount) continue
                                val at = series.markerTimeAt(i)
                                if (at < left || at > right) continue
                                val x = (at - left) / window * size.width
                                val y0 = lane * rowH
                                drawLine(chart.alert, Offset(x, y0), Offset(x, y0 + rowH), markerW)
                                translate(x, max(0f, y0 - tri * 0.8f + inset)) {
                                    drawPath(triangle, chart.alert)
                                }
                            }
                        }
                    }
            )
        }
    }
}

/**
 * "While a finger is on a chart, that chart stops updating" (diagnostics.md 6): reports a hold on
 * pointer down and its end 1.5s after the pointer lifts, so the owner can pause its commits.
 * Pointer handling only; it consumes nothing, so scrolling still works.
 */
fun Modifier.lumaChartHold(onHoldChange: (Boolean) -> Unit): Modifier =
    this.then(ChartHoldModifier(onHoldChange))

private fun ChartHoldModifier(onHoldChange: (Boolean) -> Unit): Modifier =
    Modifier.pointerInput(Unit) {
        var release: Job? = null
        kotlinx.coroutines.coroutineScope {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                release?.cancel()
                onHoldChange(true)
                waitForUpOrCancellation()
                release = launch {
                    delay(CHART_HOLD_RELEASE_MILLIS)
                    onHoldChange(false)
                }
            }
        }
    }

/** A chart resumes updating this long after the finger lifts. */
const val CHART_HOLD_RELEASE_MILLIS = 1_500L
