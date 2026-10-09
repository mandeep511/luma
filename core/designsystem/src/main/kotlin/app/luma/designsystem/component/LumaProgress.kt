package app.luma.designsystem.component

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.foundation.lumaProbe
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaTheme

/**
 * Circular progress. [progress] null = indeterminate (a static 3/4 arc rotated in the graphics
 * layer, so nothing is re-recorded per frame; static under reduced motion). For a value that
 * streams (indexing), use the `() -> Float` overload: it reads the value in draw only.
 */
@Composable
fun LumaProgressRing(
    progress: Float?,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    strokeWidth: Dp = 2.dp,
    color: Color = LumaTheme.colors.accent,
    trackColor: Color = LumaTheme.colors.divider,
) {
    if (progress == null) {
        IndeterminateRing(modifier, size, strokeWidth, color, trackColor)
    } else {
        LumaProgressRing({ progress }, modifier, size, strokeWidth, color, trackColor)
    }
}

/**
 * Determinate ring whose [progress] is read only in draw and semantics: a ticking value invalidates
 * draw, never composition, and the cached stroke survives.
 */
@Composable
fun LumaProgressRing(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    strokeWidth: Dp = 2.dp,
    color: Color = LumaTheme.colors.accent,
    trackColor: Color = LumaTheme.colors.divider,
) {
    lumaProbe("LumaProgressRing")
    Spacer(
        modifier
            .size(size)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(progress().coerceIn(0f, 1f), 0f..1f)
            }
            .drawWithCache {
                val w = strokeWidth.toPx()
                val inset = Offset(w / 2f, w / 2f)
                val arcSize = Size(this.size.width - w, this.size.height - w)
                val stroke = Stroke(width = w, cap = StrokeCap.Round)
                onDrawBehind {
                    drawArc(trackColor, 0f, 360f, false, inset, arcSize, style = stroke)
                    val sweep = 360f * progress().coerceIn(0f, 1f)
                    if (sweep > 0f) {
                        drawArc(color, -90f, sweep, false, inset, arcSize, style = stroke)
                    }
                }
            }
    )
}

@Composable
private fun IndeterminateRing(
    modifier: Modifier,
    size: Dp,
    strokeWidth: Dp,
    color: Color,
    trackColor: Color,
) {
    val rotation: State<Float>? =
        if (!LumaTheme.motion.reduced) {
            rememberInfiniteTransition(label = "ring")
                .animateFloat(
                    initialValue = 0f,
                    targetValue = 360f,
                    animationSpec =
                        infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
                    label = "ringRotation",
                )
        } else null
    Spacer(
        modifier
            .size(size)
            .semantics { stateDescription = "In progress" }
            .graphicsLayer { if (rotation != null) rotationZ = rotation.value }
            .drawWithCache {
                val w = strokeWidth.toPx()
                val inset = Offset(w / 2f, w / 2f)
                val arcSize = Size(this.size.width - w, this.size.height - w)
                val stroke = Stroke(width = w, cap = StrokeCap.Round)
                onDrawBehind {
                    drawArc(trackColor, 0f, 360f, false, inset, arcSize, style = stroke)
                    drawArc(color, -90f, 270f, false, inset, arcSize, style = stroke)
                }
            }
    )
}

/** Text whose value is read in its own recompose scope, so only this leaf updates. */
@Composable
internal fun LumaLiveText(
    text: () -> String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
) {
    LumaText(text(), style = style, color = color, modifier = modifier, maxLines = maxLines)
}

/**
 * Linear progress (board 07 H, mock 18): 6dp rounded bar, accent fill on a sand track. [progress]
 * is a lambda so a streaming value (indexing) only invalidates draw.
 */
@Composable
fun LumaLinearProgress(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    height: Dp = 6.dp,
    color: Color = LumaTheme.colors.accent,
    trackColor: Color = LumaTheme.colors.accentContainer,
    contentDescription: String? = null,
) {
    Spacer(
        modifier
            .fillMaxWidth()
            .height(height)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(progress().coerceIn(0f, 1f), 0f..1f)
                if (contentDescription != null) stateDescription = contentDescription
            }
            .drawBehind {
                val r = CornerRadius(this.size.height / 2f)
                drawRoundRect(trackColor, cornerRadius = r)
                val p = progress().coerceIn(0f, 1f)
                if (p > 0f) {
                    val w = (this.size.width * p).coerceAtLeast(this.size.height)
                    drawRoundRect(color, size = Size(w, this.size.height), cornerRadius = r)
                }
            }
    )
}

