package app.luma.designsystem.foundation

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import app.luma.designsystem.theme.LocalLumaMotion
import app.luma.designsystem.theme.LumaLens
import app.luma.designsystem.theme.LumaMotion
import app.luma.designsystem.theme.LumaPredictiveBackTokens
import app.luma.designsystem.theme.LumaSprings
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Lens motion helpers for features (docs/design/motion.md). Everything here animates in layout or
// draw only: graphicsLayer properties, or a node's own placement layer. Nothing recomposes per
// frame, nothing allocates per frame, and nothing blocks input.

// Velocity-carrying springs (motion.md 3.2, 3.3)

/**
 * Animates to [target] on a lens spring, carrying [initialVelocity] (by default the value's current
 * velocity, so a retarget mid-flight keeps its momentum and never restarts). Under reduced motion
 * the value snaps: no travel, no settle.
 *
 * Interruptible by rule: a pointer down on the moving object should call [Animatable.stop] (the
 * value stays put with zero velocity) and the gesture continues from there.
 */
suspend fun <T, V : AnimationVector> Animatable<T, V>.lensAnimateTo(
    target: T,
    spec: SpringSpec<T>,
    motion: LumaMotion,
    initialVelocity: T = velocity,
) {
    if (motion.reduced) {
        snapTo(target)
        return
    }
    animateTo(target, spec, initialVelocity)
}

/**
 * Release hand-off for a position spring: [velocityPerSecond] from the drag (px/s, or progress/s)
 * goes straight into [LumaSprings.carry]. Use [LumaLens.commits] / [LumaLens.nearestStop] on the
 * projected position to pick [target] first.
 */
suspend fun Animatable<Float, AnimationVector1D>.carryTo(
    target: Float,
    velocityPerSecond: Float,
    motion: LumaMotion,
) {
    if (motion.reduced) {
        snapTo(target)
        return
    }
    animateTo(target, LumaSprings.carry, velocityPerSecond)
}

/** Placement and fade specs for `Modifier.animateItem` in lazy lists and grids. */
object LumaLensDefaults {
    private val placement: SpringSpec<IntOffset> =
        spring(Spring.DampingRatioNoBouncy, LumaSprings.GLIDE, IntOffset.VisibilityThreshold)

    /** FLIP reflow of lazy items on [LumaSprings.glide]; reduced motion: neighbours jump. */
    fun itemPlacement(motion: LumaMotion): FiniteAnimationSpec<IntOffset> =
        if (motion.reduced) snap() else placement

    /** Items entering a lazy list: opacity on [LumaSprings.focus] (120ms fade when reduced). */
    fun itemFadeIn(motion: LumaMotion): FiniteAnimationSpec<Float> = motion.arrive

    /** Items leaving a lazy list: opacity on [LumaSprings.lock]. */
    fun itemFadeOut(motion: LumaMotion): FiniteAnimationSpec<Float> = motion.loseFocus
}

// Focus arrival and develop (principle 5)

/** Where an arrival starts (motion.md 4.3). Every scale is 1 under reduced motion. */
enum class LumaArrival {
    /** A screen, search content or a generated image: 1.015 to 1 with opacity. */
    Breath,
    /** A search result or AI result: 0.985 to 1 with opacity. */
    Result,
    /** An item restored by Undo: 0.92 to 1 with opacity. */
    Restore,
    /** Develop: opacity only ([LumaMotion.develop], kept under reduced motion). */
    Develop,
}

/**
 * Focus arrival: the content comes into focus (opacity plus a small scale settle, no travel) when
 * it first attaches, and loses focus in place (opacity to 0, scale to 0.92) when [visible] turns
 * false. Use it for arriving screens and results ([LumaArrival.Breath], [LumaArrival.Result]),
 * items restored by Undo ([LumaArrival.Restore]) and items being trashed (`visible = false`).
 *
 * One modifier node: the progress lives in the node and is read only in its placement layer, so the
 * animation invalidates that layer alone. On lazy-item reuse it snaps (arrivals never replay during
 * scroll). [delayMillis] staggers arrivals (for example [LumaLens.rippleDelayMillis]).
 *
 * @param quickExit lose focus on [LumaSprings.lock] (a dropped result) instead of
 *   [LumaSprings.focus] (a trashed item).
 */
