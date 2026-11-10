package app.luma.feature.diagnostics.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.core.telemetry.live.FrameRing
import app.luma.feature.diagnostics.model.HistogramView
import app.luma.feature.diagnostics.model.MeterData
import app.luma.feature.diagnostics.model.RangeBarData
import app.luma.feature.diagnostics.model.Seg
import app.luma.feature.diagnostics.model.Series
import app.luma.feature.diagnostics.model.Status
import app.luma.feature.diagnostics.state.RibbonState
import kotlin.math.ln
import kotlin.math.max

/*
 * Chart primitives, feature-local (telemetry.md section 12 "HistogramBars, FrameStrip, LaneTimeline
 * are canvas, in this feature"). Rules from diagnostics.md section 5: bars at most 24 dp thick with
 * a 4 dp rounded data end, 2 dp lines, 8 dp markers with a 2 dp surface ring, areas at 10 percent,
 * 2 dp gaps between touching fills, text never wears a series colour.
 *
 * Every chart draws from immutable data inside drawWithCache / drawBehind and never allocates in
 * the draw lambda beyond the cached Path objects. Live charts (ribbon, strip, timeline) read a
 * version counter in the draw lambda only, so an update invalidates draw, not composition.
 */

private fun statusColor(s: Status, c: DiagColors, normal: Color): Color =
    if (s == Status.Over) c.error else normal