/** AI indexing readiness. Partial, paused and complete are visibly different (spec). */
enum class LumaIndexingState {
    Running,
    Paused,
    Complete,
    Unavailable,
}

@Immutable
data class LumaIndexingProgress(
    val indexed: Int,
    val total: Int,
    val state: LumaIndexingState,
) {
    val fraction: Float
        get() = if (total <= 0) 0f else indexed.toFloat() / total
}

/**
 * Compact indexing line used above search results (board 03, mock 06): status ring, label, trailing
 * "Coverage ›" link. Partial readiness reads differently from "no results".
 */
@Composable
fun LumaIndexingStatus(
    progress: LumaIndexingProgress,
    label: String,
    onCoverage: () -> Unit,
    modifier: Modifier = Modifier,
    coverageLabel: String = "Coverage",
) =
    LumaIndexingStatus(
        state = progress.state,
        fraction = { progress.fraction },
        label = { label },
        onCoverage = onCoverage,
        modifier = modifier,
        coverageLabel = coverageLabel,
    )

/**
 * Streaming form of [LumaIndexingStatus]: [state] changes rarely and is a plain value; [fraction]
 * is read in the ring's draw and [label] in a leaf text, so an indexing tick recomposes at most the
 * label (throttle it to about 4 Hz upstream) and never the row.
 */
@Composable
fun LumaIndexingStatus(
    state: LumaIndexingState,
    fraction: () -> Float,
    label: () -> String,
    onCoverage: () -> Unit,
    modifier: Modifier = Modifier,
    coverageLabel: String = "Coverage",
) {
    lumaProbe("LumaIndexingStatus")
    val colors = LumaTheme.colors
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = LumaTheme.layout.minTouchTarget)
            .padding(start = LumaTheme.spacing.screenMargin, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (state) {
            LumaIndexingState.Complete ->
                app.luma.designsystem.foundation.LumaIcon(
                    LumaIcons.Check,
                    null,
                    tint = colors.success,
                    size = 18.dp,
                )
            LumaIndexingState.Paused ->
                app.luma.designsystem.foundation.LumaIcon(
                    LumaIcons.Pause,
                    null,
                    tint = colors.contentSecondary,
                    size = 18.dp,
                )
            LumaIndexingState.Unavailable ->
                app.luma.designsystem.foundation.LumaIcon(
                    LumaIcons.Alert,
                    null,
                    tint = colors.contentSecondary,
                    size = 18.dp,
                )
            LumaIndexingState.Running ->
                LumaProgressRing(
                    progress = fraction,
                    size = 18.dp,
                    color = colors.success,
                    trackColor = colors.divider,
                )
        }
        Spacer(Modifier.width(10.dp))
        LumaLiveText(
            label,
            style = LumaTheme.typography.bodyNumeric,
            color = colors.contentSecondary,
            modifier = Modifier.weight(1f),
            maxLines = 1,
        )
        LumaLinkButton(coverageLabel, onClick = onCoverage)
    }
}

/**
 * Full readiness block (mock 18 "Photo understanding"): title, status, progress, count line, and an
 * action slot (e.g. "Resume when ready").
 */
@Composable
fun LumaIndexingCard(
    title: String,
    status: String,
    countLabel: String,
    progress: () -> Float,
    modifier: Modifier = Modifier,
    paused: Boolean = false,
    action: (@Composable () -> Unit)? = null,
) = LumaIndexingCard(title, status, { countLabel }, progress, modifier, paused, action)

/**
 * Streaming form: [countLabel] is read in a leaf text and [progress] in draw, so a count tick never
 * recomposes the card. Throttle [countLabel] changes to about 4 Hz upstream.
 */
@Composable
fun LumaIndexingCard(
    title: String,
    status: String,
    countLabel: () -> String,
    progress: () -> Float,
    modifier: Modifier = Modifier,
    paused: Boolean = false,
    action: (@Composable () -> Unit)? = null,
) {
    lumaProbe("LumaIndexingCard")
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        LumaListRow(
            title = title,
            supporting = status,
            leading = { LumaIconWell(if (paused) LumaIcons.Pause else LumaIcons.Sparkle) },
        )
        Column(Modifier.padding(horizontal = LumaTheme.spacing.screenMargin)) {
            // The count line below carries the spoken count; the bar carries the range info.
            LumaLinearProgress(progress = progress)
            Spacer(Modifier.height(10.dp))
            LumaLiveText(
                countLabel,
                style = LumaTheme.typography.bodyNumeric,
                color = LumaTheme.colors.contentSecondary,
            )
        }
        if (action != null) {
            Row(Modifier.padding(horizontal = LumaTheme.spacing.screenMargin)) { action() }
        }
    }
}