fun Modifier.lumaArrival(
    visible: Boolean = true,
    arrival: LumaArrival = LumaArrival.Breath,
    delayMillis: Int = 0,
    quickExit: Boolean = false,
): Modifier =
    this then FocusElement(visible, arrival, delayMillis, quickExit, animateOnAttach = true)

/**
 * Develop (motion.md 1.3 and 8h): the sharp layer fades in over the soft one when [developed] turns
 * true on an attached node (120ms, [LumaMotion.develop]). A node that attaches already developed
 * shows at once (warm tiles swap instantly), and lazy reuse snaps. Put it on the sharp image's
 * layer, drawn over the micro preview; nothing waits for it.
 */
fun Modifier.lumaDevelop(developed: Boolean): Modifier =
    this then FocusElement(developed, LumaArrival.Develop, 0, false, animateOnAttach = false)

/**
 * Externally driven focus: alpha = progress, scale = lerp([fromScale], 1, progress), read in the
 * graphics layer only. Use when one progress drives several things (the open transition's chrome, a
 * rack-focus tab switch).
 */
fun Modifier.lumaFocus(progress: () -> Float, fromScale: Float = 1.015f): Modifier = graphicsLayer {
    val p = progress()
    alpha = p.coerceIn(0f, 1f)
    val s = LumaLens.lerp(fromScale, 1f, p)
    scaleX = s
    scaleY = s
}

private data class FocusElement(
    val visible: Boolean,
    val arrival: LumaArrival,
    val delayMillis: Int,
    val quickExit: Boolean,
    val animateOnAttach: Boolean,
) : ModifierNodeElement<FocusNode>() {
    override fun create() = FocusNode(visible, arrival, delayMillis, quickExit, animateOnAttach)

    override fun update(node: FocusNode) = node.update(visible, arrival, delayMillis, quickExit)

    override fun InspectorInfo.inspectableProperties() {
        name = if (animateOnAttach) "lumaArrival" else "lumaDevelop"
        properties["visible"] = visible
        properties["arrival"] = arrival
    }
}

private class FocusNode(
    private var visible: Boolean,
    private var arrival: LumaArrival,
    private var delayMillis: Int,
    private var quickExit: Boolean,
    private val animateOnAttach: Boolean,
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {

    override val shouldAutoInvalidate: Boolean
        get() = false

    /** 0 = out of focus, 1 = in focus. Read only in [layerBlock]. */
    private var progress by mutableFloatStateOf(if (visible && !animateOnAttach) 1f else 0f)
    /** True while the last transition is an exit (scale toward exitTo instead of arrival). */
    private var exiting = false
    private var job: Job? = null

    private val layerBlock: GraphicsLayerScope.() -> Unit = {
        val p = progress
        alpha = p.coerceIn(0f, 1f)
        if (arrival != LumaArrival.Develop) {
            val scales = currentValueOf(LocalLumaMotion).scales
            val from =
                if (exiting) scales.exitTo
                else
                    when (arrival) {
                        LumaArrival.Breath -> scales.arrivalFrom
                        LumaArrival.Result -> scales.resultArrivalFrom
                        LumaArrival.Restore -> scales.exitTo
                        LumaArrival.Develop -> 1f
                    }
            val s = LumaLens.lerp(from, 1f, p)
            scaleX = s
            scaleY = s
        }
    }

    override fun onAttach() {
        if (animateOnAttach && visible) start(toVisible = true, delay = delayMillis)
    }

    override fun onReset() {
        job?.cancel()
        exiting = false
        progress = if (visible) 1f else 0f
    }

    fun update(visible: Boolean, arrival: LumaArrival, delayMillis: Int, quickExit: Boolean) {
        this.arrival = arrival
        this.delayMillis = delayMillis
        this.quickExit = quickExit
        if (visible == this.visible) return
        this.visible = visible
        start(toVisible = visible, delay = if (visible) delayMillis else 0)
    }

    private fun start(toVisible: Boolean, delay: Int) {
        job?.cancel()
        val motion = currentValueOf(LocalLumaMotion)
        val spec =
            when {
                arrival == LumaArrival.Develop -> motion.develop
                toVisible -> motion.arrive
                quickExit -> motion.loseFocus
                else -> motion.arrive
            }
        exiting = !toVisible
        val target = if (toVisible) 1f else 0f
        job = coroutineScope.launch {
            if (delay > 0) delay(delay.toLong())
            animate(progress, target, 0f, spec) { v, _ -> progress = v }
        }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0, layerBlock = layerBlock)
        }
    }
}

