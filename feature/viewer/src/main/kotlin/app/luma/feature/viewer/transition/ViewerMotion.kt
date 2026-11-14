package app.luma.feature.viewer.transition

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import app.luma.designsystem.theme.LumaSprings
import app.luma.feature.viewer.zoom.ViewerZoomState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Where the photo comes from and goes back to: the grid tile's bounds by media id. */
interface ViewerReturnTarget {
    /** Tile bounds in root (window) coordinates, or null when it isn't laid out. */
    fun boundsOf(mediaId: Long): Rect?

    /**
     * True when [mediaId]'s tile is already at the return's resting position (its top on the reveal
     * line). The close then flies; otherwise it fades and the grid is scrolled underneath. A target
     * without this notion answers false (the safe, scroll-first path).
     */
    fun isAtRest(mediaId: Long): Boolean = false

    /** Instantly scrolls the grid (hidden under the viewer) so the tile is on screen. */
    fun ensureVisible(mediaId: Long)

    /** The tile draws as a hole while its photo is in flight; null shows every tile. */
    fun setHidden(mediaId: Long?)
}

enum class ViewerPhase {
    /** Growing from the tile (or fading in). */
    Opening,
    Open,
    /** Flying home to the tile (or losing focus in place), then [ViewerMotion.onClosed]. */
    Closing,
}

/**
 * All screen-level motion of the viewer in one place: the open/close progress `p` (motion.md §8a),
 * drag-to-dismiss, predictive back and chrome visibility. Every per-frame value is a float state
 * read only in graphicsLayer lambdas via [applyPhoto] / [canvasAlpha] / [chromeAlpha]; composition
 * reads only [phase] and [chromeShown], which change at transitions.
 */
