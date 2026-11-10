package app.luma.designsystem.component

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.luma.designsystem.foundation.LumaGlintState
import app.luma.designsystem.foundation.lensAnimateTo
import app.luma.designsystem.theme.LumaSprings
import app.luma.designsystem.theme.LumaTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlinx.coroutines.flow.collectLatest

/**
 * The sparkle that thinks without a spinner (motion.md 8g): while [thinking], its four petals dim
 * in sequence like aperture blades (1200ms period, 150ms phase per petal, opacity 1 to 0.35 to 1).
 * It runs only while work the user is waiting on runs; background work never uses it. Reduced
 * motion: a static sparkle (pair it with the determinate [LumaAiHairline]).
 *
 * [glint] adds the brand's one "magic" moment: when an AI result lands, call [LumaGlintState.play]
 * and one band of light crosses the glyph, masked to its shape, once.
 * [app.luma.designsystem.foundation.LumaGlintPolicy] keeps it rare: never looping, never twice
 * within a few seconds anywhere in the app, never under reduced motion.
 *
 * One Spacer: petal paths and the glint brush are cached per size in `drawWithCache`; the phase and
 * the glint progress are read in draw only, so nothing recomposes while it thinks.
 */
@Composable
fun LumaAiThinkingSparkle(
    thinking: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 20.dp,
    glint: LumaGlintState? = null,
    contentDescription: String? = null,
) {
    val colors = LumaTheme.colors
    val accent = colors.accent
    val light = colors.surface
    val reduced = LumaTheme.motion.reduced
    val phase: State<Float>? =
        if (thinking && !reduced) {
            rememberInfiniteTransition(label = "thinking")
                .animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec =
                        infiniteRepeatable(
                            tween(THINKING_PERIOD_MILLIS, easing = LinearEasing),
                            RepeatMode.Restart,
                        ),
                    label = "petals",
                )
        } else null
    Spacer(
        modifier
            .size(size)
            .then(
                if (contentDescription != null)
                    Modifier.semantics { this.contentDescription = contentDescription }
                else Modifier
            )
            .graphicsLayer {
                // Offscreen only while the glint runs, so SrcAtop masks the band to the glyph.
                val g = glint?.progress ?: -1f
                compositingStrategy =
                    if (g >= 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto
            }
            .drawWithCache {
                val unit = this.size.minDimension / 24f
                val petals = sparklePetals(unit)
                val small = sparkleSmallStar(unit)
                val band = this.size.width * 0.45f
                val glintBrush =
                    Brush.linearGradient(
                        0f to light.copy(alpha = 0f),
                        0.5f to light.copy(alpha = 0.85f),
                        1f to light.copy(alpha = 0f),
                        start = Offset.Zero,
                        end = Offset(band, band),
                    )
                val bandSize = Size(band, band)
                onDrawBehind {
                    val t = phase?.value
                    for (i in 0 until 4) {
                        val a = if (t == null) 1f else lumaPetalAlpha(t, i)
                        drawPath(petals[i], accent, alpha = a)
                    }
                    drawPath(small, accent)
                    val g = glint?.progress ?: -1f
                    if (g >= 0f) {
                        // One diagonal band from top-start to bottom-end, masked to the glyph.
                        val travel = this.size.width + band * 2f
                        val x = -band * 2f + travel * g
                        translate(x, x) {
                            drawRect(glintBrush, size = bandSize, blendMode = BlendMode.SrcAtop)
                        }
                    }
                }
            }
    )
}

/** Petal opacity at loop phase [t] (0..1): 1 to 0.35 to 1, each petal 150ms behind the last. */
internal fun lumaPetalAlpha(t: Float, petal: Int): Float {
    val shifted = t - petal * (PETAL_OFFSET_MILLIS.toFloat() / THINKING_PERIOD_MILLIS)
    val local = shifted - floor(shifted)
    // Cosine dip: full at the ends of the period, 0.35 in the middle.
    val dip = 0.5f - 0.5f * cos(local * 2f * PI.toFloat())
    return 1f - 0.65f * dip
}

