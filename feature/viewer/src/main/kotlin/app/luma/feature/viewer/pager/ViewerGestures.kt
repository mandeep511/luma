package app.luma.feature.viewer.pager

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import kotlin.math.abs

/**
 * What a page's gestures drive. Implemented by the viewer screen; every callback runs on the main
 * thread inside the pointer loop and writes only state (float writes for motion, and at most the
 * one anchor write that adopts a page the pager is still landing).
 */
interface ViewerPageGestureHandler {
    /** Finger down: catch any running zoom, dismiss, details or open/close motion. */
    fun onDown()

    /** True while zoomed beyond fit (pan instead of dismiss/details/paging). */
    fun isZoomed(): Boolean

    /** True when a zoomed pan in direction [dx] can still move (else paging takes over). */
    fun canPanX(dx: Float): Boolean

    fun canDismiss(): Boolean

    fun canOpenDetails(): Boolean

    /**
     * True while the pager is still landing a page turn (its own drag, fling or snap). A downward
     * drag that this page cannot take must still be kept away from the pager: it starts its drag
     * on touch-down once a scroll is in progress, so any sideways drift under a vertical finger
     * would page instead of dismissing.
     */
    fun isPagerSettling(): Boolean

    fun onTransformStart()

    fun onTransform(centroid: Offset, pan: Offset, zoom: Float)

    fun onTransformEnd(centroid: Offset, velocity: Offset)

    fun onDismissStart(at: Offset)

    fun onDismissDrag(delta: Offset, velocity: Float)

    fun onDismissEnd(velocity: Offset)

    fun onDetailsDragStart()

    fun onDetailsDrag(dy: Float)

    fun onDetailsDragEnd(vy: Float)
}

private enum class Mode {
    Undecided,
    Transform,
    Pan,
    Dismiss,
    Details,

    /** A vertical drag the viewer cannot take: consumed so the pager cannot page under it. */
    Absorb,
    Ignore,
}

/**
 * Gesture arbitration for one page (docs/research/viewer-editor.md "Gesture arbitration"):
 * - two fingers: pinch about the centroid (consumed, so the pager never pages mid-pinch);
 * - one finger while zoomed: pan; paging only starts with a fresh swipe from the edge;
 * - one finger at fit: vertical down = drag to dismiss, vertical up = details, horizontal = left to
 *   the pager (not consumed). Taps and double taps are a separate detector so their timing never
 *   delays a drag.
 *
 * A downward drag beats the pager whenever the page can take it, and is kept away from the pager
 * even when it cannot (a page turn still landing): the pager starts its drag on touch-down while
 * scrolling, so without that it would steal the gesture with the slightest sideways drift.
 */
fun Modifier.viewerPageGestures(handler: ViewerPageGestureHandler): Modifier =
    pointerInput(handler) {
        val slop = viewConfiguration.touchSlop
        val tracker = VelocityTracker()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            handler.onDown()
            tracker.resetTracking()
            tracker.addPosition(down.uptimeMillis, down.position)
            var mode = Mode.Undecided
            var totalX = 0f
            var totalY = 0f
            var lastCentroid = down.position
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                val changes = event.changes
                var pressed = 0
                for (i in changes.indices) if (changes[i].pressed) pressed++
                if (pressed == 0) break
                val primary = changes[0]
                tracker.addPosition(primary.uptimeMillis, primary.position)
                if (mode == Mode.Ignore) continue
                if (mode == Mode.Undecided) {
                    if (pressed >= 2) {
                        mode = Mode.Transform
                        handler.onTransformStart()
                    } else {
                        val d = primary.positionChange()
                        totalX += d.x
                        totalY += d.y
                        if (handler.isZoomed()) {
                            if (abs(totalX) > slop || abs(totalY) > slop) {
                                mode =
                                    if (abs(totalX) > abs(totalY) && !handler.canPanX(totalX))
                                        Mode.Ignore
                                    else Mode.Pan
                                if (mode == Mode.Pan) handler.onTransformStart()
                            }
                        } else if (abs(totalY) > slop && abs(totalY) > abs(totalX)) {
                            mode =
                                when {
                                    totalY > 0f && handler.canDismiss() -> Mode.Dismiss
                                    totalY < 0f && handler.canOpenDetails() -> Mode.Details
                                    totalY > 0f && handler.isPagerSettling() -> Mode.Absorb
                                    else -> Mode.Ignore
                                }
                            when (mode) {
                                Mode.Dismiss -> handler.onDismissStart(down.position)
                                Mode.Details -> handler.onDetailsDragStart()
                                else -> Unit
                            }
                        } else if (abs(totalX) > slop) {
                            mode = Mode.Ignore
                        }
                    }
                }
                when (mode) {
                    Mode.Transform,
                    Mode.Pan -> {
                        if (mode == Mode.Pan && pressed >= 2) mode = Mode.Transform
                        val centroid = event.calculateCentroid(useCurrent = true)
                        if (centroid != Offset.Unspecified) lastCentroid = centroid
                        handler.onTransform(
                            lastCentroid,
                            event.calculatePan(),
                            event.calculateZoom(),
                        )
                        for (i in changes.indices) changes[i].consume()
                    }
                    Mode.Dismiss -> {
                        val v = tracker.calculateVelocity()
                        handler.onDismissDrag(primary.positionChange(), v.y)
                        for (i in changes.indices) changes[i].consume()
                    }
                    Mode.Details -> {
                        handler.onDetailsDrag(primary.positionChange().y)
                        for (i in changes.indices) changes[i].consume()
                    }
                    Mode.Absorb -> for (i in changes.indices) changes[i].consume()
                    else -> Unit
                }
            }
            val v = tracker.calculateVelocity()
            when (mode) {
                Mode.Transform,
                Mode.Pan -> handler.onTransformEnd(lastCentroid, Offset(v.x, v.y))
                Mode.Dismiss -> handler.onDismissEnd(Offset(v.x, v.y))
                Mode.Details -> handler.onDetailsDragEnd(v.y)
                else -> Unit
            }
        }
    }