@Stable
class ViewerMotion(
    val density: Float,
    private val reducedMotion: Boolean,
    private val scope: CoroutineScope,
) {
    var phase: ViewerPhase by mutableStateOf(ViewerPhase.Opening)
        private set

    /** User intent for chrome (tap toggles). */
    var chromeShown: Boolean by mutableStateOf(true)
        private set

    private var progress by mutableFloatStateOf(0f)
    private var chromeValue by mutableFloatStateOf(0f)

    // Drag to dismiss (px), pivot = grab point.
    private var dragX by mutableFloatStateOf(0f)
    private var dragY by mutableFloatStateOf(0f)
    private var pivotX = 0f
    private var pivotY = 0f
    var dragging: Boolean by mutableStateOf(false)
        private set

    // Predictive back.
    private var backProgress by mutableFloatStateOf(0f)
    private var backFromLeft = true

    /** Lose-focus fallback when there is no tile to return to. */
    private var losingFocus = false

    private val tile = PhotoSnapshot()
    private val held = PhotoSnapshot()
    private val frozen = PhotoSnapshot()
    private val out = PhotoSnapshot()
    private val clips = SnapshotClips()
    private var hasTile = false
    private var job: Job? = null
    private var chromeJob: Job? = null
    private var armed = false

    var onClosed: () -> Unit = {}
    var onArmedChanged: (Boolean) -> Unit = {}

    /**
     * Called once, at the start of the close and before the canvas begins to fade, so the host can
     * put the grid under the viewer into its final position while it is still covered. Every close
     * path (back, predictive back commit, drag-to-dismiss, Escape) runs through [close].
     */
    var onClosing: (moveGrid: Boolean) -> Unit = {}

    /**
     * Start the open from [tileBounds] (root px), or fade in when null / reduced motion.
     *
     * With a tile, the geometry waits for a picture that can fill the fit rect ([ready], the
     * current page's "the first framed image landed" — the screen nail or better), for at most
     * [OPEN_HOLD_MS]. Until then progress stays at 0, so the photo sits exactly where the tile was
     * and its pixels are the tile's own: the handoff never shows an upscaled thumbnail, and a cold
     * photo costs a short hold instead of a soft full screen. The timeout means the open never
     * waits on a decode that may fail or be slow.
     */
    fun open(
        tileBounds: Rect?,
        tileCornerPx: Float,
        fit: Rect,
        ready: (() -> Boolean)? = null,
    ) {
        hasTile = tileBounds != null && !reducedMotion
        if (hasTile) tile.setTile(fit, tileBounds!!, tileCornerPx)
        phase = ViewerPhase.Opening
        job?.cancel()
        job = scope.launch {
            if (hasTile && ready != null) {
                withTimeoutOrNull(OPEN_HOLD_MS) { snapshotFlow(ready).first { it } }
            }
            animate(progress, 1f, animationSpec = if (hasTile) glide() else fade()) { v, _ ->
                progress = v
            }
            phase = ViewerPhase.Open
            hasTile = false
        }
        setChrome(true)
    }

    /** Opened without any animation (process restore, tests). */
    fun snapOpen() {
        job?.cancel()
        progress = 1f
        chromeValue = 1f
        phase = ViewerPhase.Open
        hasTile = false
    }

    // --- chrome -------------------------------------------------------------------------------

    fun toggleChrome() = setChrome(!chromeShown)

    fun setChrome(shown: Boolean) {
        chromeShown = shown
        chromeJob?.cancel()
        chromeJob = scope.launch {
            animate(
                chromeValue,
                if (shown) 1f else 0f,
                animationSpec = if (reducedMotion) fade() else lockOrFocus(shown),
            ) { v, _ ->
                chromeValue = v
            }
        }
    }

    /**
     * Chrome alpha: the user's toggle × open progress (chrome arrives at p ≥ 0.55) × dismiss drag ×
     * predictive back. [detailsP] is the details progress (`1 − 2.2p`, viewer-details.md §3).
     */
    fun chromeAlpha(detailsP: Float): Float {
        val open = ((progress - 0.55f) / 0.45f).coerceIn(0f, 1f)
        val drag = 1f - (dragY / (CHROME_DRAG_DP * density)).coerceIn(0f, 1f)
        val details = (1f - 2.2f * detailsP).coerceIn(0f, 1f)
        val back = 1f - backProgress
        return chromeValue * open * drag * details * back
    }

    /** Viewer canvas opacity: follows `p`, then the dismiss drag and predictive back (→ 65%). */
    fun canvasAlpha(): Float {
        val drag = DismissMath.canvasAlpha(dragY.coerceAtLeast(0f), density)
        val back = 1f - 0.35f * backProgress
        val p = if (losingFocus) progress else progress.coerceIn(0f, 1f)
        return (p * drag * back).coerceIn(0f, 1f)
    }

    // --- drag to dismiss -----------------------------------------------------------------------

    fun beginDrag(x: Float, y: Float) {
        job?.cancel()
        if (phase != ViewerPhase.Open) {
            // Caught mid-flight: the photo stays where it is and the drag continues from there.
            phase = ViewerPhase.Open
            progress = 1f
            hasTile = false
        }
        pivotX = x
        pivotY = y
        dragging = true
        armed = false
    }

    fun dragBy(dx: Float, dy: Float) {
        dragX += dx
        val raw = dragY + dy
        // Upward movement meets the viscous edge (L = 48dp).
        dragY = raw
    }

    /** Displayed vertical drag (viscous when upward). */
    private fun shownDragY(): Float =
        if (dragY >= 0f) dragY
        else app.luma.feature.viewer.zoom.ZoomMath.viscous(dragY, DismissMath.UP_EDGE_DP * density)

    fun reportVelocity(vy: Float) {
        val nowArmed = DismissMath.isArmed(dragY, vy, density)
        if (nowArmed != armed) {
            armed = nowArmed
            onArmedChanged(nowArmed)
        }
    }

    /**
     * Release: close from the current snapshot (with the finger's velocity projected onto the path
     * home), or return to fit on `carry`.
     */
    fun endDrag(vx: Float, vy: Float, fit: Rect, zoom: ViewerZoomState?, target: () -> Rect?) {
        dragging = false
        if (DismissMath.shouldDismiss(dragY, vy, density)) {
            val home = target()
            close(
                fit = fit,
                viewportW = viewW,
                viewportH = viewH,
                zoom = zoom,
                target = home,
                vx = vx,
                vy = vy,
                moveGrid = home == null,
            )
        } else {
            job?.cancel()
            val x0 = dragX
            val y0 = dragY
            job = scope.launch {
                animate(1f, 0f, initialVelocity = 0f, animationSpec = carry()) { t, _ ->
                    dragX = x0 * t
                    dragY = y0 * t
                }
                dragX = 0f
                dragY = 0f
            }
        }
    }

    // --- predictive back ----------------------------------------------------------------------

    fun backProgress(p: Float, fromLeft: Boolean) {
        backProgress = p
        backFromLeft = fromLeft
    }

    fun backCancelled() {
        val from = backProgress
        scope.launch {
            animate(from, 0f, animationSpec = if (reducedMotion) fade() else carry()) { v, _ ->
                backProgress = v
            }
        }
    }

    // --- close --------------------------------------------------------------------------------

    private var viewW = 0f
    private var viewH = 0f

    fun setViewport(w: Float, h: Float) {
        viewW = w
        viewH = h
    }

    /**
     * Fly home from wherever the photo is (held, zoomed, dragged or mid back-gesture) to [target]
     * (root px). With no target: lose focus in place (0.92 and fade, `lock`).
     */
    fun close(
        fit: Rect,
        viewportW: Float = viewW,
        viewportH: Float = viewH,
        zoom: ViewerZoomState?,
        target: Rect?,
        vx: Float = 0f,
        vy: Float = 0f,
        tileCornerPx: Float = 4f * density,
        /** The viewer is fading and the host must position the grid underneath the close. */
        moveGrid: Boolean = false,
    ) {
        if (phase == ViewerPhase.Closing) return
        onClosing(moveGrid)
        job?.cancel()
        setChrome(false)
        writeHeld(fit, viewportW, viewportH, zoom)
        frozen.set(held)
        dragX = 0f
        dragY = 0f
        backProgress = 0f
        zoom?.reset(null, animated = false)
        phase = ViewerPhase.Closing
        hasTile = target != null && !reducedMotion
        losingFocus = !hasTile
        if (hasTile) tile.setTile(fit, target!!, tileCornerPx)
        val start = progress.coerceIn(0f, 1f)
        val velocity =
            if (hasTile)
                DismissMath.progressVelocity(
                    vx,
                    vy,
                    target!!.center.x - frozen.centreX(fit),
                    target.center.y - frozen.centreY(fit),
                )
            else 0f
        job = scope.launch {
            animate(
                start,
                0f,
                initialVelocity = velocity,
                animationSpec =
                    when {
                        reducedMotion -> fade()
                        hasTile -> glide()
                        else -> lockSpring()
                    },
            ) { v, _ ->
                progress = v
            }
            progress = 0f
            onClosed()
        }
    }

    // --- per-frame output ---------------------------------------------------------------------

    /**
     * Applies the current page's photo snapshot to its fit box layer. Called inside graphicsLayer
     * so every read is draw-phase only. [zoom] is the page's zoom (null for video).
     */
    fun applyPhoto(
        scope: GraphicsLayerScope,
        fit: Rect,
        zoom: ViewerZoomState?,
        lift: Float = 1f,
    ) {
        val p = progress
        when {
            phase == ViewerPhase.Closing -> {
                if (hasTile) out.lerp(tile, frozen, p) else lose(p)
            }
            phase == ViewerPhase.Opening && hasTile -> {
                writeHeld(fit, viewW, viewH, zoom)
                out.lerp(tile, held, p)
            }
            else -> writeHeld(fit, viewW, viewH, zoom).also { out.set(held) }
        }

        scope.transformOrigin = TransformOrigin(0f, 0f)
        scope.scaleX = out.scale * lift
        scope.scaleY = out.scale * lift
        scope.translationX = out.tx - out.scale * (lift - 1f) * fit.width / 2f
        scope.translationY = out.ty - out.scale * (lift - 1f) * fit.height / 2f
        val flying = phase != ViewerPhase.Open || dragging || dragY != 0f || backProgress > 0f
        if (flying || (zoom != null && zoom.scale > 1.001f)) {
            scope.shape = clips.next(out)
            scope.clip = true
        } else {
            scope.shape = RectangleShape
            scope.clip = false
        }
        if (phase == ViewerPhase.Opening && !hasTile) {
            // Fade in at fit (reduced motion or no tile): opacity only.
            scope.alpha = p
        } else if (phase == ViewerPhase.Closing && !hasTile) {
            scope.alpha = p
        } else {
            scope.alpha = 1f
        }
    }

    private fun lose(p: Float) {
        // 1 → 0.92 about the photo centre while fading (alpha set by caller).
        out.set(frozen)
        val s = 0.92f + 0.08f * p
        val cx = (frozen.clipL + frozen.clipR) / 2f
        val cy = (frozen.clipT + frozen.clipB) / 2f
        out.scale = frozen.scale * s
        out.tx = frozen.tx + cx * frozen.scale * (1f - s)
        out.ty = frozen.ty + cy * frozen.scale * (1f - s)
    }

    private fun writeHeld(fit: Rect, vw: Float, vh: Float, zoom: ViewerZoomState?) {
        var dScale = DismissMath.dragScale(dragY.coerceAtLeast(0f), density)
        var px = pivotX
        var py = pivotY
        var dx = dragX
        var dy = shownDragY()
        val b = backProgress
        if (b > 0f) {
            // Predictive back: scale 1 → 0.9 toward the opposite edge, shift 8dp toward the
            // gesture edge (motion.md §8a).
            dScale *= if (reducedMotion) 1f else 1f - 0.1f * b
            px = if (backFromLeft) vw else 0f
            py = vh / 2f
            dx += if (reducedMotion) 0f else (if (backFromLeft) 1f else -1f) * 8f * density * b
            dy += 0f
        }
        held.setHeld(
            fit,
            vw,
            vh,
            zoom?.scale ?: 1f,
            zoom?.offsetX ?: 0f,
            zoom?.offsetY ?: 0f,
            dScale,
            px,
            py,
            dx,
            dy,
        )
    }

    private fun <T> glide(): AnimationSpec<T> = spring(Spring.DampingRatioNoBouncy, GLIDE)

    private fun <T> carry(): AnimationSpec<T> = spring(Spring.DampingRatioNoBouncy, CARRY)

    private fun <T> lockSpring(): AnimationSpec<T> = spring(Spring.DampingRatioNoBouncy, LOCK)

    private fun <T> lockOrFocus(showing: Boolean): AnimationSpec<T> =
        spring(Spring.DampingRatioNoBouncy, if (showing) FOCUS else LOCK)

    private fun <T> fade(): AnimationSpec<T> = tween(FADE_REDUCED_MS)

    companion object {
        // The lens roles (motion.md section 4.1), critically damped.
        const val GLIDE = LumaSprings.GLIDE
        const val CARRY = LumaSprings.CARRY
        const val FOCUS = LumaSprings.FOCUS
        const val LOCK = LumaSprings.LOCK
        const val FADE_REDUCED_MS = 120
        const val CHROME_DRAG_DP = 96f

        /**
         * How long the open may hold at the tile waiting for a picture that can fill the fit rect
         * (see [open]). Bounded so a slow or failed decode never delays the open.
         */
        const val OPEN_HOLD_MS = 180L
    }
}
