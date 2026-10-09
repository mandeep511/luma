package app.luma.designsystem.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Immutable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.pow

/** Easing curves. Material-derived where the spec is silent; named by intent, not by origin. */
object LumaEasing {
    /** Small UI changes that start and end on screen: segment thumb, dock pill, crossfades. */
    val Standard: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    /** Things arriving: sheet enter, snackbar enter, date pill appear. */
    val Decelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    /** Things leaving: sheet exit, snackbar exit. */
    val Accelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    /** Press-in: fast attack, gentle landing, so a press reads within one or two frames. */
    val PressIn: Easing = CubicBezierEasing(0f, 0f, 0.2f, 1f)
    val Linear: Easing = LinearEasing
}

/** Durations in ms. SPEC: press 90, sheet 240, local tab 180. Others are defined here. */
object LumaDurations {
    const val PRESS = 90
    const val PRESS_RELEASE = 150
    const val TAB = 180
    const val DOCK_SWITCH = 180
    const val SHEET = 240
    const val FADE_REDUCED = 120
    const val CROSSFADE = 180
    const val SELECTION = 160
    const val DATE_PILL_IN = 120
    const val DATE_PILL_OUT = 220
    const val DATE_RAIL_IDLE_HIDE = 1500
    const val SNACKBAR_IN = 200
    const val SNACKBAR_OUT = 160
    /** Undo window. Multiply by the platform's recommended a11y timeout where available. */
    const val SNACKBAR_UNDO_VISIBLE = 6000
    const val SHIMMER_PERIOD = 1400
    const val RATIO_CHANGE = 220
}

/**
 * Parameters for the date-rail "soft attraction" (spec: weak, bounded, only during slow, deliberate
 * rail drags; yields instantly). Starting values come from docs/research/android-performance.md
 * section 4 and are experiment values to tune on devices.
 */
@Immutable
class LumaScrubTokens(
    /**
     * Attraction applies only when the boundary is within this distance. Allowed range 6 to 10dp.
     */
    val captureWindow: Dp = 8.dp,
    /** Settle duration toward the boundary. Allowed range 90 to 150ms, critically damped. */
    val settleMillis: Int = 120,
    /** Attraction is disabled above this rail drag speed. Normal flings are never assisted. */
    val maxAssistVelocity: Dp = 120.dp, // per second
    /**
     * After yielding, the finger must move this far before the same boundary can capture again
     * (anti-tremor).
     */
    val releaseHysteresis: Dp = 12.dp,
    /** Maximum share of the gap the attraction may close per frame-equivalent; keeps it weak. */
    val maxPull: Float = 0.35f,
    /** Minimum gap between month or year haptic ticks. Never one per row. */
    val hapticMinIntervalMillis: Long = 80L,
    /** Horizontal distance from finger to date bubble, so the bubble stays clear of the thumb. */
    val bubbleFingerOffset: Dp = 56.dp,
    val railVisualWidth: Dp = 3.dp,
    val railHitWidth: Dp = 48.dp,
    val thumbWidth: Dp = 6.dp,
    val thumbHeight: Dp = 28.dp,
    val thumbActiveWidth: Dp = 8.dp,
) {
    /** Critically damped spring that settles (to 2%) in about [settleMillis]. */
    fun <T> settleSpec(): SpringSpec<T> =
        spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = criticallyDampedStiffness(settleMillis),
        )

    companion object {
        /** For a critically damped unit-mass spring, the 2% settle time is about 5.83 / omega. */
        fun criticallyDampedStiffness(settleMillis: Int): Float =
            (5.83f * 1000f / settleMillis).pow(2)
    }
}

/** Editor detents: the 0 degree straighten detent and the neutral point of adjustment sliders. */
@Immutable
class LumaDetentTokens(
    /** Straighten snaps to 0 degrees inside this window (degrees). Can be disabled by the user. */
    val straightenWindowDegrees: Float = 0.6f,
    /** Adjustment sliders stick to neutral within this share of the full range. */
    val neutralWindowFraction: Float = 0.02f,
    val enabled: Boolean = true,
)

/**
 * Predictive back (Android 14+) for sheets and dialogs, after Material's predictive-back motion but
 * quieter. Values are at full gesture progress (1.0); the surface interpolates linearly with the
 * system-eased progress. Scale pivots at the bottom centre for sheets and the centre for dialogs.
 */
