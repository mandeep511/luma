package app.luma.designsystem.component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaSurface
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaClickable
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaElevationLevel
import app.luma.designsystem.theme.LumaHapticEvent
import app.luma.designsystem.theme.LumaTheme
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * An editor detent at [boundary]: the de-clicked warp ([LumaDetentWarp], motion.md 5) plus a haptic
 * latch that ticks only on approach ([LumaDetentLatch]). Plain fields, no Compose state and no
 * allocation per event, because it's touched from gesture callbacks. Configured after each
 * composition via [configure].
 */
private class EditorDetent(private val boundary: Float) {
    private val latch = LumaDetentLatch(fireDistance = 0f, rearmDistance = 0f)
    private var halfWidth = 0f
    private var depth = 0f
    private var strength = 0f
    private var active = false

    /** Unwarped finger coordinate of the current relative drag; NaN before the first drag. */
    var raw = Float.NaN

    /** Set by [map]: the detent haptic should fire for the value just mapped. */
    var ticked = false
        private set

    fun configure(active: Boolean, halfWidth: Float, depth: Float, strength: Float, rearm: Float) {
        this.active = active
        this.halfWidth = halfWidth
        this.depth = depth
        this.strength = strength
        latch.fireDistance = halfWidth * LumaDetentWarp.LINGER_ONSET
        latch.rearmDistance = rearm
    }

    /** Starts an edit from the shown [current] value (which may itself be warped). */
    fun begin(current: Float) {
        raw =
            if (active) LumaDetentWarp.unwarp(current, boundary, halfWidth, depth, strength)
            else current
        latch.reset(current, boundary)
    }

    /**
     * Maps the clamped finger value [v] to the value to emit. [assisted] is false for absolute
     * targets (accessibility, double-tap reset), which are never warped but still tick.
     */
    fun map(v: Float, assisted: Boolean): Float {
        raw = v
        val out =
            if (active && assisted) LumaDetentWarp.warp(v, boundary, halfWidth, depth, strength)
            else v
        ticked = active && latch.update(out, boundary)
        return out
    }
}

/**
 * Adjustment slider with a neutral point (spec: "one selected parameter at a time with a
 * neutral-point slider"). Fill grows from the neutral point. Around neutral the drag passes through
 * the de-clicked warp ([LumaDetentWarp], half-width
 * [app.luma.designsystem.theme.LumaDetentTokens.neutralWindowFraction] of the range): the value
 * lingers at neutral, then catches up, and one soft tick fires on approach. The tick re-arms once
 * the value has left by [app.luma.designsystem.theme.LumaDetentTokens.neutralRearmFraction] of the
 * range. Reduced motion keeps the tick and drops the warp. [detentEnabled] turns both off for this
 * instance (the theme's `detents.enabled` turns them off everywhere).
 *
 * [onValueChangeStarted] and [onValueChangeFinished] bracket every edit: a drag, a double-tap reset
 * and an accessibility `setProgress`.
 *
 * [value] is a lambda read only in draw, so dragging recomposes nothing here; hoist the state and
 * read it where it's needed (the preview shader). The value readout updates in whole units:
 * [valueText] receives the value rounded to an integer.
 */
