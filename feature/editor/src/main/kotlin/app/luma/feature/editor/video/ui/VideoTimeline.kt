package app.luma.feature.editor.video.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.editor.video.VideoEditSession
import app.luma.feature.editor.video.VideoSourceInfo
import kotlin.math.abs
import kotlin.math.roundToLong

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

    /**
     * Parses "83.4", "1:23.4" or "1:23" into milliseconds. Null for anything ambiguous or
     * negative; the dialog keeps the field in error instead of silently changing the trim.
     */
    fun parseTimecode(text: String): Long? {
        val t = text.trim().replace(',', '.')
        if (t.isEmpty()) return null
        val parts = t.split(':')
        if (parts.size > 2) return null
        val rawSeconds = parts.last().toDoubleOrNull()?.takeIf { it >= 0.0 } ?: return null
        val minutes =
            if (parts.size == 2) {
                if (rawSeconds >= 60.0) return null
                parts.first().toLongOrNull()?.takeIf { it >= 0L } ?: return null
            } else 0L
        val ms = (minutes * 60_000.0 + rawSeconds * 1_000.0).roundToLong()
        return ms.takeIf { it >= 0L }
    }
}

/**
 * Filmstrip plus trim rail. The live range is read only in the draw lambda, so a handle drag
 * invalidates draw and never recomposes the strip. A drag commits one undo step on release.
 */
@Composable
internal fun VideoTimeline(
    info: VideoSourceInfo,
    session: VideoEditSession,
    filmstrip: List<ImageBitmap?>,
    filmstripLoading: Boolean,
    playheadMs: () -> Long,
    onSeek: (Long) -> Unit,
    onTrimStarted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LumaTheme.colors
    val density = LocalDensity.current
    val slop = with(density) { 28.dp.toPx() }
    val widthPx = remember { floatArrayOf(1f) }
    val shape = RoundedCornerShape(LumaTheme.shapes.imageRadius)
    val handleWidth = with(density) { 7.dp.toPx() }
    val borderWidth = with(density) { 2.dp.toPx() }
    val playheadWidth = with(density) { 2.dp.toPx() }
    val capRadius = with(density) { 3.dp.toPx() }
    val selectionStroke = remember(borderWidth) { Stroke(width = borderWidth) }
    val empty = colors.surfacePlaceholder
    val scrim = colors.cropScrim
    val onMedia = colors.onMedia
    val accent = colors.accent

    Box(
        modifier
            .fillMaxWidth()
            .height(TimelineHeight)
            .clip(shape)
            .background(empty)
            .border(1.dp, colors.divider, shape)
            .onSizeChanged { widthPx[0] = it.width.toFloat().coerceAtLeast(1f) }
            .semantics {
                contentDescription =
                    "Trim range. Drag the handles, or use the In and Out rows for precise times."
            }
            .pointerInput(info.id, info.durationMs) {
                detectTapGestures { offset ->
                    onSeek(
                        VideoTimelineMath.msFor(offset.x, widthPx[0], info.durationMs)
                    )
                }
            }
            .pointerInput(info.id, info.durationMs) {
                var active = VideoTimelineMath.Target.Scrub
                detectDragGestures(
                    onDragStart = { offset ->
                        val e = session.edit
                        val inX =
                            VideoTimelineMath.xFor(e.startMs, widthPx[0], info.durationMs)
                        val outX =
                            VideoTimelineMath.xFor(e.endMs, widthPx[0], info.durationMs)
                        active =
                            VideoTimelineMath.targetAt(offset.x, inX, outX, slop)
                        onTrimStarted()
                        session.beginTrim()
                        if (active == VideoTimelineMath.Target.Scrub) {
                            onSeek(
                                VideoTimelineMath.msFor(
                                    offset.x,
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
                            VideoTimelineMath.Target.In -> session.previewStart(ms)
                            VideoTimelineMath.Target.Out -> session.previewEnd(ms)
                            VideoTimelineMath.Target.Scrub -> onSeek(ms)
                        }
                    },
                    onDragEnd = {
                        session.endTrim()
                        active = VideoTimelineMath.Target.Scrub
                    },
                    onDragCancel = {
                        session.endTrim()
                        active = VideoTimelineMath.Target.Scrub
                    },
                )
            },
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
            drawRoundRect(
                color = onMedia,
                topLeft = Offset(inX + borderWidth / 2f, borderWidth / 2f),
                size =
                    Size(
                        (outX - inX - borderWidth).coerceAtLeast(0f),
                        (size.height - borderWidth).coerceAtLeast(0f),
                    ),
                cornerRadius = CornerRadius(capRadius),
                style = selectionStroke,
            )
            // Handles: a soft ivory bar with a bronze core, readable on any thumbnail.
            fun handle(x: Float) {
                val left = (x - handleWidth / 2f).coerceIn(0f, size.width - handleWidth)
                drawRoundRect(
                    color = onMedia,
                    topLeft = Offset(left, 0f),
                    size = Size(handleWidth, size.height),
                    cornerRadius = CornerRadius(handleWidth / 2f),
                )
                drawRoundRect(
                    color = accent,
                    topLeft = Offset(left + handleWidth * 0.3f, size.height * 0.18f),
                    size = Size(handleWidth * 0.4f, size.height * 0.64f),
                    cornerRadius = CornerRadius(handleWidth * 0.2f),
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
            )
            drawCircle(onMedia, radius = capRadius, center = Offset(px, capRadius + 2f))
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

private val TimelineHeight = 92.dp
