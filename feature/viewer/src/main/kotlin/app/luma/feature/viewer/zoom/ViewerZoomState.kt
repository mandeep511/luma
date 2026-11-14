package app.luma.feature.viewer.zoom

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.DecayAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.MutableRect
import app.luma.designsystem.theme.LumaSprings
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * One page's zoom: scale about the fit box centre plus translation, all in px. Gestures write the
 * float states directly (no allocation, no coroutine per event); release animations run on the
 * owner's scope and are cancelled by the next touch (catch mid-flight, motion.md §3.3).
 *
 * Read [scale], [offsetX], [offsetY] only inside graphicsLayer / draw lambdas.
 */
@Stable
class ViewerZoomState(private val reducedMotion: Boolean = false) : ViewerZoomReadout {
    private var scaleState by mutableFloatStateOf(1f)
    private var offsetXState by mutableFloatStateOf(0f)
    private var offsetYState by mutableFloatStateOf(0f)
    private var settledState by mutableStateOf(true)

    /** True when zoomed beyond fit; flips rarely (composition may read it). */
    var isZoomed: Boolean by mutableStateOf(false)
        private set

    override val scale: Float
        get() = scaleState

    val offsetX: Float
        get() = offsetXState

    val offsetY: Float
        get() = offsetYState

    override val isSettled: Boolean
        get() = settledState

    // Geometry, written by layout (not snapshot state: read only by gestures and draw helpers).
    private var viewW = 0f
    private var viewH = 0f
    private var fitCx = 0f
    private var fitCy = 0f
    private var fitW = 0f
    private var fitH = 0f
    var maxScale: Float = 4f
        private set

    private val pair = FloatArray(2)
    private var animation: Job? = null

    /** Called from layout when the viewport or fit rect changes. */
    fun setGeometry(
        viewportW: Float,
        viewportH: Float,
        fitLeft: Float,
        fitTop: Float,
        fitWidth: Float,
        fitHeight: Float,
        imageWidthPx: Int,
    ) {
        if (viewW == viewportW && viewH == viewportH && fitW == fitWidth && fitH == fitHeight)
            return
        viewW = viewportW
        viewH = viewportH
        fitW = fitWidth
        fitH = fitHeight
        fitCx = fitLeft + fitWidth / 2f
        fitCy = fitTop + fitHeight / 2f
        maxScale = ZoomMath.maxScale(imageWidthPx, fitWidth)
        // Keep the transform valid for the new geometry (rotation, insets change).
        clampNow()
    }

    override fun visibleRegion(out: MutableRect) {
        ZoomMath.visibleSpan(viewW, fitCx, fitW, scaleState, offsetXState, pair)
        out.left = pair[0]
        out.right = pair[1]
        ZoomMath.visibleSpan(viewH, fitCy, fitH, scaleState, offsetYState, pair)
        out.top = pair[0]
        out.bottom = pair[1]
    }

    /**
     * A screen point in normalized photo coordinates, through the same fit + zoom transform the
     * draw uses. False when the point is outside the photo. Writes `[x, y]` into [out].
     */
    fun imagePoint(x: Float, y: Float, out: FloatArray): Boolean {
        if (fitW <= 0f || fitH <= 0f || scaleState <= 0f) return false
        val nx = (x - fitCx - offsetXState) / (fitW * scaleState) + 0.5f
        val ny = (y - fitCy - offsetYState) / (fitH * scaleState) + 0.5f
        out[0] = nx
        out[1] = ny
        return nx in 0f..1f && ny in 0f..1f
    }

    /** Stops any running settle; the transform stays where it is. */
    fun stop() {
        animation?.cancel()
        animation = null
    }

    fun beginGesture() {
        stop()
        settledState = false
        rawX = offsetXState
        rawY = offsetYState
    }

    private var rawX = 0f
    private var rawY = 0f