@Composable
fun LumaAdjustmentSlider(
    value: () -> Float,
    onValueChange: (Float) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = -100f..100f,
    neutral: Float = 0f,
    enabled: Boolean = true,
    detentEnabled: Boolean = true,
    onValueChangeStarted: () -> Unit = {},
    onValueChangeFinished: () -> Unit = {},
    valueText: (Float) -> String = { v -> (if (v > 0f) "+" else "") + v.roundToInt() },
) {
    val colors = LumaTheme.colors
    val motion = LumaTheme.motion
    val detents = motion.detents
    val haptics = LumaTheme.haptics
    val view = LocalView.current
    val detent = remember(neutral) { EditorDetent(neutral) }
    val span = valueRange.endInclusive - valueRange.start
    SideEffect {
        detent.configure(
            active = detentEnabled && detents.enabled,
            halfWidth = span * detents.neutralWindowFraction,
            depth = detents.depth,
            strength = if (motion.reduced) 0f else 1f,
            rearm = span * detents.neutralRearmFraction,
        )
    }
    val widthPx = remember { floatArrayOf(1f) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // Gesture blocks outlive recompositions; always call the latest callbacks.
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentValue by rememberUpdatedState(value)
    val currentOnStarted by rememberUpdatedState(onValueChangeStarted)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    fun emit(v: Float, assisted: Boolean) {
        val out = detent.map(v.coerceIn(valueRange.start, valueRange.endInclusive), assisted)
        if (detent.ticked) haptics.perform(view, LumaHapticEvent.Detent)
        currentOnValueChange(out)
    }
    /** An absolute edit (double-tap reset, accessibility): bracketed, never warped. */
    fun emitAbsolute(target: Float) {
        currentOnStarted()
        detent.begin(currentValue())
        emit(target, assisted = false)
        currentOnFinished()
    }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaText(label, style = LumaTheme.typography.title, modifier = Modifier.weight(1f))
            ValueReadout(value, valueText)
        }
        Spacer(
            Modifier.fillMaxWidth()
                .height(48.dp)
                .semantics {
                    contentDescription = label
                    stateDescription = valueText(value())
                    progressBarRangeInfo = ProgressBarRangeInfo(value(), valueRange)
                    setProgress { target ->
                        emitAbsolute(target)
                        true
                    }
                }
                .pointerInput(enabled, valueRange, neutral) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(onDoubleTap = { emitAbsolute(neutral) })
                }
                .draggable(
                    orientation = Orientation.Horizontal,
                    enabled = enabled,
                    onDragStarted = {
                        currentOnStarted()
                        detent.begin(value())
                    },
                    onDragStopped = { currentOnFinished() },
                    state =
                        rememberDraggableState { delta ->
                            val dir = if (rtl) -1f else 1f
                            if (detent.raw.isNaN()) detent.begin(value())
                            emit(detent.raw + dir * delta / widthPx[0] * span, assisted = true)
                        },
                )
                .drawWithCache {
                    widthPx[0] = size.width.coerceAtLeast(1f)
                    val trackH = 4.dp.toPx()
                    val thumbR = 11.dp.toPx()
                    val ring = Stroke(2.dp.toPx())
                    val tickH = 10.dp.toPx()
                    onDrawBehind {
                        val cy = size.height / 2f
                        val inset = thumbR
                        val usable = size.width - inset * 2f
                        fun xOf(v: Float): Float {
                            val f = (v - valueRange.start) / span
                            return inset + usable * (if (rtl) 1f - f else f)
                        }
                        drawRoundRect(
                            colors.divider,
                            Offset(inset, cy - trackH / 2f),
                            Size(usable, trackH),
                            CornerRadius(trackH / 2f),
                        )
                        val n = xOf(neutral)
                        drawLine(
                            colors.outline,
                            Offset(n, cy - tickH / 2f),
                            Offset(n, cy + tickH / 2f),
                            strokeWidth = 1.5.dp.toPx(),
                        )
                        val v = value().coerceIn(valueRange.start, valueRange.endInclusive)
                        val x = xOf(v)
                        val left = minOf(n, x)
                        drawRoundRect(
                            colors.accent,
                            Offset(left, cy - trackH / 2f),
                            Size(abs(x - n), trackH),
                            CornerRadius(trackH / 2f),
                        )
                        drawCircle(colors.surfaceRaised, thumbR, Offset(x, cy))
                        drawCircle(
                            if (enabled) colors.accent else colors.contentDisabled,
                            thumbR - ring.width / 2f,
                            Offset(x, cy),
                            style = ring,
                        )
                    }
                }
        )
    }
}

/**
 * Straighten ruler dial (board 05, mock 10): ticks every degree, majors every 5, a fixed accent
 * centre indicator, reset on the left and a tappable degree readout (numeric entry, spec). The 0
 * degree detent is the de-clicked warp (motion.md 5): the angle is the coordinate, the half-width
 * is [app.luma.designsystem.theme.LumaDetentTokens.straightenWindowDegrees] (0.6) and the depth
 * 0.8, so the dial lingers at zero instead of trapping. One tick fires on approach and re-arms once
 * the angle is 1.2 degrees away. Reduced motion keeps the tick and drops the warp. [detentEnabled]
 * turns the detent off for this instance; the theme tokens turn it off everywhere.
 * [onValueChangeStarted] and [onValueChangeFinished] bracket each drag and accessibility edit.
 */
