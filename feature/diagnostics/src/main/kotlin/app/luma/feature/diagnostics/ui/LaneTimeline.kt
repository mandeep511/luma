package app.luma.feature.diagnostics.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.luma.core.telemetry.live.FrameRing
import app.luma.core.telemetry.live.LaneRing
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.diagnostics.data.ClassNames
import app.luma.feature.diagnostics.data.Fmt
import app.luma.feature.diagnostics.state.LaneState
import app.luma.feature.diagnostics.state.RibbonState
import kotlin.math.max

/** Lane names in `LaneRing` lane order (diagnostics.md section 4.4). */
val LaneNames = listOf("gpu", "npu", "cpu big", "cpu little", "decode", "net")

private const val ROW_DP = 22
private const val FRAME_ROW_DP = 30

/**
 * The ML lane timeline: one row per lane over the last 10 s (or 2 s, 400 ms), class-coded segments
 * (tone and a letter once a segment is at least 12 dp wide, C2 hatched), and under it the frames
 * row on the same time axis, so rule I1 (ML never costs a frame) is visible.
 *
 * Redraw is driven by `lanes.version` in the draw lambda at the controller's 4 Hz (the design's
 * between-update easing is intentionally not built: it would need a per-frame invalidation, the
 * thing section 7 rule 7 drops under thermal pressure and reduced motion; the chart steps at 4 Hz).
 * Tap a segment for its details, press and hold to freeze.
 */
@Composable
fun LaneTimeline(
    lanes: LaneState,
    ribbon: RibbonState,
    windowMs: Int,
    deadlineUs: Float,
    frozen: Boolean,
    onToggleFreeze: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = rememberDiagColors()
    val measurer = rememberTextMeasurer(cacheSize = 16)
    val letterStyle =
        LumaTheme.typography.badge.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
    var detail by remember { mutableStateOf("") }
    val totalDp = ROW_DP * LaneNames.size + 8 + FRAME_ROW_DP

    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.width(60.dp)) {
                LaneNames.forEach { n ->
                    LumaText(
                        n,
                        style = LumaTheme.typography.caption,
                        color = colors.secondary,
                        modifier = Modifier.height(ROW_DP.dp),
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.height(8.dp))
                LumaText(
                    "frames",
                    style = LumaTheme.typography.caption,
                    color = colors.secondary,
                    maxLines = 1,
                )
            }
            Spacer(
                Modifier.weight(1f)
                    .height(totalDp.dp)
                    .semantics { contentDescription = lanes.summary(windowMs) }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onTap = { o ->
                                detail =
                                    describeAt(
                                        lanes,
                                        o,
                                        size.width.toFloat(),
                                        size.height.toFloat(),
                                        windowMs,
                                        density,
                                    )
                            },
                            onLongPress = { onToggleFreeze() },
                        )
                    }
                    .drawBehind {
                        @Suppress("UNUSED_VARIABLE") val v = lanes.version
                        @Suppress("UNUSED_VARIABLE") val rv = ribbon.version
                        val rowH = ROW_DP.dp.toPx()
                        val w = size.width
                        val windowNs = windowMs * 1_000_000L
                        val nowNs = lanes.nowNanos
                        for (r in 0..LaneNames.size) {
                            val y = rowH * r
                            drawLine(colors.grid, Offset(0f, y), Offset(w, y), 1.dp.toPx())
                        }
                        val words = lanes.words
                        val n = lanes.count
                        val minLetter = 12.dp.toPx()
                        for (i in 0 until n) {
                            val start = words[i * 3]
                            val w1 = words[i * 3 + 1]
                            val durNs = LaneRing.durUs(w1) * 1_000L
                            val x0 = w * (1f - (nowNs - start).toFloat() / windowNs)
                            val x1 = w * (1f - (nowNs - start - durNs).toFloat() / windowNs)
                            if (x1 < 0f || x0 > w) continue
                            val lane = LaneRing.lane(w1).coerceIn(0, LaneNames.size - 1)
                            val cls = LaneRing.cls(w1).coerceIn(0, 4)
                            val l = x0.coerceAtLeast(0f)
                            val width = max(x1.coerceAtMost(w) - l, 1f)
                            val tl = Offset(l, lane * rowH + 2.dp.toPx())
                            val sz = Size(width, rowH - 4.dp.toPx())
                            drawRoundRect(colors.classFill[cls], tl, sz, CornerRadius(2.dp.toPx()))
                            if (cls == 2)
                                hatch(
                                    tl,
                                    sz,
                                    colors.classInk[cls].copy(alpha = 0.45f),
                                    4.dp.toPx(),
                                    1.dp.toPx(),
                                )
                            if (width >= minLetter) {
                                drawText(
                                    measurer,
                                    LETTERS[cls],
                                    Offset(l + 3.dp.toPx(), tl.y + 3.dp.toPx()),
                                    letterStyle.copy(color = colors.classInk[cls]),
                                )
                            }
                        }
                        // Frames row on the same axis: frames are evenly spaced behind "now".
                        val top = rowH * LaneNames.size + 8.dp.toPx()
                        val h = FRAME_ROW_DP.dp.toPx()
                        val frames = ribbon.frames
                        val fn = ribbon.count
                        val periodNs = (deadlineUs * 1_000f).coerceAtLeast(4_000_000f)
                        val barW = max(w * periodNs / windowNs - 0.5f, 0.6f)
                        for (i in 0 until fn) {
                            val age = (fn - 1 - i) * periodNs
                            val x = w * (1f - (age + periodNs) / windowNs)
                            if (x + barW < 0f) continue
                            val p = frames[i]
                            val bh = h * (FrameRing.totalUs(p) / 16_000f).coerceIn(0.05f, 1f)
                            drawRect(
                                if (FrameRing.overrunUs(p) > 0) colors.error else colors.bar,
                                Offset(x, top + h - bh),
                                Size(barW, bh),
                            )
                        }
                        if (!lanes.alive) {
                            drawRect(colors.surface.copy(alpha = 0.6f), Offset.Zero, size)
                        }
                        if (frozen) {
                            drawRect(
                                colors.content,
                                Offset(0.5f, 0.5f),
                                Size(w - 1f, size.height - 1f),
                                style = Stroke(1.dp.toPx()),
                            )
                        }
                    }
            )
        }
        if (detail.isNotEmpty()) {
            LumaText(detail, style = LumaTheme.typography.caption, color = colors.secondary)
        }
    }
}