    /**
     * One pinch/pan frame. [zoom] is the multiplicative change, [panX]/[panY] the centroid
     * movement, [cx]/[cy] the centroid. Rubber-bands past limits.
     */
    fun onGesture(cx: Float, cy: Float, panX: Float, panY: Float, zoom: Float) {
        val from = scaleState
        val raw = from * zoom
        val to =
            ZoomMath.rubberScale(raw.coerceAtLeast(0.01f), maxScale).let {
                // Keep rubber progress continuous: never jump below the previous value from a tiny
                // zoom change when already rubber-banded.
                if (abs(zoom - 1f) < 0.0005f) from else it
            }
        // Raw (finger) offsets accumulate without resistance; the shown offset is their viscous
        // image, so pushing past an edge and coming back is continuous.
        rawX =
            ZoomMath.offsetForZoomAbout(cx, fitCx, offsetXState, from, to) +
                (rawX - offsetXState) +
                panX
        rawY =
            ZoomMath.offsetForZoomAbout(cy, fitCy, offsetYState, from, to) +
                (rawY - offsetYState) +
                panY
        ZoomMath.offsetBounds(viewW, fitCx, fitW, to, pair)
        val ox = ZoomMath.rubber(rawX, pair[0], pair[1], VISCOUS_PX)
        ZoomMath.offsetBounds(viewH, fitCy, fitH, to, pair)
        val oy = ZoomMath.rubber(rawY, pair[0], pair[1], VISCOUS_PX)
        scaleState = to
        offsetXState = ox
        offsetYState = oy
        updateZoomed()
    }

    /** Horizontal room left to pan in the direction of [dx] (paging hand-off at the edge). */
    fun canPanX(dx: Float): Boolean {
        if (scaleState <= ZoomMath.MIN_SCALE + 0.001f) return false
        ZoomMath.offsetBounds(viewW, fitCx, fitW, scaleState, pair)
        return !ZoomMath.atEdge(offsetXState, pair[0], pair[1], dx)
    }

    /**
     * Release. Out-of-range scale springs back about the centroid; otherwise the pan carries
     * [vx]/[vy] (px/s) on the platform spline decay and is caught by the edges.
     */
    fun endGesture(
        scope: CoroutineScope,
        cx: Float,
        cy: Float,
        vx: Float,
        vy: Float,
        decay: DecayAnimationSpec<Float>,
    ) {
        stop()
        val s = scaleState
        animation = scope.launch {
            if (s < ZoomMath.MIN_SCALE || s > maxScale) {
                val target = s.coerceIn(ZoomMath.MIN_SCALE, maxScale)
                animateTo(target, cx, cy, carry())
            } else {
                coroutineScope {
                    launch { flingAxis(true, vx, decay) }
                    launch { flingAxis(false, vy, decay) }
                }
            }
            settledState = true
            updateZoomed()
        }
    }

    /** Double tap at ([x], [y]): detail zoom about the tapped point, or back to fit. */
    fun doubleTap(scope: CoroutineScope, x: Float, y: Float) {
        stop()
        settledState = false
        val target = ZoomMath.doubleTapTarget(scaleState, fitW, fitH, viewW, viewH, maxScale)
        animation = scope.launch {
            animateTo(target, x, y, glide())
            settledState = true
            updateZoomed()
        }
    }

    /** Accessible Fit control, page change and close: back to fit. */
    fun reset(scope: CoroutineScope?, animated: Boolean) {
        stop()
        if (!animated || scope == null) {
            scaleState = 1f
            offsetXState = 0f
            offsetYState = 0f
            settledState = true
            updateZoomed()
            return
        }
        settledState = false
        animation = scope.launch {
            animateTo(1f, fitCx, fitCy, glide())
            settledState = true
            updateZoomed()
        }
    }

    /** Accessible zoom step (custom action): ×2 about the viewport centre. */
    fun zoomStep(scope: CoroutineScope, factor: Float) {
        stop()
        settledState = false
        val target = (scaleState * factor).coerceIn(ZoomMath.MIN_SCALE, maxScale)
        animation = scope.launch {
            animateTo(target, viewW / 2f, viewH / 2f, glide())
            settledState = true
            updateZoomed()
        }
    }

