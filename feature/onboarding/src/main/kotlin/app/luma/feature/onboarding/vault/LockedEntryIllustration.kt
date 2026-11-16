package app.luma.feature.onboarding.vault

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.luma.designsystem.foundation.LumaIcon
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.onboarding.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The miniature that answers "I'll never find this again". Hand-drawn from
 * `docs/design/locked-entry-illustration.svg`: the cropped All bar, the grid icon ringed in bronze,
 * one connector to the View options sheet, and Locked as the only loud row.
 *
 * Everything is a design-system token, so both themes work by construction. Labels are real `Text`
 * nodes (they scale with font scale); only the ring, connector, lock and hairlines are drawn. The
 * scene keeps its 640 x 380 proportion at 1x and shrinks to fit a narrow screen; at font scale 2.0
 * the sheet grows downward with its labels instead of clipping them, while the ring and connector
 * are re-anchored to the measured positions.
 *
 * Motion is one pass and never loops: ring 280 ms, connector 320 ms after an 80 ms beat, the Locked
 * row 200 ms after the connector lands. Reduced motion shows the final state; a tap or scroll on
 * the sheet finishes it immediately.
 */
@Composable
internal fun LockedEntryIllustration(modifier: Modifier = Modifier) {
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    val reduced = LumaTheme.motion.reduced
    val density = LocalDensity.current
    var ring by remember { mutableFloatStateOf(if (reduced) 1f else 0f) }
    var connector by remember { mutableFloatStateOf(if (reduced) 1f else 0f) }
    var row by remember { mutableFloatStateOf(if (reduced) 1f else 0f) }
    var animation by remember { mutableStateOf<Job?>(null) }
    val finish = remember {
        {
            animation?.cancel()
            animation = null
            ring = 1f
            connector = 1f
            row = 1f
        }
    }
    LaunchedEffect(reduced) {
        if (reduced) {
            ring = 1f
            connector = 1f
            row = 1f
            return@LaunchedEffect
        }
        ring = 0f
        connector = 0f
        row = 0f
        animation = launch {
            animate(0f, 1f, animationSpec = tween(280, easing = LumaEasing.Standard)) { v, _ ->
                ring = v
            }
            delay(80)
            animate(0f, 1f, animationSpec = tween(320, easing = LumaEasing.Standard)) { v, _ ->
                connector = v
            }
            delay(200)
            animate(0f, 1f, animationSpec = tween(200, easing = LumaEasing.Standard)) { v, _ ->
                row = v
            }
        }
    }

    val description = stringResource(R.string.onb_vault_illustration)
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // 640 x 380 at 1x; on a phone it shrinks with width and stops growing on a tablet.
        val scale = minOf(maxWidth / BASE_WIDTH, MAX_SCALE)
        val unit = with(density) { scale * density.density }
        var ringCenter by remember { mutableStateOf(Offset.Zero) }
        var sheetTop by remember { mutableStateOf(0f) }
        Box(
            Modifier.align(Alignment.Center)
                .width(BASE_WIDTH * scale)
                .clip(RoundedCornerShape(20.dp * scale))
                .background(colors.canvas)
                .clearAndSetSemantics { contentDescription = description }
                // Any touch means "I have seen enough": finish the one pass instead of replaying.
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        awaitPointerEvent(PointerEventPass.Initial)
                        finish()
                    }
                }
        ) {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(150.dp * scale))
                Sheet(
                    scale = scale,
                    rowProgress = row,
                    modifier =
                        Modifier.fillMaxWidth()
                            .padding(horizontal = 48.dp * scale)
                            .onGloballyPositioned { sheetTop = it.positionInParent().y },
                )
                // The reference's quiet bottom margin, so the sheet never touches the canvas edge.
                Spacer(Modifier.height(44.dp * scale))
            }

            // Cropped All bar: editorial serif title, the one entry at the right.
            LumaText(
                text = stringResource(R.string.onb_vault_all),
                style = type.headline.copy(fontSize = (26f * scale).sp),
                color = colors.content,
                maxLines = 1,
                modifier = Modifier.offset(x = 48.dp * scale, y = 40.dp * scale),
            )
            Box(
                Modifier.offset(x = 548.dp * scale, y = 32.dp * scale)
                    .size(46.dp * scale)
                    .onGloballyPositioned {
                        val position = it.positionInParent()
                        ringCenter =
                            Offset(
                                position.x + it.size.width / 2f,
                                position.y + it.size.height / 2f,
                            )
                    },
                contentAlignment = Alignment.Center,
            ) {
                LumaIcon(
                    LumaIcons.Grid,
                    contentDescription = null,
                    tint = colors.content.copy(alpha = 0.85f),
                    size = 22.dp * scale,
                )
            }

            // Ring and connector are one drawing, anchored to measured positions so a grown sheet
            // never detaches the line.
            Canvas(Modifier.matchParentSize()) {
                if (ringCenter == Offset.Zero) return@Canvas
                val radius = 23f * unit
                drawCircle(colors.accent.copy(alpha = 0.06f * ring), radius, ringCenter)
                drawArc(
                    color = colors.accent.copy(alpha = 0.95f),
                    startAngle = -90f,
                    sweepAngle = 360f * ring,
                    useCenter = false,
                    topLeft = Offset(ringCenter.x - radius, ringCenter.y - radius),
                    size = Size(radius * 2f, radius * 2f),
                    style = Stroke(width = 1.5f * unit, cap = StrokeCap.Round),
                )

                val start = Offset(ringCenter.x, ringCenter.y + radius + 2f * unit)
                val end = Offset(330.dp.toPx() * scale, sheetTop)
                val path =
                    Path().apply {
                        moveTo(start.x, start.y)
                        cubicTo(
                            start.x,
                            start.y + 48f * unit,
                            470.dp.toPx() * scale,
                            sheetTop - 18f * unit,
                            end.x,
                            end.y,
                        )
                    }
                val measure = PathMeasure().apply { setPath(path, false) }
                val traced = Path()
                measure.getSegment(0f, measure.length * connector, traced, true)
                drawPath(
                    traced,
                    colors.accent.copy(alpha = 0.4f),
                    style = Stroke(width = 1.2f * unit, cap = StrokeCap.Round),
                )
                if (connector > 0.99f) {
                    drawCircle(colors.accent.copy(alpha = 0.6f), 2.6f * unit, end)
                }
            }
        }
    }
}

