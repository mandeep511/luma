package app.luma.feature.wardrobe.generation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.luma.core.model.GenerationResult
import app.luma.designsystem.component.LumaButton
import app.luma.designsystem.component.LumaButtonSize
import app.luma.designsystem.component.LumaButtonStyle
import app.luma.designsystem.component.LumaGeneratedLabel
import app.luma.designsystem.component.LumaImage
import app.luma.designsystem.component.LumaLinkButton
import app.luma.designsystem.component.LumaStatusLead
import app.luma.designsystem.component.LumaStatusLine
import app.luma.designsystem.foundation.LumaText
import app.luma.designsystem.icons.LumaIcons
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.wardrobe.ui.LocalWardrobeImages
import kotlinx.coroutines.launch

/** Glint lap around the canvas while generating (motion.md, wardrobe generation reveal). */
private const val GLINT_LAP_MILLIS = 1_600

/**
 * The run's quiet surfaces under the canvas: the per-request indicator with progress while running,
 * the recovery panel after a failure, and the queued chip. Reads [GenerationController.run] here,
 * so a phase change recomposes this block only; the progress itself is read in the ring's draw.
 */
@Composable
fun GenerationStatus(
    c: GenerationController,
    onRecovery: (Recovery) -> Unit,
    onOpenSettings: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (val r = c.run) {
        is RunState.Running -> if (c.progressVisible) RunningLine(c, modifier)
        is RunState.Failed ->
            FailedPanel(r, onRecovery = { if (!c.perform(it)) onRecovery(it) }, modifier = modifier)
        else -> {
            val q = c.queued
            if (q != null) {
                LumaStatusLine(
                    text =
                        AnnotatedString(
                            if (q.waitingForWifi) "Preview queued · waits for Wi-Fi"
                            else "Preview queued · sends when you're online"
                        ),
                    lead = remember { LumaStatusLead.Glyph(LumaIcons.Clock) },
                    modifier = modifier,
                    action = {
                        LumaLinkButton("Change", onClick = { onOpenSettings("gen.queue_network") })
                    },
                    onDismiss = c::cancelQueued,
                    dismissLabel = "Cancel queued preview",
                )
            }
        }
    }
}

@Composable
private fun RunningLine(c: GenerationController, modifier: Modifier) {
    val lead =
        if (c.indeterminate) remember { LumaStatusLead.Indeterminate() }
        else remember(c) { LumaStatusLead.Progress(c.progress) }
    LumaStatusLine(
        text = {
            val r = c.run as? RunState.Running
            AnnotatedString(
                when {
                    r == null -> ""
                    r.slow -> "Still working. This can take a minute."
                    r.phase == RunPhase.Working ->
                        c.stage?.let { "$it · ${r.providerName}" }
                            ?: "Making your preview · ${r.providerName}"
                    else -> r.indicator
                }
            )
        },
        lead = lead,
        modifier = modifier,
        action = { LumaLinkButton("Cancel", onClick = c::cancel, quiet = true) },
        onDismiss = c::hideProgress,
        dismissLabel = "Continue in background",
    )
}

@Composable
private fun FailedPanel(r: RunState.Failed, onRecovery: (Recovery) -> Unit, modifier: Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = LumaTheme.spacing.screenMargin, vertical = 8.dp)
    ) {
        LumaText(r.message, style = LumaTheme.typography.title)
        LumaText(
            "Your collage is unchanged.",
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
        FlowRow(
            Modifier.padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            r.actions.forEachIndexed { i, a ->
                LumaButton(
                    a.label,
                    onClick = { onRecovery(a) },
                    style =
                        if (i == 0 && a != Recovery.Dismiss) LumaButtonStyle.Secondary
                        else LumaButtonStyle.Text,
                    size = LumaButtonSize.Compact,
                )
            }
        }
    }
}

/**
 * Wraps the exact collage while a preview is being made: a point of light laps the outline (1.6 s)
 * and the collage settles from full strength to 35% between 40% and 100% of progress. Both are read
 * in draw/layer lambdas only. Reduced motion: no glint, no fade (the status line carries it).
 */
