package app.luma.feature.search.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.core.model.SearchPhase
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import app.luma.feature.search.state.SearchController
import kotlin.math.PI
import kotlin.math.cos
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * "Thinking without spinners" (motion.md §g): the sparkle's four petals dim in sequence like
 * aperture blades (1200ms period, 150ms phase offset, opacity 1 → 0.35 → 1), only while [running]
 * is true. When a result lands ([glint] bumps) one band of light crosses the glyph, masked to it,
 * once on `drift`.
 *
 * Recomposition: the composable reads `running` through a derived state, so it recomposes only
 * when work starts or stops. The frame clock and the glint position are read in draw only. Petal
 * paths are cached per size; the frame loop allocates nothing. Reduced motion: petals rest at a
 * steady 60% while running and the glint is skipped.
 */
@Composable
internal fun ThinkingSparkle(
    running: () -> Boolean,
    glint: () -> Int,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
) {
    val isRunning by remember { derivedStateOf(running) }
    val reduced = LumaTheme.motion.reduced
    val color = LumaTheme.colors.accent
    // -1 = at rest (full petals); >= 0 = elapsed millis since work started.
    val clock = remember { mutableLongStateOf(REST) }
    val band = remember { Animatable(0f) }
    LaunchedEffect(isRunning, reduced) {
        if (!isRunning || reduced) {
            clock.longValue = REST
            return@LaunchedEffect
        }
        var start = -1L
        while (true) {
            withInfiniteAnimationFrameMillis { now ->
                if (start < 0) start = now
                clock.longValue = now - start
            }
        }
    }
    val currentGlint by rememberUpdatedState(glint)
    LaunchedEffect(reduced) {
        if (reduced) return@LaunchedEffect
        var last = currentGlint()
        snapshotFlow { currentGlint() }
            .distinctUntilChanged()
            .collect { value ->
                if (value == last) return@collect
                last = value
                launch {
                    band.snapTo(0f)
                    band.animateTo(1f, LumaSprings.drift)
                    band.snapTo(0f)
                }
            }
    }
    Spacer(
        modifier
            .size(size)
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val petals = petalPaths(this.size)
                val w = this.size.width
                // One band, built once per size and translated in draw (no per-frame allocation).
                val bandBrush =
                    Brush.linearGradient(
                        0f to Color.Transparent,
                        0.5f to Color.White.copy(alpha = 0.85f),
                        1f to Color.Transparent,
                        start = Offset.Zero,
                        end = Offset(w * 0.5f, this.size.height),
                    )
                onDrawBehind {
                    val t = clock.longValue
                    for (i in 0 until 4) {
                        val a =
                            when {
                                t < 0 -> if (isRunning) STEADY_REDUCED else 1f
                                else -> petalAlpha(t, i)
                            }
                        drawPath(petals[i], color, alpha = a)
                    }
                    val g = band.value
                    if (g > 0f && g < 1f) {
                        val x = -w * 0.6f + g * w * 2.2f
                        translate(left = x) {
                            drawRect(
                                bandBrush,
                                topLeft = Offset(-x, 0f),
                                size = this.size,
                                blendMode = BlendMode.SrcAtop,
                            )
                        }
                    }
                }
            }
    )
}

private const val REST = -1L
private const val PERIOD = 1200L
private const val OFFSET = 150L
private const val STEADY_REDUCED = 0.6f

/** 1 → 0.35 → 1 over one period, petal [i] lagging by [OFFSET]. Pure, allocation-free. */
internal fun petalAlpha(elapsedMillis: Long, i: Int): Float {
    val t = elapsedMillis - i * OFFSET
    if (t < 0) return 1f
    val phase = (t % PERIOD).toFloat() / PERIOD
    val dip = 0.5f - 0.5f * cos(2f * PI.toFloat() * phase)
    return 1f - 0.65f * dip
}

/** Four petals of a four-pointed star (N, E, S, W), built once per size. */
private fun petalPaths(size: Size): Array<Path> {
    val cx = size.width / 2f
    val cy = size.height / 2f
    val r = size.minDimension * 0.46f
    val w = r * 0.30f
    return Array(4) { i ->
        Path().apply {
            // Tip direction (dx, dy) and its perpendicular (px, py).
            val (dx, dy) =
                when (i) {
                    0 -> 0f to -1f
                    1 -> 1f to 0f
                    2 -> 0f to 1f
                    else -> -1f to 0f
                }
            val px = -dy
            val py = dx
            moveTo(cx, cy)
            val mx = cx + dx * r * 0.32f
            val my = cy + dy * r * 0.32f
            quadraticTo(mx + px * w, my + py * w, cx + dx * r, cy + dy * r)
            quadraticTo(mx - px * w, my - py * w, cx, cy)
            close()
        }
    }
}

/**
 * Real progress as a 2dp bronze hairline under the field (motion.md §g), `scaleX` on `drift`.
 * The stream has no denominator, so the hairline steps by phase (started, coarse, refined, final)
 * and then completes and fades. Driven from a snapshot flow: no recomposition, draw only.
 */
@Composable
internal fun SearchHairline(controller: SearchController, modifier: Modifier = Modifier) {
    val color = LumaTheme.colors.accent
    val motion = LumaTheme.motion
    val progress = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(controller, motion) {
        snapshotFlow { if (controller.running) controller.phase?.ordinal ?: -1 else FINISHED }
            .distinctUntilChanged()
            .collect { step ->
                launch {
                    when (step) {
                        FINISHED -> {
                            if (alpha.value == 0f) return@launch
                            progress.animateTo(1f, motion.spatial(LumaSprings.drift))
                            alpha.animateTo(0f, motion.opacity(LumaSprings.focus))
                            progress.snapTo(0f)
                        }
                        else -> {
                            if (step == -1) progress.snapTo(0f)
                            alpha.animateTo(1f, motion.opacity(LumaSprings.focus))
                        }
                    }
                }
                if (step != FINISHED)
                    launch { progress.animateTo(target(step), motion.spatial(LumaSprings.drift)) }
            }
    }
    Spacer(
        modifier.fillMaxWidth().height(2.dp).drawBehind {
            val a = alpha.value
            if (a <= 0f) return@drawBehind
            drawRect(color, size = Size(size.width * progress.value, size.height), alpha = a)
        }
    )
}

private const val FINISHED = 99

private fun target(step: Int): Float =
    when (step) {
        -1 -> 0.18f
        SearchPhase.Coarse.ordinal -> 0.5f
        SearchPhase.Refined.ordinal -> 0.82f
        else -> 1f
    }