@Immutable
class LumaPredictiveBackTokens(
    /** Sheet scale at full progress (412dp phone: about 25dp narrower). */
    val sheetScale: Float = 0.94f,
    /** Dialog scale at full progress. */
    val dialogScale: Float = 0.92f,
    /** Scrim alpha multiplier at full progress, so the screen behind starts to come back. */
    val scrimAlpha: Float = 0.6f,
    /** Reduced motion: no scale; the surface fades to this alpha instead. */
    val reducedAlpha: Float = 0.5f,
)

/**
 * Motion tokens. Every animation is interruptible: components drive
 * [androidx.compose.animation.core.Animatable] or `animate*AsState`, which retarget from the
 * current value and velocity.
 *
 * [reduced] follows the system "Remove animations" setting (or an app override). Reduced motion
 * removes travel, scale and settle; it keeps short fades; it never slows direct input.
 */
@Immutable
class LumaMotion(
    val reduced: Boolean = false,
    val scrub: LumaScrubTokens = LumaScrubTokens(),
    val detents: LumaDetentTokens = LumaDetentTokens(),
    val predictiveBack: LumaPredictiveBackTokens = LumaPredictiveBackTokens(),
) {
    val pressIn: FiniteAnimationSpec<Float> =
        tween(LumaDurations.PRESS, easing = LumaEasing.PressIn)
    val pressOut: FiniteAnimationSpec<Float> =
        tween(LumaDurations.PRESS_RELEASE, easing = LumaEasing.Standard)

    /**
     * Local segmented control / tab indicator travel. Reduced: instant (the label crossfade
     * remains).
     */
    val tab: FiniteAnimationSpec<Float> =
        if (reduced) snap() else tween(LumaDurations.TAB, easing = LumaEasing.Standard)
    val dockSwitch: FiniteAnimationSpec<Float> =
        if (reduced) snap() else tween(LumaDurations.DOCK_SWITCH, easing = LumaEasing.Standard)

    val sheetEnter: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED)
        else tween(LumaDurations.SHEET, easing = LumaEasing.Decelerate)
    val sheetExit: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED)
        else tween(LumaDurations.SHEET, easing = LumaEasing.Accelerate)
    /** Sheet settle after a drag release: critically damped, keeps finger velocity. */
    val sheetSettle: FiniteAnimationSpec<Float> =
        if (reduced) snap() else spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)

    /** Predictive back cancelled: spring back to rest, critically damped. Reduced: a short fade. */
    val predictiveBackCancel: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED)
        else spring(Spring.DampingRatioNoBouncy, Spring.StiffnessMedium)

    val fade: FiniteAnimationSpec<Float> =
        tween(
            if (reduced) LumaDurations.FADE_REDUCED else LumaDurations.CROSSFADE,
            easing = LumaEasing.Standard,
        )

    /** Tile inset and check badge on select. A touch of give (0.75) when not reduced. */
    val selection: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED)
        else spring(dampingRatio = 0.75f, stiffness = 900f)

    val datePillIn: FiniteAnimationSpec<Float> =
        tween(LumaDurations.DATE_PILL_IN, easing = LumaEasing.Decelerate)
    val datePillOut: FiniteAnimationSpec<Float> =
        tween(LumaDurations.DATE_PILL_OUT, easing = LumaEasing.Standard)

    val snackbarEnter: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED)
        else tween(LumaDurations.SNACKBAR_IN, easing = LumaEasing.Decelerate)
    val snackbarExit: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED)
        else tween(LumaDurations.SNACKBAR_OUT, easing = LumaEasing.Accelerate)

    /** Crop ratio change: preserves focal centre; critically damped. */
    val ratioChange: FiniteAnimationSpec<Float> =
        if (reduced) snap() else spring(Spring.DampingRatioNoBouncy, stiffness = 500f)

    /**
     * Grid to viewer shared bounds: critically damped, about 300ms, no overshoot, interruptible.
     */
    fun <T> sharedBounds(): FiniteAnimationSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 380f)

    /** Generic standard tween for any type (e.g. Color, Dp). */
    fun <T> standard(durationMillis: Int = LumaDurations.CROSSFADE): TweenSpec<T> =
        tween(
            if (reduced) LumaDurations.FADE_REDUCED else durationMillis,
            easing = LumaEasing.Standard,
        )
}
