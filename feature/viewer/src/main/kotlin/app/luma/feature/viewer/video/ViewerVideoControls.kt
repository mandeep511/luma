package app.luma.feature.viewer.video

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.luma.core.model.MediaItem
import app.luma.designsystem.component.LumaIconButton
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaMotion
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.viewer.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * Compact video controls: play/pause, elapsed time, scrubbing rail, total time, mute. The caller
 * places the bar just above the viewer's bottom action bar and fades it with the chrome (alpha);
 * pass [visible] = false while the chrome is hidden so the rail's frame loop stops.
 *
 * Update contract (CLAUDE.md performance rules): this body composes on bind, duration and drag
 * start/end only. Play/pause and mute recompose their own button. The elapsed text samples the
 * player at 4 Hz and recomposes only when the shown second changes. The rail reads the playhead in
 * draw, invalidated once per frame while playing and visible, so playback never recomposes.
 */
@Composable
fun ViewerVideoControls(
    player: ViewerPlaybackState,
    item: MediaItem,
    modifier: Modifier = Modifier,
    visible: Boolean = true,
) {
    val bound = player.boundItemId == item.id
    val durationMs =
        if (bound && player.durationMs > 0L) player.durationMs else item.durationMillis ?: 0L
    val scrub = remember(item.id) { ScrubState() }
    // Whole seconds shown by the text leaves; written at most 4 times a second.
    val shownSecond = remember(item.id) { mutableLongStateOf(0L) }
    LaunchedEffect(player, item.id, visible) {
        // Hidden chrome: no reader sees this text, so stop sampling (and recomposing) until it
        // comes back; the first pass after return writes the current second immediately.
        if (!visible) return@LaunchedEffect
        // Event-rate Int keys: -1 unbound, -2 playing (sample at 4 Hz), else re-sample once
        // whenever the paused position moves (seek, TalkBack step, end).
        snapshotFlow {
            when {
                player.boundItemId != item.id -> -1
                player.isPlaying -> -2
                else -> player.positionEpoch.coerceAtLeast(0)
            }
        }
            .collectLatest { key ->
                if (key == -1) {
                    shownSecond.longValue = 0L
                    return@collectLatest
                }
                while (true) {
                    shownSecond.longValue = player.positionMs() / 1_000L
                    if (key != -2) break
                    delay(TEXT_TICK_MS)
                }
            }
    }

    val typography = LumaTheme.typography
    val slot = rememberTimeSlotWidth(videoTimeTemplate(durationMs), typography.bodyNumeric)
    Row(
        modifier.fillMaxWidth().height(CONTROLS_HEIGHT).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayPauseButton(player, item)
        ElapsedTime(shownSecond, scrub, durationMs, slot)
        ScrubRail(
            player = player,
            item = item,
            durationMs = durationMs,
            scrub = scrub,
            shownSecond = shownSecond,
            visible = visible,
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        TimeSlot(
            text = formatVideoTime(durationMs, durationMs),
            width = slot,
            alignment = Alignment.CenterStart,
            style = typography.bodyNumeric,
            secondary = true,
        )
        MuteButton(player)
    }
}

/** Drag state of the rail, read by the rail's draw and the elapsed text. */
@Stable
private class ScrubState {
    var dragging by mutableStateOf(false)
    var fraction by mutableFloatStateOf(0f)
    val throttle = SeekThrottle()
}

@Composable
private fun PlayPauseButton(player: ViewerPlaybackState, item: MediaItem) {
    val bound = player.boundItemId == item.id
    val playing = bound && player.isPlaying
    val ended = bound && player.isEnded
    val label =
        stringResource(
            when {
                playing -> R.string.viewer_video_pause
                ended -> R.string.viewer_video_replay
                else -> R.string.viewer_video_play
            }
        )
    LumaIconButton(
        icon =
            when {
                playing -> LumaIcons.Pause
                ended -> LumaIcons.Retry
                else -> LumaIcons.Play
            },
        contentDescription = label,
        onClick = { if (bound) player.togglePlayPause() else player.bind(item, autoplay = true) },
        iconSize = 26.dp,
    )
}

@Composable
private fun MuteButton(player: ViewerPlaybackState) {
    val muted = player.isMuted
    val state =
        stringResource(if (muted) R.string.viewer_video_muted else R.string.viewer_video_sound_on)
    LumaIconButton(
        icon = if (muted) VideoGlyphs.SoundOff else VideoGlyphs.SoundOn,
        contentDescription =
            stringResource(if (muted) R.string.viewer_video_unmute else R.string.viewer_video_mute),
        onClick = { player.updateMuted(!muted) },
        modifier = Modifier.semantics { stateDescription = state },
        tint = if (muted) LumaTheme.colors.contentSecondary else LumaTheme.colors.content,
    )
}

/** Elapsed time leaf: recomposes when the shown second changes, during drags too. */
@Composable
private fun ElapsedTime(
    shownSecond: MutableLongState,
    scrub: ScrubState,
    durationMs: Long,
    slot: Dp,
) {
    val second by
        remember(durationMs) {
            derivedStateOf {
                if (scrub.dragging) fractionToPositionMs(scrub.fraction, durationMs) / 1_000L
                else shownSecond.longValue
            }
        }
    TimeSlot(
        text = formatVideoTime(second * 1_000L, durationMs),
        width = slot,
        alignment = Alignment.CenterEnd,
        style = LumaTheme.typography.bodyNumeric,
        secondary = false,
    )
}

/** Fixed-width time label (tabular figures), hidden from TalkBack (the rail announces both). */
@Composable
private fun TimeSlot(
    text: String,
    width: Dp,
    alignment: Alignment,
    style: TextStyle,
    secondary: Boolean,
) {
    Box(Modifier.width(width).clearAndSetSemantics {}, contentAlignment = alignment) {
        LumaText(
            text = text,
            style = style,
            color = if (secondary) LumaTheme.colors.contentSecondary else LumaTheme.colors.content,
            maxLines = 1,
        )
    }
}

/** Width of [template] in [style], measured once per pattern (not per tick). */
@Composable
private fun rememberTimeSlotWidth(template: String, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer(cacheSize = 4)
    val density = LocalDensity.current
    return remember(template, style, density) {
        with(density) { measurer.measure(template, style).size.width.toDp() + 1.dp }
    }
}

/**
 * Custom-drawn rail: 3dp track, accent progress, a thumb that grows while dragged. Progress is read
 * in draw only; a frame clock invalidates draw while playing and [visible]. Touch: press anywhere
 * to jump, drag to scrub (throttled preview seeks, exact seek on release).
 */
@Composable
private fun ScrubRail(
    player: ViewerPlaybackState,
    item: MediaItem,
    durationMs: Long,
    scrub: ScrubState,
    shownSecond: MutableLongState,
    visible: Boolean,
    modifier: Modifier,
) {
    val colors = LumaTheme.colors
    val track = colors.content.copy(alpha = if (colors.isDark) 0.22f else 0.14f)
    val accent = colors.accent
    val halo = accent.copy(alpha = 0.16f)
    val grow =
        animateFloatAsState(
            targetValue = if (scrub.dragging) 1f else 0f,
            animationSpec = thumbSpec(LumaTheme.motion),
            label = "rail-thumb",
        )
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(player, item.id, visible) {
        if (!visible) return@LaunchedEffect
        snapshotFlow { player.boundItemId == item.id && player.isPlaying && !scrub.dragging }
            .collectLatest { running ->
                while (running) withFrameNanos { frame.longValue = it }
            }
    }
    val duration by rememberUpdatedState(durationMs)
    val bound by rememberUpdatedState(player.boundItemId == item.id)

    Box(modifier) {
        Spacer(
            Modifier.fillMaxSize()
                .pointerInput(player) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (!bound || duration <= 0L) return@awaitEachGesture
                        val inset = THUMB_DRAG_RADIUS.toPx()
                        val width = size.width - 2f * inset
                        down.consume()
                        scrub.throttle.reset()
                        scrub.fraction = railFraction(down.position.x, inset, width)
                        scrub.dragging = true
                        player.beginScrub()
                        var target = fractionToPositionMs(scrub.fraction, duration)
                        if (scrub.throttle.shouldSeek(down.uptimeMillis, target)) {
                            player.scrubTo(target)
                        }
                        horizontalDrag(down.id) { change ->
                            change.consume()
                            scrub.fraction = railFraction(change.position.x, inset, width)
                            target = fractionToPositionMs(scrub.fraction, duration)
                            if (scrub.throttle.shouldSeek(change.uptimeMillis, target)) {
                                player.scrubTo(target)
                            }
                        }
                        player.endScrub(target)
                        // Hold the drag position until the exact seek lands (next sample).
                        shownSecond.longValue = target / 1_000L
                        scrub.dragging = false
                    }
                }
                .drawBehind {
                    frame.longValue // Subscribe: one draw invalidation per frame while playing.
                    player.positionEpoch // Paused seeks redraw too.
                    val fraction =
                        when {
                            scrub.dragging -> scrub.fraction
                            bound -> progressFraction(player.positionMs(), duration)
                            else -> 0f
                        }
                    val g = grow.value
                    val inset = THUMB_DRAG_RADIUS.toPx()
                    val cy = size.height / 2f
                    val start = inset
                    val end = size.width - inset
                    val x = start + (end - start) * fraction
                    val stroke = TRACK_HEIGHT.toPx()
                    drawLine(track, Offset(start, cy), Offset(end, cy), stroke, StrokeCap.Round)
                    if (x > start) {
                        drawLine(accent, Offset(start, cy), Offset(x, cy), stroke, StrokeCap.Round)
                    }
                    val radius = lerp(THUMB_RADIUS.toPx(), THUMB_DRAG_RADIUS.toPx(), g)
                    if (g > 0f) {
                        drawCircle(halo, radius + HALO_SPREAD.toPx() * g, Offset(x, cy))
                    }
                    drawCircle(accent, radius, Offset(x, cy))
                }
        )
        RailSemantics(player, item, durationMs, shownSecond)
    }
}