@Composable
fun LumaStraightenRuler(
    degrees: () -> Float,
    onDegreesChange: (Float) -> Unit,
    onReset: () -> Unit,
    onRequestNumericEntry: () -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Straighten",
    range: ClosedFloatingPointRange<Float> = -45f..45f,
    detentEnabled: Boolean = true,
    onValueChangeStarted: () -> Unit = {},
    onValueChangeFinished: () -> Unit = {},
) {
    val colors = LumaTheme.colors
    val motion = LumaTheme.motion
    val detents = motion.detents
    val haptics = LumaTheme.haptics
    val view = LocalView.current
    val detent = remember { EditorDetent(0f) }
    SideEffect {
        detent.configure(
            active = detentEnabled && detents.enabled,
            halfWidth = detents.straightenWindowDegrees,
            depth = detents.depth,
            strength = if (motion.reduced) 0f else 1f,
            rearm = detents.straightenRearmDegrees,
        )
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pxPerDegree = with(density) { 9.dp.toPx() }
    val currentOnDegreesChange by rememberUpdatedState(onDegreesChange)
    val currentOnStarted by rememberUpdatedState(onValueChangeStarted)
    val currentOnFinished by rememberUpdatedState(onValueChangeFinished)
    fun emit(v: Float, assisted: Boolean) {
        val out = detent.map(v.coerceIn(range.start, range.endInclusive), assisted)
        if (detent.ticked) haptics.perform(view, LumaHapticEvent.Detent)
        currentOnDegreesChange(out)
    }
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LumaText(label, style = LumaTheme.typography.title, modifier = Modifier.weight(1f))
            LumaButton(onClick = onRequestNumericEntry, style = LumaButtonStyle.Text) {
                StraightenReadout(degrees)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            LumaIconButton(LumaIcons.Reset, "Reset straighten", onClick = onReset)
            Spacer(
                Modifier.weight(1f)
                    .height(48.dp)
                    .semantics {
                        contentDescription = label
                        stateDescription = "${degrees().roundToInt()} degrees"
                        progressBarRangeInfo = ProgressBarRangeInfo(degrees(), range)
                        setProgress { target ->
                            currentOnStarted()
                            detent.begin(degrees())
                            emit(target, assisted = false)
                            currentOnFinished()
                            true
                        }
                    }
                    .draggable(
                        orientation = Orientation.Horizontal,
                        onDragStarted = {
                            currentOnStarted()
                            detent.begin(degrees())
                        },
                        onDragStopped = { currentOnFinished() },
                        state =
                            rememberDraggableState { delta ->
                                if (detent.raw.isNaN()) detent.begin(degrees())
                                emit(detent.raw - delta / pxPerDegree, assisted = true)
                            },
                    )
                    .drawBehind {
                        val cx = size.width / 2f
                        val cy = size.height / 2f
                        val d = degrees()
                        val minor = 8.dp.toPx()
                        val major = 18.dp.toPx()
                        val first = (d - cx / pxPerDegree).toInt() - 1
                        val last = (d + cx / pxPerDegree).toInt() + 1
                        for (deg in first..last) {
                            if (deg < range.start || deg > range.endInclusive) continue
                            val x = cx + (deg - d) * pxPerDegree
                            val isMajor = deg % 5 == 0
                            val h = if (isMajor) major else minor
                            drawLine(
                                if (isMajor) colors.content else colors.outline,
                                Offset(x, cy - h / 2f),
                                Offset(x, cy + h / 2f),
                                strokeWidth = if (isMajor) 1.5.dp.toPx() else 1.dp.toPx(),
                                alpha = 1f - (abs(x - cx) / cx).coerceIn(0f, 1f) * 0.65f,
                            )
                        }
                        val ih = 28.dp.toPx()
                        drawLine(
                            colors.accent,
                            Offset(cx, cy - ih / 2f),
                            Offset(cx, cy + ih / 2f),
                            strokeWidth = 2.5.dp.toPx(),
                        )
                    }
            )
        }
    }
}

/**
 * Crop ratio tile (board 05/07, mock 10): icon over label in a 12dp tile. Selected adds sand fill
 * and a 3dp accent underline (non-colour cue).
 */
@Composable
fun LumaRatioTile(
    label: String?,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = label,
) {
    val colors = LumaTheme.colors
    val shape = LumaTheme.shapes.control
    Column(
        modifier
            .widthIn(min = 52.dp)
            .heightIn(min = 60.dp)
            .background(if (selected) colors.accentContainer else colors.surface, shape)
            .border(1.dp, if (selected) colors.accentContainer else colors.divider, shape)
            .lumaClickable(shape = shape, role = Role.RadioButton, onClick = onClick)
            .semantics {
                if (contentDescription != null) this.contentDescription = contentDescription
                stateDescription = if (selected) "Selected" else "Not selected"
            }
            .drawBehind {
                if (selected) {
                    val w = size.width * 0.56f
                    val h = 3.dp.toPx()
                    drawRoundRect(
                        colors.accent,
                        topLeft = Offset((size.width - w) / 2f, size.height - h - 1.dp.toPx()),
                        size = Size(w, h),
                        cornerRadius = CornerRadius(h / 2f),
                    )
                }
            }
            .padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LumaIcon(icon, null, size = 24.dp)
        if (label != null) {
            Spacer(Modifier.height(6.dp))
            LumaText(label, style = LumaTheme.typography.controlSmallRegular, maxLines = 1)
        }
    }
}

