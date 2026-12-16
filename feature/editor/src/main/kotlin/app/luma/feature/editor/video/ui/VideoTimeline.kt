package app.luma.feature.editor.video.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.VideoEdit
import app.luma.feature.editor.video.VideoEditSession
import app.luma.feature.editor.video.VideoMomentSuggestion
import app.luma.feature.editor.video.VideoSourceInfo
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate

/** Pure geometry and labels for the trim rail; unit tested without a device. */
object VideoTimelineMath {
    enum class Target {
        In,
        Out,
        Scrub,
    }

    fun xFor(ms: Long, widthPx: Float, durationMs: Long): Float {
        if (widthPx <= 0f || durationMs <= 0L) return 0f
        return (ms.toDouble() / durationMs * widthPx).toFloat().coerceIn(0f, widthPx)
    }

    fun msFor(x: Float, widthPx: Float, durationMs: Long): Long {
        if (widthPx <= 0f || durationMs <= 0L) return 0L
        return (x.toDouble() / widthPx * durationMs).roundToLong().coerceIn(0L, durationMs)
    }

    /**
     * A touch is a handle when it is within [slopPx] of it; with a very narrow selection the
     * nearest handle wins so both remain reachable.
     */
    fun targetAt(x: Float, inX: Float, outX: Float, slopPx: Float): Target {
        val dIn = abs(x - inX)
        val dOut = abs(x - outX)
        return when {
            dIn <= slopPx && dOut <= slopPx -> if (dIn <= dOut) Target.In else Target.Out
            dIn <= slopPx -> Target.In
            dOut <= slopPx -> Target.Out
            else -> Target.Scrub
        }
    }

    /**
     * The suggested-moment marker is a second, smaller target inside the rail. A tap on it applies
     * the suggestion; anywhere else seeks. [slopPx] is half the marker's 48 dp touch target.
     */
    fun suggestionHit(x: Float, markerX: Float, slopPx: Float): Boolean = abs(x - markerX) <= slopPx

    /** "0:12" for the player and compact summaries. */
    fun clock(ms: Long): String {
        val total = (ms.coerceAtLeast(0L) / 1_000L)
        val h = total / 3_600L
        val m = (total % 3_600L) / 60L
        val s = total % 60L
        return if (h > 0L) "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}"
        else "$m:${s.toString().padStart(2, '0')}"
    }

    /** "0:12.4" for trim points, where tenths matter. */
    fun precise(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSeconds = safe / 1_000L
        val tenths = (safe % 1_000L) / 100L
        return "${clock(totalSeconds * 1_000L)}.$tenths"
    }

    /** Editable precision: a nominal frame step must survive formatting and parsing unchanged. */
    fun timecode(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        return "${clock(safe)}.${(safe % 1_000L).toString().padStart(3, '0')}"
    }

    /** Seconds, minutes:seconds, or hours:minutes:seconds; never a partial or overflowing value. */
    fun parseTimecode(text: String): Long? {
        val parts = text.trim().replace(',', '.').split(':')
        if (parts.size !in 1..3 || parts.any { it.isEmpty() }) return null
        val seconds =
            parts.last().toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
        if (parts.size > 1 && seconds >= 60.0) return null
        val minutes =
            if (parts.size > 1) {
                parts[parts.lastIndex - 1].toLongOrNull()?.takeIf { it >= 0L } ?: return null
            } else 0L
        if (parts.size == 3 && minutes >= 60L) return null
        val hours =
            if (parts.size == 3) parts[0].toLongOrNull()?.takeIf { it >= 0L } ?: return null else 0L
        val ms = hours * 3_600_000.0 + minutes * 60_000.0 + seconds * 1_000.0
        return ms.takeIf { it.isFinite() && it >= 0.0 && it < Long.MAX_VALUE.toDouble() }
            ?.roundToLong()
    }
}

/**
 * Filmstrip, trim rail and the two time facts that belong together: where the playhead is inside
 * the clip, and how much the copy will keep.
 *
 * The rail reads the live range only in its draw lambda, so a handle drag invalidates draw and
 * never recomposes the strip. A drag commits one undo step on release. The timestamp line and the
 * selected length are isolated 4 Hz readouts, matching the rule that live text never redraws the
 * media.
 *
 * The geometry follows the supplied Google Photos 8.1 video editor rather than a generic slider: a
 * 20 dp rounded strip, 16 dp handle bars with a 48 dp touch target, a 3 dp playhead, and a
 * measurable suggested-moment marker on the strip itself (ScrubberViewController/ScrubberDotView).
 */
