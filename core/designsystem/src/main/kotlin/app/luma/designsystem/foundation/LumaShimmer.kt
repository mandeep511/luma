package app.luma.designsystem.foundation

import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import app.luma.designsystem.theme.LocalLumaColors
import app.luma.designsystem.theme.LumaDurations
import kotlinx.coroutines.flow.collectLatest

/**
 * One shared clock drives every skeleton on screen. A 50k-item grid showing 40 placeholders runs
 * one frame loop, not 40 animators.
 *
 * The loop runs only while at least one skeleton is attached ([subscribers] > 0), and never when
 * reduced motion is on. [progress] is read only in the draw phase, so ticking invalidates draw for
 * the visible skeletons and never recomposes.
 */
@Stable
class LumaShimmerClock internal constructor(val enabled: Boolean) {
    internal var subscribers by mutableIntStateOf(0)
    internal var progressState by mutableFloatStateOf(0f)

    /** 0..1 sweep position. Read from draw only. */
    val progress: Float
        get() = progressState
}

val LocalLumaShimmer = staticCompositionLocalOf { LumaShimmerClock(enabled = false) }

/** Shared [TextMeasurer] for draw-phase text (media badges, rail labels). Provided by LumaTheme. */
val LocalLumaTextMeasurer = staticCompositionLocalOf<TextMeasurer?> { null }

@Composable
internal fun rememberLumaShimmerClock(enabled: Boolean): LumaShimmerClock {
    val clock = remember(enabled) { LumaShimmerClock(enabled) }
    if (enabled) {
        LaunchedEffect(clock) {
            snapshotFlow { clock.subscribers > 0 }
                .collectLatest { active ->
                    if (!active) return@collectLatest
                    var start = -1L
                    while (true) {
                        withInfiniteAnimationFrameMillis { now ->
                            if (start < 0) start = now
                            clock.progressState =
                                ((now - start) % LumaDurations.SHIMMER_PERIOD) /
                                    LumaDurations.SHIMMER_PERIOD.toFloat()
                        }
                    }
                }
        }
    }
    return clock
}

/**
 * Placeholder fill with a soft travelling highlight, synchronised across the window so a grid of
 * skeletons reads as one sweep of light rather than many blinking tiles. Static (no highlight)
 * under reduced motion.
 */
fun Modifier.lumaSkeleton(shape: Shape = RectangleShape): Modifier =
    this then SkeletonElement(shape)

private data class SkeletonElement(val shape: Shape) : ModifierNodeElement<SkeletonNode>() {
    override fun create() = SkeletonNode(shape)

    override fun update(node: SkeletonNode) {
        if (node.shape != shape) {
            node.shape = shape
            node.invalidateShape()
        }
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "lumaSkeleton"
        properties["shape"] = shape
    }
}

private class SkeletonNode(var shape: Shape) :
    Modifier.Node(),
    DrawModifierNode,
    LayoutAwareModifierNode,
    CompositionLocalConsumerModifierNode,
    ObserverModifierNode {

    private var clock: LumaShimmerClock? = null
    private var xInRoot = 0f
    private var rootWidth = 0f
    private var cachedSize = Size.Unspecified
    private var cachedDirection = LayoutDirection.Ltr
    private var outline: Outline? = null
    private val clip = Path()
    private var brush: Brush? = null
    private var bandWidth = 0f
    private var cachedHighlight = Color.Unspecified

    // Subscribe outside draw (a state write in draw re-triggers observers). observeReads re-runs
    // this when the theme swaps the clock.
    override fun onAttach() {
        subscribe()
    }

    override fun onObservedReadsChanged() {
        subscribe()
    }

    private fun subscribe() {
        observeReads {
            val current = currentValueOf(LocalLumaShimmer)
            if (current !== clock) {
                clock?.let { if (it.enabled) it.subscribers-- }
                if (current.enabled) current.subscribers++
                clock = current
                invalidateDraw()
            }
        }
    }

    override fun onDetach() {
        clock?.let { if (it.enabled) it.subscribers-- }
        clock = null
    }

    fun invalidateShape() {
        cachedSize = Size.Unspecified
        invalidateDraw()
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        xInRoot = coordinates.positionInRoot().x
        rootWidth = coordinates.findRootCoordinates().size.width.toFloat()
    }

    override fun ContentDrawScope.draw() {
        val colors = currentValueOf(LocalLumaColors)
        if (
            size != cachedSize ||
                layoutDirection != cachedDirection ||
                colors.skeletonHighlight != cachedHighlight
        ) {
            cachedSize = size
            cachedHighlight = colors.skeletonHighlight
            cachedDirection = layoutDirection
            val o = shape.createOutline(size, layoutDirection, this)
            outline = o
            clip.reset()
            clip.addOutline(o)
            bandWidth = maxOf(size.width * 0.9f, 160f)
            brush =
                Brush.horizontalGradient(
                    0f to Color.Transparent,
                    0.5f to colors.skeletonHighlight,
                    1f to Color.Transparent,
                    startX = 0f,
                    endX = bandWidth,
                )
        }
        drawOutline(outline!!, colors.skeletonBase)
        val c = clock
        if (c != null && c.enabled) {
            val travel = rootWidth + bandWidth * 2f
            val x = c.progress * travel - bandWidth - xInRoot
            if (x < size.width && x + bandWidth > 0f) {
                clipPath(clip) {
                    translate(left = x) {
                        drawRect(
                            brush!!,
                            topLeft = Offset.Zero,
                            size = Size(bandWidth, size.height),
                        )
                    }
                }
            }
        }
        drawContent()
    }
}