/** 2 dp line with a 10% area wash and an end dot (section 5). `series` values are 0..1. */
@Composable
fun Sparkline(
    series: Series,
    modifier: Modifier = Modifier,
    description: String,
    width: Dp? = null,
    height: Dp = 36.dp,
) {
    val colors = rememberDiagColors()
    val sized =
        if (width != null) modifier.size(width, height) else modifier.fillMaxWidth().height(height)
    Spacer(
        sized
            .semantics { contentDescription = description }
            .drawWithCache {
                val v = series.values
                val line = Path()
                val area = Path()
                val pad = 4.dp.toPx()
                val w = size.width - pad * 2
                val h = size.height - pad * 2
                var endX = 0f
                var endY = 0f
                if (v.size >= 2) {
                    for (i in v.indices) {
                        val x = pad + w * i / (v.size - 1)
                        val y = pad + h * (1f - v[i].coerceIn(0f, 1f))
                        if (i == 0) {
                            line.moveTo(x, y)
                            area.moveTo(x, size.height)
                            area.lineTo(x, y)
                        } else {
                            line.lineTo(x, y)
                            area.lineTo(x, y)
                        }
                        endX = x
                        endY = y
                    }
                    area.lineTo(endX, size.height)
                    area.close()
                }
                onDrawBehind {
                    if (v.size < 2) {
                        drawLine(
                            colors.grid,
                            Offset(0f, size.height / 2),
                            Offset(size.width, size.height / 2),
                            1.dp.toPx(),
                        )
                        return@onDrawBehind
                    }
                    drawPath(area, colors.accent.copy(alpha = 0.10f))
                    drawPath(
                        line,
                        colors.accent,
                        style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                    drawCircle(colors.surface, 5.dp.toPx(), Offset(endX, endY))
                    drawCircle(colors.accent, 3.dp.toPx(), Offset(endX, endY))
                }
            }
    )
}

/** Track plus fill plus an optional target tick. ratio < 0 draws nothing (value text only). */
@Composable
fun MeterBar(m: MeterData, modifier: Modifier = Modifier, height: Dp = 6.dp) {
    if (m.ratio < 0f) return
    val colors = rememberDiagColors()
    Spacer(
        modifier
            .fillMaxWidth()
            .height(height + 6.dp)
            .semantics {
                contentDescription =
                    "${m.label}: ${m.valueText}" +
                        (if (m.status != Status.None) ", ${m.status.word}" else "")
            }
            .drawBehind {
                val h = height.toPx()
                val top = (size.height - h) / 2
                val r = CornerRadius(h / 2)
                drawRoundRect(colors.track, Offset(0f, top), Size(size.width, h), r)
                val fill = size.width * m.ratio.coerceIn(0f, 1f)
                if (fill > 0f) {
                    drawRoundRect(
                        statusColor(m.status, colors, colors.accent),
                        Offset(0f, top),
                        Size(max(fill, h), h),
                        r,
                    )
                }
                if (m.tick in 0f..1f) {
                    val x = size.width * m.tick
                    drawLine(
                        colors.content,
                        Offset(x, top - 3.dp.toPx()),
                        Offset(x, top + h + 3.dp.toPx()),
                        1.5.dp.toPx(),
                    )
                }
            }
    )
}

/** Bullet bar: bar = p95, tick = p50, hairline = target (bars at most 24 dp, 10 here). */
@Composable
fun RangeBar(b: RangeBarData, modifier: Modifier = Modifier, height: Dp = 10.dp) {
    val colors = rememberDiagColors()
    Spacer(
        modifier
            .fillMaxWidth()
            .height(height + 8.dp)
            .semantics { contentDescription = "${b.label}: ${b.valueText}" }
            .drawBehind {
                val h = height.toPx()
                val top = (size.height - h) / 2
                drawRoundRect(
                    colors.track,
                    Offset(0f, top),
                    Size(size.width, h),
                    CornerRadius(h / 2),
                )
                val bar = size.width * b.p95.coerceIn(0f, 1f)
                if (bar > 0f) {
                    drawRoundRect(
                        statusColor(b.status, colors, colors.bar),
                        Offset(0f, top),
                        Size(max(bar, h), h),
                        CornerRadius(h / 2),
                    )
                }
                if (b.p50 > 0f) {
                    val x = size.width * b.p50.coerceIn(0f, 1f)
                    drawLine(colors.surface, Offset(x, top), Offset(x, top + h), 2.dp.toPx())
                }
                if (b.target in 0f..1f) {
                    val x = size.width * b.target
                    drawLine(
                        colors.content,
                        Offset(x, top - 3.dp.toPx()),
                        Offset(x, top + h + 3.dp.toPx()),
                        1.5.dp.toPx(),
                    )
                }
            }
    )
}

/**
 * 100% stacked bar, 2 dp surface gaps between segments, neutral steps with the emphasised segment
 * in the accent (decode, the costly one; the largest janky phase).
 */
@Composable
fun StackBar(segs: List<Seg>, modifier: Modifier = Modifier, height: Dp = 26.dp) {
    val colors = rememberDiagColors()
    Spacer(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics {
                contentDescription = segs.joinToString(", ") { "${it.label} ${it.valueText}" }
            }
            .drawBehind {
                val gap = 2.dp.toPx()
                val total = segs.sumOf { it.fraction.toDouble() }.toFloat().coerceAtLeast(0.0001f)
                val usable = size.width - gap * (segs.size - 1).coerceAtLeast(0)
                var x = 0f
                segs.forEachIndexed { i, s ->
                    val w = usable * (s.fraction / total)
                    if (w > 0.5f) {
                        val fill =
                            if (s.emphasis) colors.accent
                            else colors.neutral[(1 + i).coerceAtMost(colors.neutral.size - 1)]
                        val r = CornerRadius(if (i == segs.lastIndex) 4.dp.toPx() else 0f)
                        drawRoundRect(fill, Offset(x, 0f), Size(w, size.height), r)
                    }
                    x += w + gap
                }
            }
    )
}

/** Tiny bar series (exit reasons over time): 80 x 24 dp. */
@Composable
fun MiniBars(series: Series, unexpected: Boolean, modifier: Modifier = Modifier) {
    val colors = rememberDiagColors()
    Spacer(
        modifier.size(80.dp, 24.dp).drawBehind {
            val v = series.values
            if (v.isEmpty()) {
                drawLine(
                    colors.grid,
                    Offset(0f, size.height - 1f),
                    Offset(size.width, size.height - 1f),
                    1.dp.toPx(),
                )
                return@drawBehind
            }
            val top = v.max().coerceAtLeast(1f)
            val n = minOf(v.size, 20)
            val bw = size.width / n
            for (i in 0 until n) {
                val value = v[v.size - n + i]
                val h = size.height * (value / top)
                if (h > 0f) {
                    drawRoundRect(
                        if (unexpected) colors.error else colors.bar,
                        Offset(i * bw + 1f, size.height - h),
                        Size(bw - 2f, h),
                        CornerRadius(1.5.dp.toPx()),
                    )
                }
            }
        }
    )
}

/** Hatch over [topLeft, size]: 45 degree lines, used for over-deadline bars and speculative C2. */
internal fun DrawScope.hatch(
    topLeft: Offset,
    size: Size,
    color: Color,
    spacing: Float,
    stroke: Float,
) {
    clipRect(topLeft.x, topLeft.y, topLeft.x + size.width, topLeft.y + size.height) {
        var x = topLeft.x - size.height
        while (x < topLeft.x + size.width) {
            drawLine(
                color,
                Offset(x, topLeft.y + size.height),
                Offset(x + size.height, topLeft.y),
                stroke,
            )
            x += spacing
        }
    }
}

/**
 * Frame time histogram (diagnostics.md section 4.2): bars at 8 per octave, 2 dp gaps, 2.5 dp
 * rounded caps, log y axis by default, the deadline line in `error`, over-deadline bars hatched,
 * p50 and p99 markers in secondary, **p95 in the accent** with an 8 dp dot and a 2 dp surface ring.
 * Press holds the chart (the controller stops updating it) and selects the bar under the finger.
 */
@Composable
fun HistogramBars(
    view: HistogramView,
    log: Boolean,
    modifier: Modifier = Modifier,
    selected: Int = -1,
    height: Dp = 148.dp,
    onSelect: (Int) -> Unit = {},
    onPress: () -> Unit = {},
    onRelease: () -> Unit = {},
) {
    val colors = rememberDiagColors()
    val counts = view.counts.values
    Spacer(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics { contentDescription = "Frame time histogram. ${view.summary}" }
            .pointerInput(counts.size) {
                detectTapGestures(
                    onPress = { o ->
                        onPress()
                        val n = counts.size
                        if (n > 0) onSelect(((o.x / size.width) * n).toInt().coerceIn(0, n - 1))
                        tryAwaitRelease()
                        onRelease()
                    }
                )
            }
            .drawWithCache {
                val n = counts.size
                val peak = (counts.maxOrNull() ?: 0f).coerceAtLeast(1f)
                val denom = if (log) ln(1f + peak) else peak
                val gap = 2.dp.toPx()
                val barW = if (n > 0) (size.width - gap * (n - 1)) / n else 0f
                val step = barW + gap
                val plotTop = 14.dp.toPx()
                val plotH = size.height - plotTop - 2.dp.toPx()
                onDrawBehind {
                    // grid: three hairlines
                    for (k in 0..2) {
                        val y = plotTop + plotH * k / 2f
                        drawLine(colors.grid, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                    }
                    val dl = view.deadlineAt
                    for (i in 0 until n) {
                        val c = counts[i]
                        if (c <= 0f) continue
                        val frac = (if (log) ln(1f + c) else c) / denom
                        val h = max(plotH * frac, 2.dp.toPx())
                        val tl = Offset(i * step, plotTop + plotH - h)
                        val pastDeadline = dl >= 0f && i + 0.5f >= dl
                        val isSel = i == selected
                        val fill =
                            if (pastDeadline) colors.errTint
                            else if (isSel) colors.barStrong else colors.bar
                        drawRoundRect(fill, tl, Size(barW, h), CornerRadius(2.5.dp.toPx()))
                        if (pastDeadline)
                            hatch(
                                tl,
                                Size(barW, h),
                                colors.error.copy(alpha = 0.55f),
                                4.dp.toPx(),
                                1.dp.toPx(),
                            )
                        if (isSel)
                            drawRoundRect(
                                colors.content,
                                tl,
                                Size(barW, h),
                                CornerRadius(2.5.dp.toPx()),
                                style = Stroke(1.5.dp.toPx()),
                            )
                    }
                    if (dl >= 0f) {
                        val x = dl * step
                        drawLine(
                            colors.error,
                            Offset(x, plotTop),
                            Offset(x, plotTop + plotH),
                            1.5.dp.toPx(),
                        )
                    }
                    for (p in listOf(view.p50At, view.p99At)) {
                        if (p < 0f) continue
                        val x = p * step
                        drawLine(
                            colors.secondary,
                            Offset(x, plotTop),
                            Offset(x, plotTop + plotH),
                            1.dp.toPx(),
                        )
                    }
                    if (view.p95At >= 0f) {
                        val x = view.p95At * step
                        drawLine(
                            colors.accent,
                            Offset(x, plotTop),
                            Offset(x, plotTop + plotH),
                            2.dp.toPx(),
                        )
                        drawCircle(colors.surface, 6.dp.toPx(), Offset(x, plotTop))
                        drawCircle(colors.accent, 4.dp.toPx(), Offset(x, plotTop))
                    }
                }
            }
    )
}

/**
 * The live frame bars (ribbon and Frames strip): one bar per frame on a 0 to 16 ms scale, `error`
 * past the deadline, a deadline hairline. Reads `ribbon.version` in draw only.
 */
@Composable
fun FrameBars(ribbon: RibbonState, deadlineUs: Float, modifier: Modifier = Modifier, height: Dp) {
    val colors = rememberDiagColors()
    Spacer(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics {
                val n = ribbon.count
                val frames = ribbon.frames
                var missed = 0
                for (i in 0 until n) if (FrameRing.overrunUs(frames[i]) > 0) missed++
                contentDescription =
                    if (n == 0) "No frames yet" else "Last $n frames, $missed missed"
            }
            .drawBehind {
                @Suppress("UNUSED_VARIABLE") val v = ribbon.version
                val frames = ribbon.frames
                val n = ribbon.count
                val barW = size.width / FrameRing.CAPACITY
                val scale = 16_000f
                val baseline = size.height
                if (n == 0) {
                    drawLine(
                        colors.grid,
                        Offset(0f, baseline - 1f),
                        Offset(size.width, baseline - 1f),
                        1.dp.toPx(),
                    )
                    return@drawBehind
                }
                val w = max(barW - 0.2f, 0.5f)
                for (i in 0 until n) {
                    val p = frames[i]
                    val t = FrameRing.totalUs(p)
                    val h = size.height * (t / scale).coerceIn(0.03f, 1f)
                    val x = size.width - (n - i) * barW
                    drawRect(
                        if (FrameRing.overrunUs(p) > 0) colors.error else colors.bar,
                        Offset(x, baseline - h),
                        Size(w, h),
                    )
                }
                val dy = baseline - size.height * (deadlineUs / scale).coerceIn(0f, 1f)
                drawLine(
                    colors.content.copy(alpha = 0.5f),
                    Offset(0f, dy),
                    Offset(size.width, dy),
                    1.dp.toPx(),
                )
            }
    )
}
