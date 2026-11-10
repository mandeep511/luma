package app.luma.feature.settings.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.theme.LumaTheme

enum class CheckStatus {
    Pending,
    Running,
    Pass,
    Warn,
    Fail,
}

/** One step; each field is its own state, so a step updates in place without touching others. */
@Stable
class CheckStepState(initialText: String) {
    var status by mutableStateOf(CheckStatus.Pending)
    var text by mutableStateOf(initialText)
    var detail by mutableStateOf<String?>(null)
    /** Optional action under the detail ("Add credit ↗"). */
    var actionLabel by mutableStateOf<String?>(null)
    var onAction: (() -> Unit)? = null
}

/** Fixed-size list of steps, created once (section 2.6 / 12 "Async rows"). */
@Stable
class CheckSequenceState(labels: List<String>) {
    private val initial = labels
    val steps: List<CheckStepState> = labels.map(::CheckStepState)

    var running by mutableStateOf(false)
    /** Null before the first run; true if the last run passed (warnings allowed). */
    var passed by mutableStateOf<Boolean?>(null)

    fun reset() {
        steps.forEachIndexed { i, s ->
            s.status = CheckStatus.Pending
            s.text = initial[i]
            s.detail = null
            s.actionLabel = null
            s.onAction = null
        }
        passed = null
    }
}

/**
 * `LumaCheckSequence` (TODO-move): 22dp status circle + body text + optional caption per step. Rows
 * exist from the start; icons swap by state in draw, text updates in place.
 */
@Composable
fun CheckSequence(state: CheckSequenceState, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        state.steps.forEach { CheckStepRow(it) }
    }
}

@Composable
private fun CheckStepRow(step: CheckStepState) {
    val colors = LumaTheme.colors
    Row(verticalAlignment = Alignment.Top) {
        StatusGlyph(step)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            LumaText(
                step.text,
                style = LumaTheme.typography.body,
                color =
                    if (step.status == CheckStatus.Pending) colors.contentSecondary
                    else colors.content,
            )
            step.detail?.let {
                LumaText(it, style = LumaTheme.typography.caption, color = colors.contentSecondary)
            }
            step.actionLabel?.let { label ->
                app.luma.designsystem.component.LumaLinkButton(label, { step.onAction?.invoke() })
            }
        }
    }
}

@Composable
private fun StatusGlyph(step: CheckStepState) {
    val colors = LumaTheme.colors
    val reduced = LumaTheme.motion.reduced
    val running = step.status == CheckStatus.Running
    val spin =
        if (running && !reduced) {
            rememberInfiniteTransition("check")
                .animateFloat(
                    0f,
                    360f,
                    infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart),
                    "spin",
                )
        } else null
    Box(
        Modifier.padding(top = 1.dp).size(22.dp).drawBehind {
            val stroke = 2.dp.toPx()
            val r = size.minDimension / 2 - stroke / 2
            when (step.status) {
                CheckStatus.Pending -> drawCircle(colors.divider, r, style = Stroke(stroke))
                CheckStatus.Running -> {
                    drawCircle(
                        colors.divider,
                        r,
                        style = Stroke(stroke),
                        alpha = if (reduced) 0.5f else 1f,
                    )
                    if (spin != null) {
                        rotate(spin.value) {
                            drawArc(
                                colors.accent,
                                0f,
                                100f,
                                false,
                                topLeft = Offset(stroke / 2, stroke / 2),
                                size = Size(size.width - stroke, size.height - stroke),
                                style = Stroke(stroke, cap = StrokeCap.Round),
                            )
                        }
                    }
                }
                CheckStatus.Pass -> {
                    drawCircle(colors.success, size.minDimension / 2)
                    val p =
                        Path().apply {
                            moveTo(size.width * 0.28f, size.height * 0.52f)
                            lineTo(size.width * 0.44f, size.height * 0.68f)
                            lineTo(size.width * 0.74f, size.height * 0.36f)
                        }
                    drawPath(p, colors.surface, style = Stroke(stroke, cap = StrokeCap.Round))
                }
                CheckStatus.Warn,
                CheckStatus.Fail -> {
                    val tint = if (step.status == CheckStatus.Fail) colors.error else colors.accent
                    drawCircle(tint, size.minDimension / 2)
                    val x = size.width / 2
                    drawLine(
                        colors.surface,
                        Offset(x, size.height * 0.26f),
                        Offset(x, size.height * 0.58f),
                        stroke,
                        StrokeCap.Round,
                    )
                    drawCircle(colors.surface, stroke * 0.7f, Offset(x, size.height * 0.74f))
                }
            }
        }
    )
}
