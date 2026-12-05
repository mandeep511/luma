package app.luma.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.util.fastFirstOrNull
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
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Editorial date group header (mock 01): serif "24 Aug 2026", muted " · Goa", then a hairline to
 * the edge. One text node plus a draw call; cheap enough to repeat across a 50k timeline.
 *
 * **The day as a handle.** Pass [selectedCount] and the header stops being a label: it reads
 * "{count} · {date}" with tabular figures and the hairline becomes the accent (bronze) rule.
 * [onClick] is independent of that: while selection mode offers the action, a plain date header is
 * still tappable, and [onClickLabel]/[stateDescription] tell TalkBack what the tap does and how much
 * of the day is already in. Both null is the non-selecting timeline: a plain, inert date.
 */
@Composable
fun LumaDateHeader(
    date: String,
    modifier: Modifier = Modifier,
    place: String? = null,
    /** Photos of this day in the selection, or null for a plain date label. */
    selectedCount: Int? = null,
    onClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    /**
     * The cold-grid entry into the day scope: a long press takes the whole day without selecting a
     * photo first. It shares the same state path as [onClick]; only the gesture differs. A header
     * with only this action is not made clickable: a tap that does nothing must not be announced.
     */
    onLongPress: (() -> Unit)? = null,
    onLongPressLabel: String? = null,
    stateDescription: String? = null,
) {
    val colors = LumaTheme.colors
    // Two independent facts: the header *looks* like a handle while its day is held, and it is
    // tappable while selection mode offers the action. A day that is not held yet is a plain date
    // that still answers a tap.
    val handle = selectedCount != null
    val base = LumaTheme.typography.date
    // Tabular figures only where a number can change: the count reads in a steady slot while the
    // user drops photos out of the day.
    val style = if (handle) remember(base) { base.copy(fontFeatureSettings = "tnum") } else base
    val text =
        remember(date, place, selectedCount, handle, colors.content, colors.contentSecondary) {
            buildAnnotatedString {
                if (handle) {
                    append(selectedCount.toString())
                    withStyle(SpanStyle(color = colors.contentSecondary)) { append(" · ") }
                }
                append(date)
                if (place != null)
                    withStyle(SpanStyle(color = colors.contentSecondary)) { append(" · $place") }
            }
        }
    val rule = if (handle) colors.accent else colors.divider
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .then(
                when {
                    onClick != null ->
                        Modifier.lumaClickable(
                            onClickLabel = onClickLabel,
                            onLongClickLabel = onLongPressLabel,
                            onLongClick = onLongPress,
                            onClick = onClick,
                        )
                    onLongPress != null ->
                        Modifier
                            .pointerInput(onLongPress) {
                                // A passive recognizer: the header must still scroll. Nothing is
                                // consumed, so a vertical drag reaches the grid; a press that stays
                                // inside touch slop for the platform timeout fires once.
                                awaitEachGesture {
                                    val down =
                                        awaitFirstDown(
                                            requireUnconsumed = false,
                                            pass = PointerEventPass.Initial,
                                        )
                                    val deadline =
                                        down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
                                    var last = down.uptimeMillis
                                    var fired = false
                                    while (true) {
                                        val remaining = deadline - last
                                        val event =
                                            withTimeoutOrNull(remaining.coerceAtLeast(0)) {
                                                awaitPointerEvent(PointerEventPass.Initial)
                                            }
                                        if (event == null) {
                                            fired = true
                                            break
                                        }
                                        val c =
                                            event.changes.fastFirstOrNull { it.id == down.id }
                                                ?: break
                                        last = c.uptimeMillis
                                        if (!c.pressed) break
                                        if (
                                            (c.position - down.position).getDistance() >
                                                viewConfiguration.touchSlop
                                        )
                                            break
                                        if (last >= deadline) {
                                            fired = true
                                            break
                                        }
                                    }
                                    if (fired) onLongPress()
                                }
                            }
                            .semantics {
                                onLongPressLabel?.let { label ->
                                    onLongClick(label = label) {
                                        onLongPress()
                                        true
                                    }
                                }
                            }
                    else -> Modifier
                }
            )
            .padding(
                start = LumaTheme.spacing.screenMargin,
                end = LumaTheme.spacing.screenMargin,
                top = 12.dp,
                bottom = 6.dp,
            )
            .semantics(mergeDescendants = true) {
                heading()
                stateDescription?.let { this.stateDescription = it }
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaText(text, style = style, maxLines = 1)
        Spacer(
            Modifier.weight(1f).padding(start = 16.dp).heightIn(min = 1.dp).drawBehind {
                val y = size.height / 2f
                drawLine(rule, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx())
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
 * A sparse landmark on the rail. Google Photos' `DateScrubberView` draws section labels rather than
 * a tick for every month, culls the ones that would overlap, and keeps the thumb separate. This is
 * the same idea reduced to what a local timeline can say: a whole year at a fraction of the rail.
 *
 * The label is measured once per layout/text change and drawn only while the rail is up, so it adds
 * context without becoming permanent chrome or a per-frame text measure.
 */
@Immutable
class LumaRailAnnotation(val fraction: Float, val text: String)

/**
 * The transient date rail plus finger-clear bubble (spec, mock 02). Visual only: the host owns the
 * gesture and maps the rail with [LumaDetentWarp].
 *
 * Every moving input is a lambda: [thumbFraction] (0..1), [visibility] (0..1 fade) and [active]
 * (finger on rail) are read in layout/draw; [monthLabel] is read in draw; [bubbleText] is read only
 * by the bubble's own leaf composable. Scrubbing at 120Hz therefore never
 * recomposes the rail, and a date change recomposes just the bubble text. The static rail and month
 * ticks are recorded once per size into a graphics layer; each frame draws that layer, the thumb
 * and the label. The rail never takes a grid column: lay it over the grid's end edge. Hit width
 * comes from [LumaScrubTokens.railHitWidth].
 *
 * The bubble is placed only while [active] (finger on the rail), so it is not a resting tap target:
 * [onBubbleClick] fires only for a tap that lands on it mid-scrub. Hosts should open the month/date
 * picker from a plain tap on the rail (and from the date headers) instead.
 *
 * [heldSpans] are read-only intervals on the same photo-count scale (a held day, while the grid is
 * selecting). The rail draws each as a bronze mark on its line; it never reads or owns selection.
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
    heldSpans: List<ClosedFloatingPointRange<Float>> = emptyList(),
    /** Sparse date landmarks (years), collision-culled. See [LumaRailAnnotation]. */
    annotations: List<LumaRailAnnotation> = emptyList(),
    /**
     * The quiet mark that lets the rail exist before a scroll. Drawn at the current thumb position
     * as a 2dp pill with a 1dp canvas edge (the same grammar as the list scroll thumb), at
     * [restMark] alpha, and cross-faded out as [visibility] brings the full instrument in. The full
     * rail keeps its own alpha, so nothing about this mark makes the ticks or bubble permanent.
     */
    restMark: () -> Float = { 0f },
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
    val annotationStyle =
        remember(caption, colors.content) {
            caption.copy(color = colors.content, fontFeatureSettings = "tnum")
        }
    // Measured once per annotation set, not per frame. A page with no annotations pays nothing.
    val annotationLayouts =
        remember(annotations, annotationStyle, measurer) {
            annotations.map { annotation -> measurer?.measure(annotation.text, annotationStyle) }
        }
    // Reused by the draw phase for collision culling; one instance per rail, no per-frame list.
    val annotationSlots = remember(annotations.size) {
        FloatArray((annotations.size * 2).coerceAtLeast(2))
    }
    Layout(
        // The drawing layer is full-width by design and must stay out of the semantics tree. A
        // description here made it a grid-sized node drawn over the photos; Android's accessibility
        // export then treated the covered rows as not visible (on-device: only the first and last
        // visible rows were exported, 6 of ~15 tiles). The 48dp rail strip owns the accessible
        // control; the bubble carries its own click.
        modifier = modifier.fillMaxHeight(),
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
                    // When labels are present the rail is a labeled index, not a ruler: only year
                    // majors draw, exactly the "no tick comb" grammar of Google's DateScrubberView.
                    // Without labels (previews/older hosts) month ticks survive only at 24dp+.
                    val minTickGap =
                        if (annotations.isNotEmpty()) Float.MAX_VALUE else 24.dp.toPx()
                    val restW = 2.dp.toPx()
                    val restH = 22.dp.toPx()
                    val restEdge = Stroke(1.dp.toPx())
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
                        var lastTickY = Float.NEGATIVE_INFINITY
                        ticks?.fractions?.forEachIndexed { i, f ->
                            val y = top + (bottom - top) * f
                            val major = ticks.isMajor(i)
                            if (!major && y - lastTickY < minTickGap) return@forEachIndexed
                            lastTickY = y
                            val len = if (major) majorTick else tick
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
                        val full = visibility().coerceIn(0f, 1f)
                        val rest = (restMark() * (1f - full)).coerceIn(0f, 1f)
                        if (full > 0.002f) {
                            // A held day is an interval of time, not a point: mark its whole span
                            // before the thumb is drawn over it.
                            for (span in heldSpans) {
                                val a = top + (bottom - top) * span.start.coerceIn(0f, 1f)
                                val b = top + (bottom - top) * span.endInclusive.coerceIn(0f, 1f)
                                val h = (b - a).coerceAtLeast(railW * 2f)
                                drawRoundRect(
                                    colors.accent,
                                    topLeft = Offset(cx - railW / 2f, a),
                                    size = Size(railW, h),
                                    cornerRadius = CornerRadius(railW / 2f),
                                    alpha = full,
                                )
                            }
                            // The recorded rail is static; only its alpha moves, so the fade is a
                            // layer property with no re-record and no per-frame allocation.
                            railLayer.alpha = full
                            drawLayer(railLayer)
                            val f = thumbFraction().coerceIn(0f, 1f)
                            val y = top + (bottom - top) * f
                            // Sparse landmarks, not a tick comb (Google Photos' DateScrubberView
                            // draws section labels and culls overlaps). A label near the thumb is
                            // skipped because the thumb's own month label already names it.
                            if (annotations.isNotEmpty() && annotationLayouts.isNotEmpty()) {
                                val padH = 6.dp.toPx()
                                val padV = 3.dp.toPx()
                                val gap = 10.dp.toPx()
                                val thumbClear = 34.dp.toPx()
                                var placed = 0
                                for (i in annotations.indices) {
                                    val layout = annotationLayouts.getOrNull(i) ?: continue
                                    val cyA =
                                        top +
                                            (bottom - top) *
                                                annotations[i].fraction.coerceIn(0f, 1f)
                                    val distance = abs(cyA - y)
                                    if (distance < thumbClear) continue
                                    // Labels are guided by the thumb, not painted on the rail. A
                                    // year within a short reach is fully legible; it fades as the
                                    // thumb leaves and is gone beyond ~a fifth of the track. This
                                    // keeps the rail a local index instead of a permanent list of
                                    // every year the library has ever had.
                                    val reach = (distance / size.height).coerceIn(0f, 1f)
                                    val near =
                                        (1f - ((reach - 0.05f) / 0.18f)).coerceIn(0f, 1f)
                                    val focus = near * near * (3f - 2f * near)
                                    if (focus <= 0.002f) continue
                                    val wA = layout.size.width + padH * 2
                                    val hA = layout.size.height + padV * 2
                                    val yTop =
                                        (cyA - hA / 2f).coerceIn(
                                            4.dp.toPx(),
                                            size.height - hA - 4.dp.toPx(),
                                        )
                                    var overlaps = false
                                    for (s in 0 until placed) {
                                        if (
                                            yTop < annotationSlots[s * 2 + 1] &&
                                                yTop + hA > annotationSlots[s * 2]
                                        ) {
                                            overlaps = true
                                            break
                                        }
                                    }
                                    if (overlaps || placed * 2 + 1 >= annotationSlots.size) continue
                                    annotationSlots[placed * 2] = yTop
                                    annotationSlots[placed * 2 + 1] = yTop + hA
                                    placed++
                                    val xA = size.width - edge - gap - wA
                                    drawRoundRect(
                                        colors.surfaceRaised,
                                        topLeft = Offset(xA, yTop),
                                        size = Size(wA, hA),
                                        cornerRadius = CornerRadius(hA / 2f),
                                        alpha = full * focus * 0.92f,
                                    )
                                    drawText(
                                        layout,
                                        topLeft = Offset(xA + padH, yTop + padV),
                                        color = colors.content.copy(alpha = full * focus),
                                    )
                                }
                            }
                            val w = if (active()) thumbWActive else thumbW
                            val thumbTopLeft = Offset(cx - w / 2f, y - thumbH / 2f)
                            val thumbSize = Size(w, thumbH)
                            val corner = CornerRadius(w / 2f)
                            drawRoundRect(
                                colors.accentContainer,
                                topLeft = thumbTopLeft,
                                size = thumbSize,
                                cornerRadius = corner,
                                alpha = full,
                            )
                            drawRoundRect(
                                colors.selectionFillStroke,
                                topLeft = thumbTopLeft,
                                size = thumbSize,
                                cornerRadius = corner,
                                style = thumbStroke,
                                alpha = full,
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
                                    // Color is an inline value; the alpha-carrying copy costs no
                                    // allocation and keeps the label on the same fade as the rail.
                                    color = labelStyle.color.copy(alpha = full),
                                    topLeft =
                                        Offset(
                                            size.width - edge - l.size.width,
                                            y - thumbH / 2f - l.size.height - labelGap,
                                        ),
                                )
                            }
                        }
                        if (rest > 0.002f) {
                            // The instrument at rest: a mark, not a lane. It sits at the place the
                            // grid is showing, so it is true before anyone touches it, and it is
                            // quiet enough that photos still lead.
                            val f = thumbFraction().coerceIn(0f, 1f)
                            val y = top + (bottom - top) * f
                            val left = cx - restW / 2f
                            val topLeft = Offset(left, y - restH / 2f)
                            val size = Size(restW, restH)
                            val corner = CornerRadius(restW / 2f)
                            drawRoundRect(
                                colors.content,
                                topLeft = topLeft,
                                size = size,
                                cornerRadius = corner,
                                alpha = rest * 0.70f,
                            )
                            drawRoundRect(
                                colors.canvas,
                                topLeft = topLeft,
                                size = size,
                                cornerRadius = corner,
                                style = restEdge,
                                alpha = rest * 0.50f,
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
    heldSpans: List<ClosedFloatingPointRange<Float>> = emptyList(),
    annotations: List<LumaRailAnnotation> = emptyList(),
    restMark: () -> Float = { 0f },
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
        heldSpans = heldSpans,
        annotations = annotations,
        restMark = restMark,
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