@Composable
internal fun VideoTimeline(
    info: VideoSourceInfo,
    session: VideoEditSession,
    filmstrip: List<ImageBitmap?>,
    filmstripLoading: Boolean,
    playheadMs: () -> Long,
    suggestion: VideoMomentSuggestion?,
    onSeek: (Long) -> Unit,
    onTrimStarted: () -> Unit,
    onTrimFinished: (Long?) -> Unit,
    onUseSuggestion: (Long, Long) -> Unit,
    modifier: Modifier = Modifier,
    headerAction: (@Composable () -> Unit)? = null,
) {
    val colors = LumaTheme.colors
    val density = LocalDensity.current
    val haptics = LumaTheme.haptics
    val view = LocalView.current
    val slop = with(density) { HandleTouchDp.toPx() / 2f }
    val suggestionSlop = with(density) { 24.dp.toPx() }
    val markerZonePx = with(density) { 28.dp.toPx() }
    val railHeightPx = with(density) { TimelineHeight.toPx() }
    val widthPx = remember { floatArrayOf(1f) }
    // The touch-down x, captured before Compose's drag slop moves the reported start. A handle
    // must be claimed from where the finger landed, not where the drag was recognised; otherwise
    // a quick drag from the handle becomes a scrub. Plain array: no Compose state per touch.
    val downX = remember { floatArrayOf(Float.NaN) }
    // Reused by the draw lambda: a Path allocated per frame is an allocation in the hot path.
    val playheadHead = remember { Path() }
    val shape = RoundedCornerShape(TimelineRadius)
    val handleWidth = with(density) { 16.dp.toPx() }
    val borderWidth = with(density) { 2.dp.toPx() }
    val playheadWidth = with(density) { 3.dp.toPx() }
    val capRadius = with(density) { 6.dp.toPx() }
    val selectionStroke = remember(borderWidth) { Stroke(width = borderWidth) }
    val empty = colors.surfacePlaceholder
    val scrim = colors.cropScrim
    val onMedia = colors.onMedia
    val accent = colors.accent

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // The playhead/duration pair lives on the picture; this line states only the result,
            // and carries the primary save action within thumb reach above the strip.
            VideoSelectionReadout(session)
            Spacer(Modifier.weight(1f))
            headerAction?.invoke()
        }
        Box(
            Modifier.fillMaxWidth()
                .height(TimelineHeight)
                .clip(shape)
                .background(empty)
                .border(1.dp, colors.divider, shape)
                .onSizeChanged { widthPx[0] = it.width.toFloat().coerceAtLeast(1f) }
                .semantics {
                    contentDescription =
                        "Trim range. Drag the handles, or use In and Out for exact times."
                    if (suggestion != null) {
                        stateDescription =
                            "A suggested moment starts at ${VideoTimelineMath.precise(suggestion.startMs)}."
                    }
                }
                .pointerInput(info.id) {
                    // Record where the finger landed without consuming the gesture. The handle
                    // decision below reads this instead of the post-slop drag-start position.
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        downX[0] = down.position.x
                        do {
                            val event = awaitPointerEvent()
                        } while (event.changes.any { it.pressed })
                    }
                }
                .pointerInput(info.id, info.durationMs, suggestion) {
                    detectTapGestures { offset ->
                        val markerX = suggestion?.let {
                            VideoTimelineMath.xFor(it.startMs, widthPx[0], info.durationMs)
                        }
                        if (
                            suggestion != null &&
                                markerX != null &&
                                offset.y >= railHeightPx - markerZonePx &&
                                VideoTimelineMath.suggestionHit(offset.x, markerX, suggestionSlop)
                        ) {
                            onUseSuggestion(suggestion.startMs, suggestion.endMs)
                        } else {
                            onSeek(VideoTimelineMath.msFor(offset.x, widthPx[0], info.durationMs))
                        }
                    }
                }
                .pointerInput(info.id, info.durationMs) {
                    var active = VideoTimelineMath.Target.Scrub
                    var previous: Long? = null
                    fun rollback() {
                        val restore = previous ?: return
                        previous = null
                        session.cancelTrim()
                        onTrimFinished(restore)
                    }
                    try {
                        detectDragGestures(
                            onDragStart = { offset ->
                                val e = session.edit
                                val inX =
                                    VideoTimelineMath.xFor(e.startMs, widthPx[0], info.durationMs)
                                val outX =
                                    VideoTimelineMath.xFor(e.endMs, widthPx[0], info.durationMs)
                                val startX = downX[0].takeIf { it.isFinite() } ?: offset.x
                                active = VideoTimelineMath.targetAt(startX, inX, outX, slop)
                                previous = playheadMs()
                                onTrimStarted()
                                session.beginTrim()
                                // One soft latch when a handle is actually engaged; a scrub is not
                                // a
                                // trim and should not tick on every touch.
                                if (active != VideoTimelineMath.Target.Scrub) {
                                    haptics.perform(view, LumaHapticEvent.Detent)
                                }
                                if (active == VideoTimelineMath.Target.Scrub) {
                                    onSeek(
                                        VideoTimelineMath.msFor(
                                            startX,
                                            widthPx[0],
                                            info.durationMs,
                                        )
                                    )
                                }
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val ms =
                                    VideoTimelineMath.msFor(
                                        change.position.x,
                                        widthPx[0],
                                        info.durationMs,
                                    )
                                when (active) {
                                    VideoTimelineMath.Target.In -> {
                                        session.previewStart(ms)
                                        onSeek(session.edit.startMs)
                                    }
                                    VideoTimelineMath.Target.Out -> {
                                        session.previewEnd(ms)
                                        onSeek(
                                            (session.edit.endMs - session.edit.frameStepMs)
                                                .coerceAtLeast(session.edit.startMs)
                                        )
                                    }
                                    VideoTimelineMath.Target.Scrub -> onSeek(ms)
                                }
                            },
                            onDragEnd = {
                                session.endTrim()
                                val e = session.edit
                                previous = null
                                onTrimFinished(
                                    when (active) {
                                        VideoTimelineMath.Target.In -> e.startMs
                                        VideoTimelineMath.Target.Out ->
                                            (e.endMs - e.frameStepMs).coerceAtLeast(e.startMs)
                                        VideoTimelineMath.Target.Scrub -> null
                                    }
                                )
                            },
                            onDragCancel = ::rollback,
                        )
                    } finally {
                        // Pointer input can leave composition during rotation or navigation.
                        rollback()
                    }
                }
        ) {
            Row(Modifier.fillMaxSize()) {
                if (filmstrip.isEmpty()) {
                    Box(Modifier.weight(1f).fillMaxHeight())
                } else {
                    for (i in filmstrip.indices) {
                        val image = filmstrip[i]
                        Box(Modifier.weight(1f).fillMaxHeight()) {
                            if (image != null) {
                                Image(
                                    bitmap = image,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    filterQuality = FilterQuality.Low,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
            }
            Canvas(Modifier.fillMaxSize()) {
                val e = session.edit
                val inX = VideoTimelineMath.xFor(e.startMs, size.width, info.durationMs)
                val outX = VideoTimelineMath.xFor(e.endMs, size.width, info.durationMs)
                // Dim what the copy will not keep.
                drawRect(scrim, topLeft = Offset.Zero, size = Size(inX, size.height))
                drawRect(
                    scrim,
                    topLeft = Offset(outX, 0f),
                    size = Size((size.width - outX).coerceAtLeast(0f), size.height),
                )
                // The suggested moment is drawn where it applies, not only described in a row.
                if (suggestion != null) {
                    val sx = VideoTimelineMath.xFor(suggestion.startMs, size.width, info.durationMs)
                    val ex = VideoTimelineMath.xFor(suggestion.endMs, size.width, info.durationMs)
                    if (ex > sx) {
                        val bandH = 3.dp.toPx()
                        drawRoundRect(
                            accent,
                            topLeft = Offset(sx, size.height - bandH),
                            size = Size(ex - sx, bandH),
                            cornerRadius = CornerRadius(bandH / 2f),
                        )
                        val my = size.height - 9.dp.toPx()
                        drawCircle(onMedia, 6.dp.toPx(), Offset(sx, my))
                        drawCircle(accent, 4.dp.toPx(), Offset(sx, my))
                    }
                }
                drawRoundRect(
                    color = onMedia,
                    topLeft = Offset(inX + borderWidth / 2f, borderWidth / 2f),
                    size =
                        Size(
                            (outX - inX - borderWidth).coerceAtLeast(0f),
                            (size.height - borderWidth).coerceAtLeast(0f),
                        ),
                    cornerRadius = CornerRadius(4.dp.toPx()),
                    style = selectionStroke,
                )
                // Handles: a soft ivory bar with a bronze grip, readable on any thumbnail.
                fun handle(x: Float) {
                    val left =
                        (x - handleWidth / 2f).coerceIn(
                            0f,
                            (size.width - handleWidth).coerceAtLeast(0f),
                        )
                    drawRoundRect(
                        color = scrim,
                        topLeft = Offset(left - 1.dp.toPx(), 0f),
                        size = Size(handleWidth + 2.dp.toPx(), size.height),
                        cornerRadius = CornerRadius(4.dp.toPx()),
                    )
                    drawRoundRect(
                        color = onMedia,
                        topLeft = Offset(left, 0f),
                        size = Size(handleWidth, size.height),
                        cornerRadius = CornerRadius(4.dp.toPx()),
                    )
                    val cx = left + handleWidth / 2f
                    val top = size.height * 0.33f
                    val bottom = size.height * 0.67f
                    drawLine(
                        accent,
                        Offset(cx - 2.dp.toPx(), top),
                        Offset(cx - 2.dp.toPx(), bottom),
                        strokeWidth = 1.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        accent,
                        Offset(cx + 2.dp.toPx(), top),
                        Offset(cx + 2.dp.toPx(), bottom),
                        strokeWidth = 1.5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                handle(inX)
                handle(outX)
                val px = VideoTimelineMath.xFor(playheadMs(), size.width, info.durationMs)
                drawLine(
                    color = onMedia,
                    start = Offset(px, 0f),
                    end = Offset(px, size.height),
                    strokeWidth = playheadWidth,
                    cap = StrokeCap.Round,
                )
                playheadHead.reset()
                playheadHead.moveTo(px - 5.dp.toPx(), 0f)
                playheadHead.lineTo(px + 5.dp.toPx(), 0f)
                playheadHead.lineTo(px, capRadius)
                playheadHead.close()
                drawPath(playheadHead, onMedia)
            }
            if (filmstrip.isEmpty()) {
                LumaText(
                    if (filmstripLoading) "Loading frames…" else "Frames unavailable",
                    style = LumaTheme.typography.caption,
                    color = colors.contentSecondary,
                    modifier = Modifier.align(Alignment.Center).padding(8.dp),
                )
            }
        }
    }
}

/** How much the copy keeps. The rail shows the edges; this states the result. */
@Composable
private fun VideoSelectionReadout(session: VideoEditSession) {
    val text by
        produceState(initialValue = FullClipLabel) {
            snapshotFlow { session.edit }
                .conflate()
                .collect {
                    value = selectionLabel(it)
                    delay(250)
                }
        }
    val trimmed = text != FullClipLabel
    LumaText(
        text,
        style = LumaTheme.typography.bodyNumeric,
        color = if (trimmed) LumaTheme.colors.accent else LumaTheme.colors.contentSecondary,
        maxLines = 1,
    )
}

private fun selectionLabel(edit: VideoEdit): String =
    if (edit.treatment.speed != 1f)
        "${VideoTimelineMath.precise(edit.treatment.playbackDuration(edit.selectionMs))} at ${edit.treatment.speed}×"
    else if (edit.isFullClip) FullClipLabel
    else "${VideoTimelineMath.precise(edit.selectionMs)} selected"

private const val FullClipLabel = "Full clip"

private val TimelineHeight = 68.dp
private val TimelineRadius = 20.dp

/**
 * Touch target around each handle. The visual bar stays 16 dp; the reachable area is 48 dp, the
 * measured Google Photos video editor handle target (trim_handle_touch_width_v3).
 */
private val HandleTouchDp = 48.dp
