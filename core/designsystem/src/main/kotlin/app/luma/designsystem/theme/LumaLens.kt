package app.luma.designsystem.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import kotlin.math.abs

/**
 * The lens spring roles (docs/design/motion.md sections 3.1 and 4.1). Every role is critically
 * damped (damping ratio 1): weight, not bounce. Visible overshoot only ever comes from velocity the
 * user supplied.
 *
 * The bigger the object and the further it travels, the softer the spring: a 40dp pill uses
 * [focus], a full-screen photo uses [glide]. Never use anything softer than [drift] for something a
 * user is waiting on.
 *
 * These are raw physics and ignore reduced motion. Wrap them with [LumaMotion.spatial] (position,
 * scale, progress: snaps when reduced) or [LumaMotion.opacity] (fades: a 120ms tween when reduced).
 *
 * The `Float` properties are cached; the generic functions build a spec per call, so call them
 * outside frame and gesture callbacks (or keep the result).
 */
@Immutable
object LumaSprings {
    /** 2% settle 120ms. Scrub release settle, pinch stops, small corrections. */
    const val DETENT = 2360f
    /** 2% settle 155ms. Selection lock (ring and inset), toggles, favourites, quick exits. */
    const val LOCK = 1400f
    /** 2% settle 195ms. Small arrivals: chips, pills, bubble, dock edge, segment thumb, snackbar. */
    const val FOCUS = 900f
    /** 2% settle 240ms. Gesture hand-offs: sheets, cancel-returns, paging, pinch, crop ratio. */
    const val CARRY = 600f
    /** 2% settle 300ms. Shared bounds, container transforms, FLIP reflow, search circle. */
    const val GLIDE = 380f
    /** 2% settle 460ms. Ambient AI moves: rerank, develop reveal, glint. */
    const val DRIFT = 160f

    /** Every role's damping ratio: critical, no bounce. */
    const val DAMPING = Spring.DampingRatioNoBouncy

    val detent: SpringSpec<Float> = spring(DAMPING, DETENT)
    val lock: SpringSpec<Float> = spring(DAMPING, LOCK)
    val focus: SpringSpec<Float> = spring(DAMPING, FOCUS)
    val carry: SpringSpec<Float> = spring(DAMPING, CARRY)
    val glide: SpringSpec<Float> = spring(DAMPING, GLIDE)
    val drift: SpringSpec<Float> = spring(DAMPING, DRIFT)

    fun <T> detent(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(DAMPING, DETENT, visibilityThreshold)

    fun <T> lock(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(DAMPING, LOCK, visibilityThreshold)

    fun <T> focus(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(DAMPING, FOCUS, visibilityThreshold)

    fun <T> carry(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(DAMPING, CARRY, visibilityThreshold)

    fun <T> glide(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(DAMPING, GLIDE, visibilityThreshold)

    fun <T> drift(visibilityThreshold: T? = null): SpringSpec<T> =
        spring(DAMPING, DRIFT, visibilityThreshold)
}

/**
 * Arrival, exit and press scales (motion.md 4.3, principle 5: focus is arrival). Under reduced
 * motion every scale is 1, so callers can apply them unconditionally in `graphicsLayer`.
 */
@Immutable
class LumaMotionScales(reduced: Boolean) {
    /** Arriving screen, search content, generated image: from this scale to 1 (1.015). */
    val arrivalFrom: Float = if (reduced) 1f else 1.015f
    /** Leaving screen: from 1 to this (0.99). */
    val departTo: Float = if (reduced) 1f else 0.99f
    /** Background receding behind a new layer: from 1 to this (0.985). */
    val recedeTo: Float = if (reduced) 1f else 0.985f
    /** Item losing focus: delete, merge absorb, a coarse result dropped (0.92). */
    val exitTo: Float = if (reduced) 1f else 0.92f
    /** Tile or card press, over [LumaDurations.PRESS] (0.975). */
    val press: Float = if (reduced) 1f else 0.975f
    /** Selection ring closes from this scale on [LumaSprings.lock] (1.18). */
    val lockRingFrom: Float = if (reduced) 1f else 1.18f
    /** Search result arrival: from this scale to 1 (0.985). */
    val resultArrivalFrom: Float = if (reduced) 1f else 0.985f
    /** Viewer scale at full dismissal drag (600dp). Follows the finger, so kept when reduced. */
    val dismissMin: Float = 0.70f
}

/** Physics helpers shared by the lens (motion.md 3.2 to 3.4). Pure; no allocation. */
object LumaLens {
    /** Commit decisions compare `position + velocity × this` (seconds). */
    const val PROJECTION_SECONDS = 0.18f
    /** Never animate a scroll further than this many viewports: cut and develop instead. */
    const val CUT_DISTANCE_VIEWPORTS = 2f
    /** Viscous edge limit (dp): grid overscroll. */
    const val VISCOUS_OVERSCROLL_DP = 64f
    /** Viscous edge limit (dp): sheet dragged past fully open. */
    const val VISCOUS_SHEET_DP = 32f
    /** Viscous edge limit (dp): date rail dragged past its ends. */
    const val VISCOUS_RAIL_DP = 24f
    /** Viscous edge limit (density levels): pinch past 3 or 7 columns. */
    const val VISCOUS_PINCH_LEVELS = 0.25f
    /** Finger speed low-pass time constant before it drives anything (ms). */
    const val SPEED_SMOOTHING_MILLIS = 60

    /** Projected position for commit decisions. */
    fun project(position: Float, velocityPerSecond: Float): Float =
        position + velocityPerSecond * PROJECTION_SECONDS

    /** Displayed overshoot for a raw overshoot [d] past a limit: `d·L / (|d| + L)`. */
    fun viscous(d: Float, limit: Float): Float = d * limit / (abs(d) + limit)
}