private val LETTERS = listOf("C0", "C1", "C2", "C3", "C4")

private fun LaneState.summary(windowMs: Int): String =
    if (!alive) "ML process restarting. Lane timeline unavailable"
    else "ML lane timeline, last ${windowMs / 1000.0} seconds, $count quanta"

/** Text for the quantum under a tap, or empty when the tap hit nothing. */
private fun describeAt(
    lanes: LaneState,
    o: Offset,
    width: Float,
    height: Float,
    windowMs: Int,
    density: Float,
): String {
    val rowH = ROW_DP * density
    val lane = (o.y / rowH).toInt()
    if (lane !in LaneNames.indices) return ""
    val windowNs = windowMs * 1_000_000L
    val tNs = lanes.nowNanos - ((1f - o.x / width) * windowNs).toLong()
    val words = lanes.words
    // Newest first: later quanta draw over earlier ones.
    for (i in lanes.count - 1 downTo 0) {
        val w1 = words[i * 3 + 1]
        if (LaneRing.lane(w1) != lane) continue
        val start = words[i * 3]
        val end = start + LaneRing.durUs(w1) * 1_000L
        val slack = (3 * density / width * windowNs).toLong()
        if (tNs in (start - slack)..(end + slack)) {
            val cls = LaneRing.cls(w1).coerceIn(0, 4)
            return "C$cls ${ClassNames[cls]}, ${LaneNames[lane]}, slot ${LaneRing.slot(w1)}, " +
                "batch ${LaneRing.batch(w1)}, ${Fmt.ms(LaneRing.durUs(w1).toDouble())}, job #${java.lang.Long.toHexString(words[i * 3 + 2])}"
        }
    }
    return ""
}
