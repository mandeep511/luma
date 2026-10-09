package app.luma.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LocalLumaTextMeasurer
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.foundation.lumaProbe
import app.luma.designsystem.theme.LumaScrubTokens
import app.luma.designsystem.theme.LumaTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Editorial date group header (mock 01): serif "24 Aug 2026", muted " · Goa", then a hairline to
 * the edge. One text node plus a draw call; cheap enough to repeat across a 50k timeline.
 */
@Composable
fun LumaDateHeader(
    date: String,
    modifier: Modifier = Modifier,
    place: String? = null,
) {
    val colors = LumaTheme.colors
    val text =
        remember(date, place, colors.contentSecondary) {
            buildAnnotatedString {
                append(date)
                if (place != null)
                    withStyle(SpanStyle(color = colors.contentSecondary)) { append(" · $place") }
            }
        }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .padding(
                start = LumaTheme.spacing.screenMargin,
                end = LumaTheme.spacing.screenMargin,
                top = 12.dp,
                bottom = 6.dp,
            )
            .semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaText(text, style = LumaTheme.typography.date, maxLines = 1)
        val line = colors.divider
        Spacer(
            Modifier.weight(1f).padding(start = 16.dp).heightIn(min = 1.dp).drawBehind {
                val y = size.height / 2f
                drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
            }
        )
    }
}

/**
 * Date bubble (mock 02, conflict #6): sand pill, sans text, no shadow, a hairline connector to the
 * rail. Shows the full date; tapping opens the date picker (spec).
 */
@Composable
fun LumaDateBubble(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    showConnector: Boolean = true,
) {
    val colors = LumaTheme.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.background(colors.accentContainer, LumaTheme.shapes.pill)
                .lumaClickable(
                    shape = LumaTheme.shapes.pill,
                    onClickLabel = "Choose a date",
                    onClick = onClick,
                )
                .padding(horizontal = 10.dp, vertical = 4.dp)
        ) {
            // Mock 02: a compact pill (about 24dp tall) with caption-size medium text. The pill's
            // pointer input still gets Compose's 48dp minimum touch-target expansion.
            LumaText(
                text,
                style = LumaTheme.typography.dateBubble,
                color = colors.onAccentContainer,
                maxLines = 1,
            )
        }
        if (showConnector) {
            val line = colors.outline
            Spacer(
                Modifier.width(14.dp).heightIn(min = 2.dp).drawBehind {
                    val y = size.height / 2f
                    drawLine(line, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
                }
            )
        }
    }
}

/**
 * Month landmarks on the rail, as fractions of the rail (monotonic with the real library). Majors
 * (longer ticks, for example year starts) come from [major] when given, one flag per fraction;
 * otherwise every [majorEvery]th tick is major.
 */
@Immutable
class LumaRailTicks(
    val fractions: FloatArray,
    val majorEvery: Int = 12,
    val major: BooleanArray? = null,
) {
    init {
        require(major == null || major.size == fractions.size) { "one major flag per tick" }
    }

    fun isMajor(index: Int): Boolean = major?.get(index) ?: (index % majorEvery == 0)
}

/**
 * The transient date rail plus finger-clear bubble (spec, mock 02). Visual only: the grid owns
 * gestures and maps the rail with [LumaDateAttraction].
 *
 * Every moving input is a lambda: [thumbFraction] (0..1), [visibility] (0..1 fade) and [active]
 * (finger on rail) are read in layout/draw; [monthLabel] is read in draw; [bubbleText] is read only
 * by the bubble's own leaf composable and by lazy semantics. Scrubbing at 120Hz therefore never
 * recomposes the rail, and a date change recomposes just the bubble text. The static rail and month
 * ticks are recorded once per size into a graphics layer; each frame draws that layer, the thumb
 * and the label. The rail never takes a grid column: lay it over the grid's end edge. Hit width
 * comes from [LumaScrubTokens.railHitWidth].
 *
 * The bubble is placed only while [active] (finger on the rail), so it is not a resting tap target:
 * [onBubbleClick] fires only for a tap that lands on it mid-scrub. Hosts should open the month/date
 * picker from a plain tap on the rail (and from the date headers) instead.
 */