@Composable
private fun Sheet(scale: Float, rowProgress: Float, modifier: Modifier = Modifier) {
    val colors = LumaTheme.colors
    val type = LumaTheme.typography
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp * scale))
            .background(colors.surface)
            .drawBehind {
                drawRoundRect(
                    color = colors.content.copy(alpha = 0.08f),
                    cornerRadius = CornerRadius(18.dp.toPx() * scale),
                    style = Stroke(width = 1.dp.toPx() * scale),
                )
            }
            .padding(vertical = 16.dp * scale)
    ) {
        Box(
            Modifier.align(Alignment.CenterHorizontally)
                .width(48.dp * scale)
                .height(4.dp * scale)
                .background(colors.divider, RoundedCornerShape(2.dp * scale))
        )
        Spacer(Modifier.height(10.dp * scale))
        Box(
            Modifier.fillMaxWidth().padding(start = 24.dp * scale).heightIn(min = 18.dp * scale),
            contentAlignment = Alignment.CenterStart,
        ) {
            LumaText(
                text = stringResource(R.string.onb_vault_view_options).uppercase(),
                style =
                    type.caption.copy(
                        fontSize = (11f * scale).sp,
                        letterSpacing = (0.9f * scale).sp,
                        fontWeight = FontWeight.Medium,
                    ),
                color = colors.content.copy(alpha = 0.55f),
                maxLines = 1,
            )
        }
        Spacer(Modifier.height(6.dp * scale))
        Row(
            Modifier.fillMaxWidth()
                .padding(horizontal = 16.dp * scale)
                .heightIn(min = 48.dp * scale)
                .background(
                    colors.accent.copy(alpha = 0.07f * rowProgress),
                    RoundedCornerShape(10.dp * scale),
                )
                .drawBehind {
                    val stroke = 1.dp.toPx() * scale
                    val alpha = 0.5f * rowProgress
                    drawLine(
                        colors.accent.copy(alpha = alpha),
                        Offset(0f, stroke / 2f),
                        Offset(size.width, stroke / 2f),
                        stroke,
                    )
                    drawLine(
                        colors.accent.copy(alpha = alpha),
                        Offset(0f, size.height - stroke / 2f),
                        Offset(size.width, size.height - stroke / 2f),
                        stroke,
                    )
                }
                .padding(horizontal = 12.dp * scale, vertical = 8.dp * scale),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(16.dp * scale, 19.dp * scale)) {
                val k = size.width / 16f
                val stroke = Stroke(width = 1.6f * k, cap = StrokeCap.Round)
                drawRoundRect(
                    color = colors.accent,
                    topLeft = Offset(0f, 7f * k),
                    size = Size(16f * k, 12f * k),
                    cornerRadius = CornerRadius(2.5f * k),
                    style = stroke,
                )
                val shackle =
                    Path().apply {
                        moveTo(3.5f * k, 7f * k)
                        lineTo(3.5f * k, 4.5f * k)
                        arcTo(
                            Rect(3.5f * k, 0f, 12.5f * k, 9f * k),
                            startAngleDegrees = 180f,
                            sweepAngleDegrees = 180f,
                            forceMoveTo = false,
                        )
                        lineTo(12.5f * k, 7f * k)
                    }
                drawPath(shackle, colors.accent, style = stroke)
            }
            Spacer(Modifier.width(12.dp * scale))
            LumaText(
                text = stringResource(R.string.onb_vault_locked),
                style =
                    type.title.copy(
                        fontSize = (16f * scale).sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                color = colors.accent,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            LumaIcon(
                LumaIcons.ChevronRight,
                contentDescription = null,
                tint = colors.accent.copy(alpha = 0.8f),
                size = 16.dp * scale,
            )
        }
        Spacer(Modifier.height(6.dp * scale))
        QuietRow(stringResource(R.string.onb_vault_recently_deleted), scale)
        QuietRow(stringResource(R.string.onb_vault_more_settings), scale)
        Spacer(Modifier.height(8.dp * scale))
    }
}

@Composable
private fun QuietRow(text: String, scale: Float) {
    Box(
        Modifier.fillMaxWidth().padding(start = 24.dp * scale).heightIn(min = 34.dp * scale),
        contentAlignment = Alignment.CenterStart,
    ) {
        LumaText(
            text = text,
            style = LumaTheme.typography.body.copy(fontSize = (14f * scale).sp),
            color = LumaTheme.colors.content.copy(alpha = 0.45f),
            maxLines = 1,
        )
    }
}

private val BASE_WIDTH: Dp = 640.dp

/** A miniature stops being a miniature past this; a tablet gets whitespace, not a poster. */
private const val MAX_SCALE = 0.62f
