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
 * Tracks a detent: the value sticks to [neutral] inside a window and fires one haptic tick on
 * entry. Plain class (no Compose state) because it's touched from gesture callbacks.
 */
private class Detent(private val neutral: Float) {
    var inside = false

    fun apply(raw: Float, window: Float, enabled: Boolean, onEnter: () -> Unit): Float {
        if (!enabled) return raw
        val near = abs(raw - neutral) <= window
        if (near && !inside) onEnter()
        inside = near
        return if (near) neutral else raw
    }
}

/**
 * Adjustment slider with a neutral point (spec: "one selected parameter at a time with a
 * neutral-point slider"). Fill grows from the neutral point; at neutral the value sticks within
 * [app.luma.designsystem.theme.LumaDetentTokens.neutralWindowFraction] with one soft tick.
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
    valueText: (Float) -> String = { v -> (if (v > 0f) "+" else "") + v.roundToInt() },
) {
    val colors = LumaTheme.colors
    val detents = LumaTheme.motion.detents
    val haptics = LumaTheme.haptics
    val view = LocalView.current
    val detent = remember(neutral) { Detent(neutral) }
    val span = valueRange.endInclusive - valueRange.start
    val widthPx = remember { floatArrayOf(1f) }
    val raw = remember { floatArrayOf(Float.NaN) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    // Gesture blocks outlive recompositions; always call the latest callback.
    val currentOnValueChange by rememberUpdatedState(onValueChange)
    fun emit(v: Float) {
        val clamped = v.coerceIn(valueRange.start, valueRange.endInclusive)
        raw[0] = clamped
        currentOnValueChange(
            detent.apply(clamped, span * detents.neutralWindowFraction, detents.enabled) {
                haptics.perform(view, LumaHapticEvent.Detent)
            }
        )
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
                        emit(target)
                        true
                    }
                }
                .pointerInput(enabled, valueRange, neutral) {
                    if (!enabled) return@pointerInput
                    detectTapGestures(
                        onDoubleTap = {
                            emit(neutral)
                            detent.inside = true
                        }
                    )
                }
                .draggable(
                    orientation = Orientation.Horizontal,
                    enabled = enabled,
                    onDragStarted = { raw[0] = value() },
                    state =
                        rememberDraggableState { delta ->
                            val dir = if (rtl) -1f else 1f
                            val base = if (raw[0].isNaN()) value() else raw[0]
                            emit(base + dir * delta / widthPx[0] * span)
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
 * centre indicator, reset on the left and a tappable degree readout (numeric entry, spec).
 * Restrained 0 degree detent with a single tick; can be disabled via the detent tokens.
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
) {
    val colors = LumaTheme.colors
    val detents = LumaTheme.motion.detents
    val haptics = LumaTheme.haptics
    val view = LocalView.current
    val detent = remember { Detent(0f) }
    val raw = remember { floatArrayOf(Float.NaN) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val pxPerDegree = with(density) { 9.dp.toPx() }
    val currentOnDegreesChange by rememberUpdatedState(onDegreesChange)
    fun emit(v: Float) {
        val clamped = v.coerceIn(range.start, range.endInclusive)
        raw[0] = clamped
        currentOnDegreesChange(
            detent.apply(clamped, detents.straightenWindowDegrees, detents.enabled) {
                haptics.perform(view, LumaHapticEvent.Detent)
            }
        )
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
                            emit(target)
                            true
                        }
                    }
                    .draggable(
                        orientation = Orientation.Horizontal,
                        onDragStarted = { raw[0] = degrees() },
                        state =
                            rememberDraggableState { delta ->
                                val base = if (raw[0].isNaN()) degrees() else raw[0]
                                emit(base - delta / pxPerDegree)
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
            .heightIn(min = 72.dp)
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
            .padding(horizontal = 10.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LumaIcon(icon, null, size = 24.dp)
        if (label != null) {
            Spacer(Modifier.height(6.dp))
            LumaText(label, style = LumaTheme.typography.body, maxLines = 1)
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