@Composable
fun LumaDateScrubber(
    thumbFraction: () -> Float,
    visibility: () -> Float,
    active: () -> Boolean,
    bubbleText: () -> String,
    onBubbleClick: () -> Unit,
    modifier: Modifier = Modifier,
    monthLabel: () -> String? = { null },
    ticks: LumaRailTicks? = null,
) {
    lumaProbe("LumaDateScrubber")
    val scrub = LumaTheme.motion.scrub
    val colors = LumaTheme.colors
    val measurer = LocalLumaTextMeasurer.current
    val caption = LumaTheme.typography.caption
    val labelStyle =
        remember(caption, colors.contentSecondary) {
            caption.copy(color = colors.contentSecondary, fontFeatureSettings = "tnum")
        }
    Layout(
        modifier =
            modifier
                .fillMaxHeight()
                .graphicsLayer { alpha = visibility() }
                .semantics { contentDescription = bubbleText() },
        content = {
            // 0: rail
            Spacer(
                Modifier.width(scrub.railHitWidth).fillMaxHeight().drawWithCache {
                    val railW = scrub.railVisualWidth.toPx()
                    val thumbW = scrub.thumbWidth.toPx()
                    val thumbWActive = scrub.thumbActiveWidth.toPx()
                    val thumbH = scrub.thumbHeight.toPx()
                    val tick = 4.dp.toPx()
                    val majorTick = 7.dp.toPx()
                    val tickW = 1.dp.toPx()
                    val edge = 4.dp.toPx()
                    val labelGap = 2.dp.toPx()
                    val thumbStroke = Stroke(1.dp.toPx())
                    val cx = size.width - edge - thumbWActive / 2f
                    val top = thumbH / 2f
                    val bottom = size.height - thumbH / 2f
                    // Static rail and ticks: recorded once per size, replayed every frame.
                    val railLayer = obtainGraphicsLayer()
                    railLayer.record {
                        drawLine(
                            colors.divider,
                            Offset(cx, top),
                            Offset(cx, bottom),
                            strokeWidth = railW / 2f,
                        )
                        ticks?.fractions?.forEachIndexed { i, f ->
                            val y = top + (bottom - top) * f
                            val len = if (ticks.isMajor(i)) majorTick else tick
                            drawLine(
                                colors.outline,
                                Offset(cx - len / 2f, y),
                                Offset(cx + len / 2f, y),
                                strokeWidth = tickW,
                            )
                        }
                    }
                    // The month label is re-measured only when its text changes.
                    var measuredLabel: String? = null
                    var label: TextLayoutResult? = null
                    onDrawBehind {
                        drawLayer(railLayer)
                        val f = thumbFraction().coerceIn(0f, 1f)
                        val y = top + (bottom - top) * f
                        val w = if (active()) thumbWActive else thumbW
                        val thumbTopLeft = Offset(cx - w / 2f, y - thumbH / 2f)
                        val thumbSize = Size(w, thumbH)
                        val corner = CornerRadius(w / 2f)
                        drawRoundRect(
                            colors.accentContainer,
                            topLeft = thumbTopLeft,
                            size = thumbSize,
                            cornerRadius = corner,
                        )
                        drawRoundRect(
                            colors.selectionFillStroke,
                            topLeft = thumbTopLeft,
                            size = thumbSize,
                            cornerRadius = corner,
                            style = thumbStroke,
                        )
                        val month = monthLabel()
                        if (month != measuredLabel) {
                            measuredLabel = month
                            label =
                                if (month != null && measurer != null)
                                    measurer.measure(month, labelStyle)
                                else null
                        }
                        val l = label
                        if (l != null) {
                            drawText(
                                l,
                                topLeft =
                                    Offset(
                                        size.width - edge - l.size.width,
                                        y - thumbH / 2f - l.size.height - labelGap,
                                    ),
                            )
                        }
                    }
                }
            )
            // 1: bubble (its own scope: a new date recomposes only this text)
            ScrubberBubble(bubbleText, onBubbleClick)
        },
    ) { measurables, constraints ->
        val rail = measurables[0].measure(constraints.copy(minWidth = 0))
        val bubble = measurables[1].measure(Constraints())
        val width =
            constraints.maxWidth.takeIf { it != Constraints.Infinity }
                ?: (rail.width + bubble.width)
        val height = rail.height
        layout(width, height) {
            rail.placeRelative(width - rail.width, 0)
            if (active()) {
                val thumbH = scrub.thumbHeight.toPx()
                val y = thumbH / 2f + (height - thumbH) * thumbFraction().coerceIn(0f, 1f)
                val offset = scrub.bubbleFingerOffset.roundToPx()
                bubble.placeRelative(
                    x = (width - offset - bubble.width).coerceAtLeast(0),
                    y =
                        (y - bubble.height / 2f)
                            .roundToInt()
                            .coerceIn(0, (height - bubble.height).coerceAtLeast(0)),
                )
            }
        }
    }
}