fun Modifier.generating(
    active: Boolean,
    progress: () -> Float,
    glint: () -> Float,
    color: Color,
): Modifier =
    if (!active) this
    else
        this.graphicsLayer {
                val p = progress()
                alpha = if (p <= 0.4f) 1f else 1f - 0.65f * ((p - 0.4f) / 0.6f)
            }
            .drawWithCache {
                val r = 16.dp.toPx()
                val path =
                    Path().apply {
                        addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r)))
                    }
                val measure = PathMeasure().apply { setPath(path, false) }
                val length = measure.length
                val radius = 28.dp.toPx()
                val brush =
                    Brush.radialGradient(
                        listOf(color.copy(alpha = 0.55f), color.copy(alpha = 0f)),
                        center = Offset.Zero,
                        radius = radius,
                    )
                onDrawWithContent {
                    drawContent()
                    val pos = measure.getPosition(length * glint())
                    translate(pos.x, pos.y) { drawCircle(brush, radius, center = Offset.Zero) }
                }
            }

/** Glint phase 0..1 for [Modifier.generating]; a constant 0 under reduced motion. */
@Composable
fun rememberGlint(active: Boolean): () -> Float {
    if (!active || LumaTheme.motion.reduced) return remember { { 0f } }
    val t = rememberInfiniteTransition(label = "glint")
    val v =
        t.animateFloat(
            0f,
            1f,
            infiniteRepeatable(tween(GLINT_LAP_MILLIS, easing = LinearEasing), RepeatMode.Restart),
            label = "glintLap",
        )
    return remember(v) { { v.value } }
}

/**
 * A finished render over the collage (screen 20). It develops in on `drift` (opacity, 1.015 to 1),
 * then the label arrives on `focus`. Press and hold shows the exact collage underneath ("Hold to
 * compare") on `focus` while held. The label is always there: Gallery puts no mark in the pixels.
 *
 * [revealed] true skips the reveal (an older preview opened from the AI preview tab).
 */
@Composable
fun GeneratedPreviewPane(
    result: GenerationResult,
    collage: @Composable BoxScope.() -> Unit,
    modifier: Modifier = Modifier,
    revealed: Boolean = false,
) {
    val motion = LumaTheme.motion
    val images = LocalWardrobeImages.current
    val develop = remember(result.renderKey) { Animatable(if (revealed) 1f else 0f) }
    val label = remember(result.renderKey) { Animatable(if (revealed) 1f else 0f) }
    val compare = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val arrival = motion.scales.arrivalFrom
    LaunchedEffect(result.renderKey) {
        if (develop.value < 1f) develop.animateTo(1f, motion.opacity(LumaSprings.drift))
        if (label.value < 1f) label.animateTo(1f, motion.opacity(LumaSprings.focus))
    }
    val text =
        remember(result.record) {
            "Generated · ${result.record.providerName} · ${result.record.model}"
        }
    Box(
        modifier
            .pointerInput(result.renderKey) {
                detectTapGestures(
                    onPress = {
                        scope.launch { compare.animateTo(0f, motion.opacity(LumaSprings.focus)) }
                        tryAwaitRelease()
                        scope.launch { compare.animateTo(1f, motion.opacity(LumaSprings.focus)) }
                    }
                )
            }
            .semantics { contentDescription = "$text. Press and hold to compare with the collage." }
    ) {
        collage()
        LumaImage(
            images.render(result.imageKey),
            Modifier.fillMaxSize().graphicsLayer {
                val d = develop.value
                alpha = d * compare.value
                val s = arrival + (1f - arrival) * d
                scaleX = s
                scaleY = s
            },
            contentScale = ContentScale.Fit,
            placeholder = LumaTheme.colors.surfaceTint,
        )
        LumaGeneratedLabel(
            Modifier.align(Alignment.BottomStart).padding(12.dp).graphicsLayer {
                alpha = label.value
                translationY = (1f - label.value) * 8.dp.toPx()
            },
            text = text,
        )
    }
}

/** "Hold to compare" hint row under a preview. */
@Composable
fun CompareHint(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        LumaText(
            "Details may change. Fit is not guaranteed. Hold to compare.",
            style = LumaTheme.typography.body,
            color = LumaTheme.colors.contentSecondary,
        )
    }
}