    private suspend fun animateTo(target: Float, ax: Float, ay: Float, spec: AnimationSpec<Float>) {
        val s0 = scaleState
        val ox0 = offsetXState
        val oy0 = offsetYState
        // Target offset: keep the anchor's content point under it, then clamp to valid bounds.
        var tx = ZoomMath.offsetForZoomAbout(ax, fitCx, ox0, s0, target)
        var ty = ZoomMath.offsetForZoomAbout(ay, fitCy, oy0, s0, target)
        ZoomMath.offsetBounds(viewW, fitCx, fitW, target, pair)
        tx = tx.coerceIn(pair[0], pair[1])
        ZoomMath.offsetBounds(viewH, fitCy, fitH, target, pair)
        ty = ty.coerceIn(pair[0], pair[1])
        animate(0f, 1f, animationSpec = spec) { t, _ ->
            scaleState = s0 + (target - s0) * t
            offsetXState = ox0 + (tx - ox0) * t
            offsetYState = oy0 + (ty - oy0) * t
        }
        scaleState = target
        offsetXState = tx
        offsetYState = ty
    }

    private suspend fun flingAxis(
        horizontal: Boolean,
        velocity: Float,
        decay: DecayAnimationSpec<Float>,
    ) {
        if (horizontal) {
            ZoomMath.offsetBounds(viewW, fitCx, fitW, scaleState, pair)
        } else {
            ZoomMath.offsetBounds(viewH, fitCy, fitH, scaleState, pair)
        }
        val lo = pair[0]
        val hi = pair[1]
        val start = if (horizontal) offsetXState else offsetYState
        if (start < lo || start > hi) {
            springAxis(horizontal, start, start.coerceIn(lo, hi), velocity)
            return
        }
        if (abs(velocity) < 50f || lo == hi) return
        var hitEdge = Float.NaN
        var edgeVelocity = 0f
        AnimationState(start, velocity).animateDecay(decay) {
            if (value < lo || value > hi) {
                hitEdge = value.coerceIn(lo, hi)
                edgeVelocity = this.velocity
                write(horizontal, hitEdge)
                cancelAnimation()
            } else {
                write(horizontal, value)
            }
        }
        if (!hitEdge.isNaN()) springAxis(horizontal, hitEdge, hitEdge, edgeVelocity)
    }

    private suspend fun springAxis(horizontal: Boolean, from: Float, to: Float, velocity: Float) {
        // A tiny viscous overshoot from momentum, landing on the edge without a wobble.
        animate(from, to, initialVelocity = velocity * 0.15f, animationSpec = carry()) { v, _ ->
            write(horizontal, v)
        }
    }

    private fun write(horizontal: Boolean, value: Float) {
        if (horizontal) offsetXState = value else offsetYState = value
    }

    private fun clampNow() {
        if (fitW <= 0f) return
        val s = scaleState.coerceIn(ZoomMath.MIN_SCALE, maxScale)
        ZoomMath.offsetBounds(viewW, fitCx, fitW, s, pair)
        val ox = offsetXState.coerceIn(pair[0], pair[1])
        ZoomMath.offsetBounds(viewH, fitCy, fitH, s, pair)
        val oy = offsetYState.coerceIn(pair[0], pair[1])
        scaleState = s
        offsetXState = ox
        offsetYState = oy
        updateZoomed()
    }

    private fun updateZoomed() {
        val zoomed = scaleState > ZoomMath.MIN_SCALE + 0.01f
        if (zoomed != isZoomed) isZoomed = zoomed
    }

    private fun <T> glide(): AnimationSpec<T> =
        if (reducedMotion) tween(0) else spring(Spring.DampingRatioNoBouncy, GLIDE)

    private fun <T> carry(): AnimationSpec<T> =
        if (reducedMotion) tween(0) else spring(Spring.DampingRatioNoBouncy, CARRY)

    private companion object {
        const val GLIDE = LumaSprings.GLIDE
        const val CARRY = LumaSprings.CARRY
        /** Overscroll L = 64dp at 2.625x; refined per density by the caller if needed. */
        const val VISCOUS_PX = 168f
    }
}