// FLIP reflow (delete, undo, rerank; motion.md 8f and 8g)

/**
 * FLIP reflow for a custom grid or a non-lazy layout: one frame clock drives every moved item's
 * translation from its old place to its new one on a critically damped spring, staggered in reading
 * order, with no coroutine or `Animatable` per item.
 *
 * 1. After the layout change (one read, one layout), call [clear], then [set] for each moved item:
 *    its slot (a small int the caller owns, for example the visible index), the delta from the new
 *    position back to the old one, and its reading order among the moved items.
 * 2. Apply [Modifier.lumaFlip] with the same slot on each item.
 * 3. `play()` from a coroutine. Delete waits [LumaLens.REFLOW_DELAY_MILLIS] for the trashed tiles
 *    to start losing focus; rerank waits [LumaLens.RERANK_DELAY_MILLIS] on [LumaSprings.drift].
 *
 * Lazy lists and grids should use `Modifier.animateItem(placementSpec =
 * LumaLensDefaults.itemPlacement(motion))` instead. Reduced motion: neighbours jump.
 */
@Stable
class LumaFlipState(val capacity: Int = 128) {
    private val dx = FloatArray(capacity)
    private val dy = FloatArray(capacity)
    private val delayMs = IntArray(capacity)
    /** Milliseconds since the reflow started; [Float.MAX_VALUE] at rest. Read in layers only. */
    private var elapsed by mutableFloatStateOf(Float.MAX_VALUE)
    private var stiffness = LumaSprings.GLIDE
    private var maxDelay = 0

    /** Removes every delta (all items at rest at their new places). */
    fun clear() {
        dx.fill(0f)
        dy.fill(0f)
        delayMs.fill(0)
        maxDelay = 0
        elapsed = Float.MAX_VALUE
    }

    /**
     * Item in [slot] moved; ([deltaX], [deltaY]) is old position minus new position (px). It holds
     * at its old place until its stagger ([LumaLens.flipStaggerMillis] of [readingOrder]) elapses.
     */
    fun set(slot: Int, deltaX: Float, deltaY: Float, readingOrder: Int) {
        if (slot !in 0 until capacity) return
        dx[slot] = deltaX
        dy[slot] = deltaY
        val d = LumaLens.flipStaggerMillis(readingOrder)
        delayMs[slot] = d
        if (d > maxDelay) maxDelay = d
        // Hold everything at the old positions until play() starts the clock.
        elapsed = 0f
    }

    /** Current translation of [slot] (px). Allocation-free; call from a graphics layer block. */
    fun translationX(slot: Int): Float =
        if (slot !in 0 until capacity) 0f else dx[slot] * remaining(slot)

    fun translationY(slot: Int): Float =
        if (slot !in 0 until capacity) 0f else dy[slot] * remaining(slot)

    private fun remaining(slot: Int): Float {
        val t = elapsed
        if (t == Float.MAX_VALUE) return 0f
        return LumaLens.criticalRemaining((t - delayMs[slot]) / 1000f, stiffness)
    }

    /**
     * Runs the reflow to rest on one frame clock. [startDelayMillis] holds every item at its old
     * place first. Cancelling leaves items at rest at their new places.
     */
    suspend fun play(
        motion: LumaMotion,
        startDelayMillis: Int = LumaLens.REFLOW_DELAY_MILLIS,
        stiffness: Float = LumaSprings.GLIDE,
    ) {
        if (motion.reduced) {
            elapsed = Float.MAX_VALUE
            return
        }
        this.stiffness = stiffness
        try {
            elapsed = 0f
            val total =
                startDelayMillis + maxDelay + LumaLens.criticalRestSeconds(stiffness) * 1000f
            val start = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val ms = (now - start) / 1_000_000f - startDelayMillis
                if (ms + startDelayMillis >= total) break
                elapsed = if (ms < 0f) 0f else ms
            }
        } finally {
            elapsed = Float.MAX_VALUE
        }
    }
}