/**
 * Icon-over-label action (selection toolbar, viewer bar). [selected] puts a sand well behind the
 * icon.
 */
@Composable
fun LumaToolbarAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = LumaTheme.colors
    Column(
        modifier
            .widthIn(min = 64.dp)
            .heightIn(min = 64.dp)
            .lumaClickable(shape = LumaTheme.shapes.card, enabled = enabled, onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            Modifier.size(width = 52.dp, height = 36.dp)
                .then(
                    if (selected) Modifier.background(colors.accentContainer, LumaTheme.shapes.pill)
                    else Modifier
                ),
            contentAlignment = Alignment.Center,
        ) {
            LumaIcon(icon, null, tint = if (enabled) colors.content else colors.contentDisabled)
        }
        Spacer(Modifier.height(4.dp))
        LumaText(
            label,
            style =
                if (selected) LumaTheme.typography.controlSmall
                else LumaTheme.typography.controlSmallRegular,
            color =
                when {
                    !enabled -> colors.contentDisabled
                    selected -> colors.content
                    else -> colors.contentSecondary
                },
            maxLines = 1,
        )
    }
}

/**
 * Batch or viewer action bar. [floating] = selection toolbar card (mock 03); otherwise a docked bar
 * (viewer, mock 09). Hides with the viewer chrome on tap (caller animates alpha via graphicsLayer).
 */
@Composable
fun LumaActionBar(
    modifier: Modifier = Modifier,
    floating: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = LumaTheme.colors
    LumaSurface(
        modifier =
            modifier
                .fillMaxWidth()
                .then(if (floating) Modifier.padding(horizontal = 12.dp) else Modifier),
        shape =
            if (floating) LumaTheme.shapes.card else androidx.compose.ui.graphics.RectangleShape,
        color = if (floating) colors.surfaceRaised else colors.surface,
        border =
            if (floating) androidx.compose.foundation.BorderStroke(1.dp, colors.divider) else null,
        elevation = if (floating) LumaElevationLevel.Floating else LumaElevationLevel.Flat,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/**
 * Viewer context actions at the subject (mock 09): a raised pill with actions split by a hairline.
 * Appears only after an object is selected; dismissing restores pure viewing.
 */
@Composable
fun LumaContextPill(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    LumaSurface(
        modifier = modifier,
        shape = LumaTheme.shapes.pill,
        color = LumaTheme.colors.surfaceRaised,
        elevation = LumaElevationLevel.Floating,
    ) {
        Row(
            Modifier.heightIn(min = 52.dp).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

@Composable
fun LumaContextAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier
            .heightIn(min = 48.dp)
            .lumaClickable(shape = LumaTheme.shapes.pill, onClick = onClick)
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LumaIcon(icon, null, size = 22.dp)
        Spacer(Modifier.width(10.dp))
        LumaText(
            label,
            style = LumaTheme.typography.controlSmallRegular,
            maxLines = 1,
        )
    }
}

/** Hairline separator for [LumaContextPill]. */
@Composable
fun LumaContextDivider() {
    Spacer(Modifier.width(1.dp).height(24.dp).background(LumaTheme.colors.divider))
}

/**
 * Own recompose scope, and a derived whole-number step: dragging recomposes this text only when the
 * shown integer changes, never per frame.
 */
@Composable
private fun ValueReadout(value: () -> Float, valueText: (Float) -> String) {
    val currentValue by rememberUpdatedState(value)
    val rounded by remember { derivedStateOf { currentValue().roundToInt() } }
    LumaText(
        valueText(rounded.toFloat()),
        style = LumaTheme.typography.titleNumeric,
        color = LumaTheme.colors.contentSecondary,
    )
}

/** Straighten angle in 0.1 degree steps; recomposes only when the shown tenth changes. */
@Composable
private fun StraightenReadout(degrees: () -> Float) {
    val currentDegrees by rememberUpdatedState(degrees)
    val tenths by remember {
        derivedStateOf {
            val d = currentDegrees()
            if (abs(d) < 0.05f) 0 else (d * 10).roundToInt()
        }
    }
    LumaText(
        "${if (tenths == 0) 0 else tenths / 10f}°",
        color = LumaTheme.colors.content,
        style = LumaTheme.typography.titleNumeric,
    )
}