/**
 * Convenience form for static values (previews, tests). A live timeline should pass lambdas to the
 * primary overload so date changes don't recompose the rail.
 */
@Composable
fun LumaDateScrubber(
    thumbFraction: () -> Float,
    visibility: () -> Float,
    active: () -> Boolean,
    bubbleText: String,
    onBubbleClick: () -> Unit,
    modifier: Modifier = Modifier,
    monthLabel: String? = null,
    ticks: LumaRailTicks? = null,
) =
    LumaDateScrubber(
        thumbFraction = thumbFraction,
        visibility = visibility,
        active = active,
        bubbleText = { bubbleText },
        onBubbleClick = onBubbleClick,
        modifier = modifier,
        monthLabel = { monthLabel },
        ticks = ticks,
    )

@Composable
private fun ScrubberBubble(text: () -> String, onClick: () -> Unit) {
    lumaProbe("ScrubberBubble")
    LumaDateBubble(text(), onClick)
}

/**
 * Soft date attraction for deliberate, slow rail drags (spec, board 06). Pure logic, no Android
 * dependencies, unit-tested.
 *
 * - Only below [LumaScrubTokens.maxAssistVelocity]; normal flings are never assisted.
 * - Only inside the capture window (6 to 10dp); pull strength falls off linearly with distance and
 *   never exceeds [LumaScrubTokens.maxPull] of the gap, so the finger always wins.
 * - Hysteresis: after the finger leaves a boundary it must travel
 *   [LumaScrubTokens.releaseHysteresis] before that boundary may attract again (stops tremor
 *   ping-pong).
 * - Release settle uses [LumaScrubTokens.settleSpec] (critically damped, 90 to 150ms), and only
 *   when the release velocity is below the threshold. Callers skip it under reduced motion.
 */
class LumaDateAttraction(
    private val captureWindowPx: Float,
    private val maxAssistVelocityPxPerSec: Float,
    private val releaseHysteresisPx: Float,
    private val maxPull: Float,
) {
    private var yieldedBoundary = Float.NaN
    private var yieldedAt = Float.NaN

    /** Returns the assisted rail position for the raw finger position. */
    fun adjust(fingerPx: Float, velocityPxPerSec: Float, nearestBoundaryPx: Float): Float {
        val gap = nearestBoundaryPx - fingerPx
        val dist = abs(gap)
        if (abs(velocityPxPerSec) > maxAssistVelocityPxPerSec) {
            if (dist <= captureWindowPx) markYield(nearestBoundaryPx, fingerPx)
            return fingerPx
        }
        if (nearestBoundaryPx == yieldedBoundary) {
            if (abs(fingerPx - yieldedAt) < releaseHysteresisPx) return fingerPx
            yieldedBoundary = Float.NaN
        }
        if (dist > captureWindowPx) return fingerPx
        val strength = maxPull * (1f - dist / captureWindowPx)
        return fingerPx + gap * strength
    }

    /** True if a release at this state should settle onto the boundary. */
    fun shouldSettle(fingerPx: Float, velocityPxPerSec: Float, nearestBoundaryPx: Float): Boolean =
        abs(velocityPxPerSec) <= maxAssistVelocityPxPerSec &&
            abs(nearestBoundaryPx - fingerPx) <= captureWindowPx &&
            nearestBoundaryPx != yieldedBoundary

    fun reset() {
        yieldedBoundary = Float.NaN
        yieldedAt = Float.NaN
    }

    private fun markYield(boundary: Float, at: Float) {
        yieldedBoundary = boundary
        yieldedAt = at
    }

    companion object {
        fun from(tokens: LumaScrubTokens, density: Float) =
            LumaDateAttraction(
                captureWindowPx = tokens.captureWindow.value * density,
                maxAssistVelocityPxPerSec = tokens.maxAssistVelocity.value * density,
                releaseHysteresisPx = tokens.releaseHysteresis.value * density,
                maxPull = tokens.maxPull,
            )
    }
}