/** Applies [state]'s FLIP translation for [slot] in the graphics layer (draw phase only). */
fun Modifier.lumaFlip(state: LumaFlipState, slot: Int): Modifier = graphicsLayer {
    translationX = state.translationX(slot)
    translationY = state.translationY(slot)
}

// Sheets (motion.md 8d)

/** Sheet release decisions and scrim mapping. Pure; heights are visible heights in px. */
object LumaSheetPhysics {
    /**
     * Where a released sheet goes: 0 to dismiss when the projected visible height falls under half
     * of [halfStop], otherwise the nearest of [stops]. [velocityPerSecond] is positive when the
     * sheet is opening (finger moving up).
     */
    fun releaseTarget(
        visibleHeight: Float,
        velocityPerSecond: Float,
        halfStop: Float,
        stops: FloatArray,
    ): Float {
        val projected = LumaLens.project(visibleHeight, velocityPerSecond)
        if (projected < halfStop / 2f) return 0f
        return LumaLens.nearestStop(visibleHeight, velocityPerSecond, stops)
    }

    /**
     * Scrim follows the visible height, never its own animation, so drag and settle can never
     * disagree: `clamp(h / halfStop)`.
     */
    fun scrimFraction(visibleHeight: Float, halfStop: Float): Float =
        if (halfStop <= 0f) 1f else (visibleHeight / halfStop).coerceIn(0f, 1f)

    /** Drag past the full stop meets the viscous edge ([LumaLens.VISCOUS_SHEET_DP], in px here). */
    fun overdrag(rawPastFull: Float, limitPx: Float): Float = LumaLens.viscous(rawPastFull, limitPx)
}

// Predictive back (motion.md 8a, 8d)

/** Which predictive-back preview a surface uses. */
enum class LumaBackSurface {
    /** Scale 1 to 0.95 about the bottom centre, 16dp down, scrim × (1 - 0.4p). */
    Sheet,
    /** Scale × (1 - 0.06p) about the centre, opacity × (1 - 0.2p). */
    Dialog,
    /** Photo scales 1 to 0.9 toward the edge opposite the gesture and shifts 8dp toward it. */
    Viewer,
}

/**
 * Maps system back progress (already eased by the platform, 0..1) to transforms. Pure functions for
 * tests plus one graphics-layer applier. Reduced motion: no scale or travel, opacity 1 to 0.8.
 */
object LumaPredictiveBackMapping {
    fun surfaceScale(
        surface: LumaBackSurface,
        progress: Float,
        tokens: LumaPredictiveBackTokens,
    ): Float {
        val p = progress.coerceIn(0f, 1f)
        val atFull =
            when (surface) {
                LumaBackSurface.Sheet -> tokens.sheetScale
                LumaBackSurface.Dialog -> tokens.dialogScale
                LumaBackSurface.Viewer -> tokens.viewerScale
            }
        return 1f - p * (1f - atFull)
    }

    /** Opacity multiplier of the surface itself. */
    fun surfaceAlpha(
        surface: LumaBackSurface,
        progress: Float,
        tokens: LumaPredictiveBackTokens,
        reduced: Boolean,
    ): Float {
        val p = progress.coerceIn(0f, 1f)
        if (reduced) return 1f - p * (1f - tokens.reducedAlpha)
        return if (surface == LumaBackSurface.Dialog) 1f - p * (1f - tokens.dialogAlpha) else 1f
    }

    /** Scrim alpha multiplier behind a sheet or dialog. */
    fun scrim(progress: Float, tokens: LumaPredictiveBackTokens): Float =
        1f - progress.coerceIn(0f, 1f) * (1f - tokens.scrimAlpha)

