package app.luma.feature.onboarding.welcome

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaEasing
import app.luma.designsystem.theme.LumaTheme
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/**
 * The salon wall of first-run.md §4.2: 8 empty frames in a 412 x 470dp reference area. All values
 * are in reference dp, relative to the wall's top-left, before RTL mirroring.
 */
object WallGeometry {
    const val WIDTH_DP = 412f
    const val HEIGHT_DP = 470f
    const val FRAME_COUNT = 8

    /** Below this scale the wall hides and only the panel shows (§4.2, §14). */
    const val MIN_SCALE = 0.5f

    /** Wider phones may grow the wall a little; tablets use the split layout instead. */
    const val MAX_SCALE = 1.25f

    /** Gap between the status bar and the wall's top edge. */
    const val TOP_DP = 24f

    /** Access step (§5.1): the wall compacts by this scale (pivot top-centre) and lift. */
    const val COMPACT_SCALE = 0.78f
    const val COMPACT_LIFT_DP = 28f

    // x, y, w, h per frame, in reading order (frame i becomes tile i).
    private val table =
        floatArrayOf(
            16f,
            24f,
            150f,
            196f,
            182f,
            0f,
            214f,
            144f,
            182f,
            160f,
            100f,
            100f,
            298f,
            160f,
            98f,
            132f,
            16f,
            236f,
            112f,
            84f,
            144f,
            276f,
            138f,
            176f,
            298f,
            308f,
            98f,
            98f,
            16f,
            336f,
            112f,
            116f,
        )

    fun x(i: Int): Float = table[i * 4]

    fun y(i: Int): Float = table[i * 4 + 1]

    fun width(i: Int): Float = table[i * 4 + 2]

    fun height(i: Int): Float = table[i * 4 + 3]

    /** Frame [i] in reference dp; [rtl] mirrors it on x. */
    fun frame(i: Int, rtl: Boolean = false): Rect {
        val left = if (rtl) WIDTH_DP - x(i) - width(i) else x(i)
        return Rect(left, y(i), left + width(i), y(i) + height(i))
    }

    /**
     * Uniform scale that fits the wall into [widthDp] x [availableHeightDp], or 0 when the result
     * is below [MIN_SCALE] (the wall hides).
     */
    fun scaleFor(widthDp: Float, availableHeightDp: Float): Float {
        val s = min(widthDp / WIDTH_DP, availableHeightDp / HEIGHT_DP).coerceAtMost(MAX_SCALE)
        return if (s < MIN_SCALE) 0f else s
    }
}

/**
 * Where the wall is on screen, for the hang overlay. Written by the welcome layout in placement and
 * by the wall's graphics layer, never read in composition, so it is plain fields, not snapshot
 * state. Read it from draw or from an event (for example when the hang starts).
 */
@Stable
class WallPlacement {
    /** Untransformed top-left of the wall in root coordinates, px. */
    var rootOffset: Offset = Offset.Zero
        internal set

    /** Layout scale against the 412 x 470dp reference (before compaction). 0 when hidden. */
    var scale: Float = 0f
        internal set

    /** 0 = full wall, 1 = compacted for the access step. */
    var compaction: Float = 0f
        internal set

    internal var widthPx = 0f
    internal var unitPx = 0f
    internal var rtl = false
    internal var layerScale = 1f
    internal var layerTranslationY = 0f
    internal var layerAlpha = 1f

    /** True when the wall is placed and drawn. */
    val isVisible: Boolean
        get() = unitPx > 0f && layerAlpha > 0f

    /** Frame [i] in root px, with the current compaction transform applied. */
    fun frameRectInRoot(i: Int): Rect {
        if (unitPx <= 0f) return Rect.Zero
        val left =
            if (rtl) WallGeometry.WIDTH_DP - WallGeometry.x(i) - WallGeometry.width(i)
            else WallGeometry.x(i)
        val top = WallGeometry.y(i)
        val pivotX = widthPx / 2f
        fun tx(v: Float) = rootOffset.x + pivotX + (v * unitPx - pivotX) * layerScale

        fun ty(v: Float) = rootOffset.y + v * unitPx * layerScale + layerTranslationY
        return Rect(
            tx(left),
            ty(top),
            tx(left + WallGeometry.width(i)),
            ty(top + WallGeometry.height(i)),
        )
    }

    internal fun hide() {
        unitPx = 0f
        scale = 0f
    }
}

/** Entrance: 520 ms per frame, 45 ms stagger (first-run.md §15). */
private const val FRAME_IN_MS = 520
private const val FRAME_STAGGER_MS = 45
private const val ENTRANCE_MS = FRAME_IN_MS + FRAME_STAGGER_MS * (WallGeometry.FRAME_COUNT - 1)
private const val SWEEP_MS = 2600
private const val SWEEP_DELAY_MS = 420