/**
 * TalkBack face of the rail: an adjustable control with progress, "0:24 of 1:12", ±10 s actions. A
 * separate leaf so its once-a-second refresh never touches the drawn rail.
 */
@Composable
private fun RailSemantics(
    player: ViewerPlaybackState,
    item: MediaItem,
    durationMs: Long,
    shownSecond: MutableLongState,
) {
    val positionMs = shownSecond.longValue * 1_000L
    val label = stringResource(R.string.viewer_video_position)
    val state =
        stringResource(
            R.string.viewer_video_position_state,
            formatVideoTime(positionMs, durationMs),
            formatVideoTime(durationMs, durationMs),
        )
    val forward = stringResource(R.string.viewer_video_forward_10)
    val back = stringResource(R.string.viewer_video_back_10)
    val bound = player.boundItemId == item.id
    Spacer(
        Modifier.fillMaxSize().semantics {
            contentDescription = label
            stateDescription = state
            progressBarRangeInfo =
                ProgressBarRangeInfo(progressFraction(positionMs, durationMs), 0f..1f)
            if (bound && durationMs > 0L) {
                setProgress { target ->
                    player.seekTo(fractionToPositionMs(target, durationMs))
                    true
                }
                customActions =
                    listOf(
                        CustomAccessibilityAction(back) {
                            player.seekTo(
                                stepPosition(
                                    player.positionMs(),
                                    -ACCESSIBILITY_SEEK_STEP_MS,
                                    durationMs,
                                )
                            )
                            true
                        },
                        CustomAccessibilityAction(forward) {
                            player.seekTo(
                                stepPosition(
                                    player.positionMs(),
                                    ACCESSIBILITY_SEEK_STEP_MS,
                                    durationMs,
                                )
                            )
                            true
                        },
                    )
            }
        }
    )
}

/** Thumb grow is feedback under the finger: instant under reduced motion, never slowed. */
private fun thumbSpec(motion: LumaMotion) =
    if (motion.reduced) snap<Float>() else tween<Float>(durationMillis = 120)

private val CONTROLS_HEIGHT = 56.dp
private val TRACK_HEIGHT = 3.dp
private val THUMB_RADIUS = 6.dp
private val THUMB_DRAG_RADIUS = 9.dp
private val HALO_SPREAD = 8.dp