    /** Viewer canvas (black surround) opacity, so the grid shows through. */
    fun viewerCanvas(progress: Float, tokens: LumaPredictiveBackTokens): Float =
        1f - progress.coerceIn(0f, 1f) * (1f - tokens.viewerCanvasAlpha)

    /**
     * Applies the preview for [surface] inside a graphics layer and returns the alpha multiplier
     * for the caller to combine with its own enter or exit alpha. [fromLeftEdge] is the gesture's
     * swipe edge (viewer only).
     */
    fun GraphicsLayerScope.applyBack(
        surface: LumaBackSurface,
        progress: Float,
        motion: LumaMotion,
        fromLeftEdge: Boolean = true,
    ): Float {
        val tokens = motion.predictiveBack
        if (progress <= 0f) return 1f
        if (motion.reduced) return surfaceAlpha(surface, progress, tokens, reduced = true)
        val s = surfaceScale(surface, progress, tokens)
        scaleX = s
        scaleY = s
        val p = progress.coerceIn(0f, 1f)
        when (surface) {
            LumaBackSurface.Sheet -> {
                transformOrigin = TransformOrigin(0.5f, 1f)
                translationY = tokens.sheetTranslation.toPx() * p
            }
            LumaBackSurface.Dialog -> transformOrigin = TransformOrigin.Center
            LumaBackSurface.Viewer -> {
                // Scale toward the edge opposite the gesture; shift toward the gesture edge.
                transformOrigin = TransformOrigin(if (fromLeftEdge) 1f else 0f, 0.5f)
                val shift = tokens.viewerShift.toPx() * p
                translationX = if (fromLeftEdge) -shift else shift
            }
        }
        return surfaceAlpha(surface, progress, tokens, reduced = false)
    }
}

/**
 * Applies a predictive-back preview in the graphics layer. [progress] is read in the layer only
 * (pass the state's getter), so a gesture never recomposes or relayouts.
 */
fun Modifier.lumaPredictiveBack(
    progress: () -> Float,
    surface: LumaBackSurface,
    motion: LumaMotion,
    fromLeftEdge: () -> Boolean = { true },
): Modifier = graphicsLayer {
    with(LumaPredictiveBackMapping) {
        alpha = applyBack(surface, progress(), motion, fromLeftEdge())
    }
}

// The glint (motion.md 8g): the brand's one "magic" moment, rare by rule.

/**
 * The rule that keeps the glint rare: across the whole app, at most one glint per
 * [MIN_INTERVAL_MILLIS], never under reduced motion, never as a loop. A second AI result landing
 * soon after the first gets no glint. Main thread only.
 */
object LumaGlintPolicy {
    /** No two glints anywhere in the app closer than this. */
    const val MIN_INTERVAL_MILLIS = 6_000L

    private var last = Long.MIN_VALUE / 2

    /** Claims the next glint at [nowMillis]; false if one played too recently. */
    fun tryAcquire(nowMillis: Long): Boolean {
        if (nowMillis - last < MIN_INTERVAL_MILLIS) return false
        last = nowMillis
        return true
    }

    /** Tests only. */
    internal fun reset() {
        last = Long.MIN_VALUE / 2
    }
}

/**
 * One glint pass for one sparkle. [progress] runs 0 to 1 on [LumaSprings.drift] while the band of
 * light crosses the glyph, and is -1 at rest; it is read in draw only.
 */
@Stable
class LumaGlintState internal constructor() {
    var progress by mutableFloatStateOf(-1f)
        private set

    /**
     * Plays the glint once, if [LumaGlintPolicy] allows it (an AI result just landed). Returns
     * whether it played. Never plays under reduced motion.
     */
    suspend fun play(motion: LumaMotion, nowMillis: Long = SystemClock.uptimeMillis()): Boolean {
        if (motion.reduced || progress >= 0f) return false
        if (!LumaGlintPolicy.tryAcquire(nowMillis)) return false
        try {
            progress = 0f
            animate(0f, 1f, 0f, LumaSprings.drift) { v, _ -> progress = v }
        } finally {
            progress = -1f
        }
        return true
    }
}

@Composable fun rememberLumaGlintState(): LumaGlintState = remember { LumaGlintState() }