private const val THINKING_PERIOD_MILLIS = 1200
private const val PETAL_OFFSET_MILLIS = 150

/**
 * The large star of the Luma sparkle (centre 10.5,13, radius 7.5 on the 24 grid) split into four
 * petals, each bounded by the halves of the two concave sides that meet at its tip. Built once per
 * size inside `drawWithCache`.
 */
private fun sparklePetals(unit: Float): Array<Path> {
    val cx = 10.5f * unit
    val cy = 13f * unit
    val r = 7.5f * unit
    val k = r * 0.16f
    // Where each concave side crosses the diagonal (the quad's midpoint), and the half controls.
    val m = 0.25f * r + 0.5f * k
    val hc = (r + k) / 2f
    return Array(4) { i ->
        val path = Path()
        // Petal 0 points up; each next petal is rotated 90 degrees: (x, y) -> (-y, x).
        fun rx(x: Float, y: Float): Float =
            when (i) {
                0 -> x
                1 -> -y
                2 -> -x
                else -> y
            }
        fun ry(x: Float, y: Float): Float =
            when (i) {
                0 -> y
                1 -> x
                2 -> -y
                else -> -x
            }
        path.moveTo(cx, cy)
        path.lineTo(cx + rx(-m, -m), cy + ry(-m, -m))
        path.quadraticTo(
            cx + rx(-k / 2f, -hc),
            cy + ry(-k / 2f, -hc),
            cx + rx(0f, -r),
            cy + ry(0f, -r),
        )
        path.quadraticTo(
            cx + rx(k / 2f, -hc),
            cy + ry(k / 2f, -hc),
            cx + rx(m, -m),
            cy + ry(m, -m),
        )
        path.close()
        path
    }
}

/** The small star (centre 18.5,5.5, radius 3), steady while the petals think. */
private fun sparkleSmallStar(unit: Float): Path {
    val cx = 18.5f * unit
    val cy = 5.5f * unit
    val r = 3f * unit
    val k = r * 0.16f
    val path = Path()
    path.moveTo(cx, cy - r)
    path.quadraticTo(cx + k, cy - k, cx + r, cy)
    path.quadraticTo(cx + k, cy + k, cx, cy + r)
    path.quadraticTo(cx - k, cy + k, cx - r, cy)
    path.quadraticTo(cx - k, cy - k, cx, cy - r)
    path.close()
    return path
}

/**
 * The AI progress hairline (motion.md 8g): a 2dp bronze line under the search field, `scaleX` from
 * its start edge. Each new [progress] value (quantise it upstream to the visible step, at most 4
 * Hz) is eased toward on [LumaSprings.drift], so it never steps. Read in the graphics layer only: a
 * tick never recomposes. When [complete] turns true it fills, then fades on drift.
 */
@Composable
fun LumaAiHairline(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    complete: Boolean = false,
    height: Dp = 2.dp,
) {
    val motion = LumaTheme.motion
    val color = LumaTheme.colors.accent
    val currentProgress by rememberUpdatedState(progress)
    val fill = remember { Animatable(currentProgress().coerceIn(0f, 1f)) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(fill, motion) {
        snapshotFlow { currentProgress().coerceIn(0f, 1f) }
            .collectLatest { fill.lensAnimateTo(it, LumaSprings.drift, motion) }
    }
    LaunchedEffect(complete, motion) {
        if (complete) {
            fill.lensAnimateTo(1f, LumaSprings.drift, motion)
            fade.animateTo(0f, motion.opacity(LumaSprings.drift))
        } else {
            fade.snapTo(1f)
        }
    }
    Spacer(
        modifier
            .fillMaxWidth()
            .height(height)
            .graphicsLayer {
                scaleX = fill.value
                alpha = fade.value
                transformOrigin = HairlineOrigin
            }
            .drawBehind { drawRect(color) }
    )
}

private val HairlineOrigin = TransformOrigin(0f, 0.5f)
