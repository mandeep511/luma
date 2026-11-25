package app.luma.designsystem.foundation

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.luma.designsystem.theme.LocalLumaColors
import app.luma.designsystem.theme.LocalLumaMotion
import app.luma.designsystem.theme.LocalLumaStateAlphas
import kotlin.math.max
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Luma's replacement for ripple: a quiet warm wash on press, a lighter wash on pointer hover, and a
 * 2dp accent ring on keyboard/switch focus (board 06: pressed reads as a slightly deeper sand,
 * focus as a bronze outline).
 *
 * Performance: one [Modifier.Node] per clickable. Animations run in the node's coroutine scope and
 * are read only in draw, so press, hover and focus never recompose. The outline is rebuilt only
 * when size or layout direction changes. Nothing is allocated per frame.
 *
 * Craft details:
 * - A quick tap still shows the full 90ms press-in before fading (no invisible taps).
 * - Re-pressing during the fade retargets from the current value (interruptible).
 * - Press supersedes hover; the two never stack into a muddy double wash.
 *
 * @param shape outline of the wash and focus ring. Match the component's shape.
 * @param pressScale the lens press (motion.md 8f): the pressed content also scales to
 *   [app.luma.designsystem.theme.LumaMotionScales.press] (0.975) about its centre on the same 90ms
 *   press curve. Drawn with a canvas scale inside this node's draw, so it never relayouts,
 *   recomposes or allocates; 1 under reduced motion. Use it for tiles and cards, not for rows,
 *   chips or text buttons.
 */
@Stable
class LumaIndication(
    private val shape: Shape = RectangleShape,
    private val showFocusRing: Boolean = true,
    private val pressScale: Boolean = false,
) : IndicationNodeFactory {

    override fun create(interactionSource: InteractionSource): DelegatableNode =
        LumaIndicationNode(interactionSource, shape, showFocusRing, pressScale)

    override fun equals(other: Any?): Boolean =
        other is LumaIndication &&
            other.shape == shape &&
            other.showFocusRing == showFocusRing &&
            other.pressScale == pressScale

    override fun hashCode(): Int =
        (31 * shape.hashCode() + showFocusRing.hashCode()) * 31 + pressScale.hashCode()

    companion object {
        val Default = LumaIndication()
        val Pill = LumaIndication(RoundedCornerShape(percent = 50))
        /** Same fully rounded shape as [Pill]; one instance, two names for readability. */
        val Circle = Pill

        /** Wash, ring and the 0.975 lens press scale, for cards and tiles shaped like [shape]. */
        fun pressScaling(shape: Shape): LumaIndication = LumaIndication(shape, pressScale = true)
    }
}

private class LumaIndicationNode(
    private val interactionSource: InteractionSource,
    private val shape: Shape,
    private val showFocusRing: Boolean,
    private val pressScale: Boolean,
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {

    private val press = Animatable(0f)
    private val hover = Animatable(0f)
    private val focus = Animatable(0f)
    private var pressInJob: Job? = null
    private var releaseJob: Job? = null

    private var cachedSize = Size.Unspecified
    private var cachedDirection = LayoutDirection.Ltr
    private var cachedRingWidth = -1f
    private var fillOutline: Outline? = null
    private var ringOutline: Outline? = null
    private var ringStroke: Stroke? = null

    override fun onAttach() {
        coroutineScope.launch {
            var presses = 0
            var hovers = 0
            var focuses = 0
            interactionSource.interactions.collect { interaction: Interaction ->
                when (interaction) {
                    is PressInteraction.Press,
                    is DragInteraction.Start -> {
                        presses++
                        pressIn()
                    }
                    is PressInteraction.Release,
                    is DragInteraction.Stop -> {
                        presses = max(0, presses - 1)
                        if (presses == 0) pressOut()
                    }
                    is PressInteraction.Cancel,
                    is DragInteraction.Cancel -> {
                        presses = max(0, presses - 1)
                        if (presses == 0) cancelPress()
                    }
                    is HoverInteraction.Enter -> {
                        hovers++
                        launch { hover.animateTo(1f, currentValueOf(LocalLumaMotion).pressIn) }
                    }
                    is HoverInteraction.Exit -> {
                        hovers = max(0, hovers - 1)
                        if (hovers == 0)
                            launch { hover.animateTo(0f, currentValueOf(LocalLumaMotion).pressOut) }
                    }
                    is FocusInteraction.Focus -> {
                        focuses++
                        launch { focus.animateTo(1f, currentValueOf(LocalLumaMotion).pressIn) }
                    }
                    is FocusInteraction.Unfocus -> {
                        focuses = max(0, focuses - 1)
                        if (focuses == 0)
                            launch { focus.animateTo(0f, currentValueOf(LocalLumaMotion).pressOut) }
                    }
                }
            }
        }
    }

    private fun pressIn() {
        releaseJob?.cancel()
        releaseJob = null
        val spec = currentValueOf(LocalLumaMotion).pressIn
        pressInJob = coroutineScope.launch { press.animateTo(1f, spec) }
    }

    private fun pressOut() {
        val inJob = pressInJob
        val spec = currentValueOf(LocalLumaMotion).pressOut
        releaseJob = coroutineScope.launch {
            // Let the press-in land so even a 30ms tap is visible, then fade.
            inJob?.join()
            press.animateTo(0f, spec)
        }
    }

    private fun cancelPress() {
        // A scroll/gesture took ownership. Do not finish a fake successful tap first.
        pressInJob?.cancel()
        pressInJob = null
        releaseJob?.cancel()
        val spec = currentValueOf(LocalLumaMotion).pressOut
        releaseJob = coroutineScope.launch { press.animateTo(0f, spec) }
    }

    override fun ContentDrawScope.draw() {
        val p = press.value
        val pressed = if (pressScale && p > 0f) currentValueOf(LocalLumaMotion).scales.press else 1f
        if (pressed < 1f) {
            val s = 1f - (1f - pressed) * p
            // The wash and ring scale with the content, so the pressed object reads as one piece.
            scale(s, pivot = center) { this@draw.drawIndicated(p) }
        } else {
            drawIndicated(p)
        }
    }

    private fun ContentDrawScope.drawIndicated(p: Float) {
        drawContent()
        val h = hover.value
        val f = if (showFocusRing) focus.value else 0f
        if (p == 0f && h == 0f && f == 0f) return

        val ringWidth = 2.dp.toPx()
        if (
            size != cachedSize || layoutDirection != cachedDirection || ringWidth != cachedRingWidth
        ) {
            cachedSize = size
            cachedDirection = layoutDirection
            cachedRingWidth = ringWidth
            fillOutline = shape.createOutline(size, layoutDirection, this)
            ringOutline =
                shape.createOutline(
                    Size(max(0f, size.width - ringWidth), max(0f, size.height - ringWidth)),
                    layoutDirection,
                    this,
                )
            ringStroke = Stroke(width = ringWidth)
        }

        val colors = currentValueOf(LocalLumaColors)
        val alphas = currentValueOf(LocalLumaStateAlphas)
        val wash = max(p * alphas.pressed, h * alphas.hovered)
        if (wash > 0f) drawOutline(fillOutline!!, colors.stateOverlay, alpha = wash)
        if (f > 0f) {
            val inset = ringWidth / 2f
            translate(inset, inset) {
                drawOutline(ringOutline!!, colors.focusRing, alpha = f, style = ringStroke!!)
            }
        }
    }
}