/**
 * The 8 empty frames, drawn in one Canvas sized to the wall (any aspect-correct size; the reference
 * dp scale follows the width). Decorative: no semantics. Entrance and the light sweep are draw-only
 * reads of two [Animatable]s, so the wall never recomposes while it animates.
 */
@Composable
fun WelcomeWall(modifier: Modifier = Modifier) {
    val colors = rememberEmptyFrameColors()
    val reduced = LumaTheme.motion.reduced
    val entrance = remember { Animatable(0f) }
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(reduced) {
        val ms = if (reduced) LumaDurations.FADE_REDUCED else ENTRANCE_MS
        entrance.animateTo(1f, tween(ms, easing = LinearEasing))
    }
    LaunchedEffect(colors.dark, reduced) {
        if (!colors.dark && !reduced && sweep.value < 1f) {
            sweep.animateTo(
                1f,
                tween(SWEEP_MS, delayMillis = SWEEP_DELAY_MS, easing = LinearEasing),
            )
        }
    }
    Spacer(
        modifier
            .clearAndSetSemantics {}
            .drawWithCache {
                val unit = size.width / WallGeometry.WIDTH_DP
                val dpUnit = unit / density
                val rtl = layoutDirection == LayoutDirection.Rtl
                val rects =
                    Array(WallGeometry.FRAME_COUNT) { i ->
                        val f = WallGeometry.frame(i, rtl)
                        Rect(f.left * unit, f.top * unit, f.right * unit, f.bottom * unit)
                    }
                val ink = FrameInk(1.dp.toPx())
                val lift = 8.dp.toPx() * dpUnit
                // Dark: a faint accent picture light above each frame (radial, 60dp tall).
                val poolRy = 30.dp.toPx() * dpUnit
                val pools =
                    if (colors.dark)
                        Array(WallGeometry.FRAME_COUNT) { i ->
                            val r = rects[i]
                            Brush.radialGradient(
                                0f to colors.light.copy(alpha = 0.13f),
                                0.55f to colors.light.copy(alpha = 0.06f),
                                1f to colors.light.copy(alpha = 0f),
                                center = Offset(r.center.x, r.top),
                                radius = r.width * 0.5f,
                            )
                        }
                    else null
                // Light: one diagonal band, clipped to the frames, crossing once.
                val band = 150.dp.toPx() * dpUnit
                val slope = 0.55f
                val bandSpan = band * (1f + slope * slope)
                val travel = size.width + slope * size.height + bandSpan
                val sweepBrush =
                    Brush.linearGradient(
                        0f to colors.sweep.copy(alpha = 0f),
                        0.5f to colors.sweep.copy(alpha = 0.75f),
                        1f to colors.sweep.copy(alpha = 0f),
                        start = Offset.Zero,
                        end = Offset(band, band * slope),
                    )
                val framesPath =
                    if (colors.dark) null
                    else
                        Path().apply {
                            val r = 3.dp.toPx() * dpUnit
                            for (rect in rects) addRoundRect(RoundRect(rect, CornerRadius(r, r)))
                        }
                onDrawBehind {
                    val elapsed = entrance.value * ENTRANCE_MS
                    if (pools != null) {
                        for (i in rects.indices) {
                            val p = frameProgress(i, elapsed, entrance.value, reduced)
                            if (p <= 0f) continue
                            val r = rects[i]
                            val rx = r.width * 0.5f
                            scale(1f, poolRy / rx, Offset(r.center.x, r.top)) {
                                drawCircle(pools[i], rx, Offset(r.center.x, r.top), alpha = p)
                            }
                        }
                    }
                    for (i in rects.indices) {
                        val p = frameProgress(i, elapsed, entrance.value, reduced)
                        if (p <= 0f) continue
                        val dy = if (reduced) 0f else lift * (1f - p)
                        translate(0f, dy) { drawEmptyFrame(rects[i], colors, p, ink, dpUnit) }
                    }
                    val s = sweep.value
                    if (framesPath != null && s > 0f && s < 1f) {
                        val a = sin(PI.toFloat() * s)
                        val dx = -bandSpan + travel * s
                        clipPath(framesPath) {
                            scale(if (rtl) -1f else 1f, 1f, center) {
                                translate(dx, 0f) {
                                    drawRect(sweepBrush, Offset(-dx, 0f), size, alpha = a)
                                }
                            }
                        }
                    }
                }
            }
    )
}

/** Eased 0..1 entrance of frame [i]. Reduced motion: all frames together, no stagger. */
private fun frameProgress(i: Int, elapsedMs: Float, raw: Float, reduced: Boolean): Float {
    if (reduced) return raw
    val t = ((elapsedMs - i * FRAME_STAGGER_MS) / FRAME_IN_MS).coerceIn(0f, 1f)
    return LumaEasing.Decelerate.transform(t)
}
