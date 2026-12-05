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
    /**
     * Both ends: the viewer's develop, where the soft layer leaves over the sharp one. The cubic is
     * the platform `AccelerateDecelerateInterpolator` (Google Photos' 200ms quality swap uses it).
     */
    val AccelerateDecelerate: Easing = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
    /** Press-in: fast attack, gentle landing, so a press reads within one or two frames. */
    val PressIn: Easing = CubicBezierEasing(0f, 0f, 0.2f, 1f)
    /** First-run frame-to-tile flight (first-run.md 3): (0.2, 0, 0, 1), the [Standard] curve. */
    val Hang: Easing = Standard
    val Linear: Easing = LinearEasing
}

/** Durations in ms. SPEC: press 90, sheet 240, local tab 180. Others are defined here. */
object LumaDurations {
    const val PRESS = 90
    const val PRESS_RELEASE = 150
    const val TAB = 180
    const val DOCK_SWITCH = 180
    /** Page changes finish in a fixed budget, independent of screen width or spring threshold. */
    const val PAGE = 180
    const val SHEET = 240
    const val FADE_REDUCED = 120
    const val CROSSFADE = 180
    const val SELECTION = 160
    const val DATE_PILL_IN = 120
    const val DATE_PILL_OUT = 220
    const val DATE_RAIL_IDLE_HIDE = 1500
    /** Quiet scroll thumb: appear, then linger after the scroll stops, then leave. */
    const val SCROLLBAR_FADE_IN = 120
    const val SCROLLBAR_LINGER = 1800
    const val SCROLLBAR_FADE_OUT = 240
    const val SNACKBAR_IN = 200
    const val SNACKBAR_OUT = 160
    /** Plain confirmation window: long enough to read once, short enough to stay a notification. */
    const val SNACKBAR_VISIBLE = 4000
    /** Undo window. Multiply by the platform's recommended a11y timeout where available. */
    const val SNACKBAR_UNDO_VISIBLE = 6000
    const val SHIMMER_PERIOD = 1400
    const val RATIO_CHANGE = 220

    /** Chrome out before a close, outgoing tab. Linear-out (motion.md 4.2). */
    const val EXIT_QUICK = 90
    /** Develop: micro preview to grid thumbnail, opacity only, [LumaEasing.Decelerate]. */
    const val DEVELOP = 120
    /**
     * Viewer develop: the soft layer leaves over the sharp one, opacity only
     * ([LumaEasing.AccelerateDecelerate]). Matches Google Photos' 200ms quality swap.
     */
    const val DEVELOP_VIEWER = 200
    /**
     * Fallback only. Read `LocalViewConfiguration.current.longPressTimeoutMillis`; never hard-code
     * the long-press timeout.
     */
    const val LONG_PRESS_FALLBACK = 400

    // First run (docs/design/first-run.md section 3).
    /** First-run per-tile reveal (exposure flash fading out), [LumaEasing.Standard]. */
    const val FIRST_RUN_DEVELOP = 260
    /** First-run frame-to-tile flight, [LumaEasing.Hang]. */
    const val HANG = 420
    /** Delay between consecutive frames in the hang flight. */
    const val HANG_STAGGER = 18
    /** Grid develop order: delay per tile. */
    const val REVEAL_STAGGER = 22
    /** Grid develop order: the total stagger never exceeds this. */
    const val REVEAL_STAGGER_CAP = 520

    /** Reveal delay (ms) for the tile at [index] in develop order: 22ms apart, capped at 520ms. */
    fun revealDelay(index: Int): Int =
        (index.coerceAtLeast(0).toLong() * REVEAL_STAGGER)
            .coerceAtMost(REVEAL_STAGGER_CAP.toLong())
            .toInt()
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
    // Lens v2 (motion.md 4.4), consumed by LumaDetentWarp and DateRail. The capture-window fields
    // above remain for the legacy LumaDateAttraction (previews and its own tests).
    /** Warp half-width at a year boundary. Capped at [detentMaxSpacingShare] of local spacing. */
    val detentHalfWidthYear: Dp = 14.dp,
    /** Warp half-width at a month boundary. */
    val detentHalfWidthMonth: Dp = 10.dp,
    /** Warp half-width at a day boundary. */
    val detentHalfWidthDay: Dp = 8.dp,
    /** A half-width never exceeds this share of the spacing to the neighbouring boundary. */
    val detentMaxSpacingShare: Float = 0.35f,
    /** Warp depth at a year boundary: content moves at 10% of finger speed there. */
    val detentDepthYear: Float = 0.90f,
    val detentDepthMonth: Float = 0.85f,
    val detentDepthDay: Float = 0.70f,
    /** Detent strength starts fading at this smoothed finger speed (per second). */
    val assistFadeStart: Dp = 80.dp,
    /** Detent strength reaches 0 at this smoothed finger speed (per second). */
    val assistFadeEnd: Dp = 240.dp,
    /** A level is detentable only if its boundaries are this far apart under the finger. */
    val minDetentSpacing: Dp = 16.dp,
    /** Release settles onto a boundary only within this many rows of content. */
    val settleMaxRows: Float = 1.5f,
    /** Month ticks fire only below this speed when months aren't detentable (per second). */
    val monthTickMaxSpeed: Dp = 400.dp,
    /** Bubble label thresholds: the day below this speed, the month below the next, the year above. */
    val labelDayMaxSpeed: Dp = 150.dp,
    val labelMonthMaxSpeed: Dp = 700.dp,
    /** One-pole smoothing constant for finger speed, so one sample cannot flip a label. */
    val speedSmoothingMillis: Long = 60L,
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

/**
 * Editor detents: the 0 degree straighten detent and the neutral point of adjustment sliders. Both
 * use the de-clicked warp ([app.luma.designsystem.component.LumaDetentWarp]) with these half-widths
 * and [depth] (motion.md 5): the value lingers at the detent instead of being trapped.
 */
@Immutable
class LumaDetentTokens(
    /** Straighten warp half-width around 0 degrees. Can be disabled by the user ([enabled]). */
    val straightenWindowDegrees: Float = 0.6f,
    /** Adjustment sliders: warp half-width around neutral, as a share of the full range. */
    val neutralWindowFraction: Float = 0.02f,
    val enabled: Boolean = true,
    /** Warp depth for editor detents: the value moves at 20% of finger speed at the detent. */
    val depth: Float = 0.8f,
    /** The straighten detent tick re-arms once the angle is this far from 0 (degrees). */
    val straightenRearmDegrees: Float = 1.2f,
    /** The slider tick re-arms once the value is this share of the range from neutral. */
    val neutralRearmFraction: Float = 0.04f,
)

/**
 * Predictive back (Android 14+), motion.md 8a and 8d. Values are at full gesture progress (1.0); a
 * surface interpolates linearly with the system-eased progress (the platform already eases it).
 * [app.luma.designsystem.foundation.LumaPredictiveBackMapping] turns progress into transforms.
 */
@Immutable
class LumaPredictiveBackTokens(
    /** Sheet scale at full progress, pivoted at the bottom centre. */
    val sheetScale: Float = 0.95f,
    /** Sheet travel down at full progress. */
    val sheetTranslation: Dp = 16.dp,
    /** Dialog scale at full progress (`1 - 0.06p`), pivoted at the centre. */
    val dialogScale: Float = 0.94f,
    /** Dialog opacity at full progress (`1 - 0.2p`). */
    val dialogAlpha: Float = 0.8f,
    /** Scrim alpha multiplier at full progress (`1 - 0.4p`), so the screen behind comes back. */
    val scrimAlpha: Float = 0.6f,
    /** Viewer photo scale at full progress, toward the edge opposite the gesture. */
    val viewerScale: Float = 0.9f,
    /** Viewer photo shift toward the gesture edge at full progress. */
    val viewerShift: Dp = 8.dp,
    /** Viewer canvas opacity at full progress. */
    val viewerCanvasAlpha: Float = 0.65f,
    /** Reduced motion: no scale or travel; the surface fades to this alpha instead (1 to 0.8). */
    val reducedAlpha: Float = 0.8f,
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
    /** Lens spring roles (raw physics). Wrap with [spatial] or [opacity] for reduced motion. */
    val springs: LumaSprings
        get() = LumaSprings

    /** Arrival, exit and press scales; all 1 under reduced motion. */
    val scales: LumaMotionScales = LumaMotionScales(reduced)

    /** For position, scale or progress: [spec], or an instant snap under reduced motion. */
    fun <T> spatial(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> =
        if (reduced) snap() else spec

    /** For opacity: [spec], or a [LumaDurations.FADE_REDUCED] tween under reduced motion. */
    fun <T> opacity(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> =
        if (reduced) tween(LumaDurations.FADE_REDUCED, easing = LumaEasing.Standard) else spec

    /** Develop (micro preview to grid thumbnail): opacity only, so it is kept when reduced. */
    val develop: FiniteAnimationSpec<Float> =
        tween(LumaDurations.DEVELOP, easing = LumaEasing.Decelerate)
    /** Develop in the viewer: the old layer fades out. Reduced: the frames cut. */
    val developViewer: FiniteAnimationSpec<Float> =
        if (reduced) snap()
        else tween(LumaDurations.DEVELOP_VIEWER, easing = LumaEasing.AccelerateDecelerate)
    /** Chrome out before a close; opacity only. */
    val exitQuick: FiniteAnimationSpec<Float> =
        tween(LumaDurations.EXIT_QUICK, easing = LumaEasing.Linear)

    /** First-run per-tile reveal. Reduced: tiles appear. */
    val firstRunDevelop: FiniteAnimationSpec<Float> =
        if (reduced) snap()
        else tween(LumaDurations.FIRST_RUN_DEVELOP, easing = LumaEasing.Standard)
    /** First-run frame-to-tile flight (travel). Reduced: no flight. */
    val hang: FiniteAnimationSpec<Float> =
        if (reduced) snap() else tween(LumaDurations.HANG, easing = LumaEasing.Hang)

    val pressIn: FiniteAnimationSpec<Float> =
        tween(LumaDurations.PRESS, easing = LumaEasing.PressIn)
    val pressOut: FiniteAnimationSpec<Float> =
        tween(LumaDurations.PRESS_RELEASE, easing = LumaEasing.Standard)

    /**
     * Local segmented control / tab indicator travel: [LumaSprings.focus] (motion.md 4.1). Reduced:
     * instant (the label weight change remains).
     */
    val tab: FiniteAnimationSpec<Float> = spatial(LumaSprings.focus)
    /**
     * Dock pill and icon reveal: [LumaSprings.focus]. The pill's leading edge uses [dockLead]
     * ([LumaSprings.lock]) so it stretches toward its destination and gathers as it lands.
     */
    val dockSwitch: FiniteAnimationSpec<Float> = spatial(LumaSprings.focus)
    /** The dock pill edge leading the direction of travel. */
    val dockLead: FiniteAnimationSpec<Float> = spatial(LumaSprings.lock)
    /** Switch thumb and fill: [LumaSprings.lock] (toggles). Reduced: the switch jumps. */
    val toggle: FiniteAnimationSpec<Float> = spatial(LumaSprings.lock)

    /**
     * Sheet entry (programmatic): [LumaSprings.carry], the same physics as a drag release, so a
     * sheet opened by a tap and one flung open land identically. Reduced: a 120ms fade.
     */
    val sheetEnter: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED, easing = LumaEasing.Standard)
        else LumaSprings.carry
    /** Sheet exit: [LumaSprings.carry] (it carries any release velocity). Reduced: a fade. */
    val sheetExit: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED, easing = LumaEasing.Standard)
        else LumaSprings.carry
    /** Sheet settle after a drag release: [LumaSprings.carry], keeps finger velocity. */
    val sheetSettle: FiniteAnimationSpec<Float> = spatial(LumaSprings.carry)

    /** Dialog card arrival (opacity and 0.96 to 1): [LumaSprings.focus]. */
    val dialogEnter: FiniteAnimationSpec<Float> = opacity(LumaSprings.focus)
    /** Dialog card exit: [LumaSprings.lock] (about 120ms visible). */
    val dialogExit: FiniteAnimationSpec<Float> = opacity(LumaSprings.lock)

    /**
     * Predictive back cancelled: back to rest on [LumaSprings.carry] (motion.md 8d). Reduced: a
     * short fade.
     */
    val predictiveBackCancel: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED, easing = LumaEasing.Standard)
        else LumaSprings.carry

    val fade: FiniteAnimationSpec<Float> =
        tween(
            if (reduced) LumaDurations.FADE_REDUCED else LumaDurations.CROSSFADE,
            easing = LumaEasing.Standard,
        )

    /** Tile inset and check badge on select: [LumaSprings.lock], no bounce (motion.md 4.1). */
    val selection: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED) else LumaSprings.lock

    /** Date pill and rail appear (opacity): [LumaSprings.focus]. Reduced: a 120ms fade. */
    val datePillIn: FiniteAnimationSpec<Float> = opacity(LumaSprings.focus)
    /** Date pill and rail hide (opacity): [LumaSprings.glide]. Reduced: a 120ms fade. */
    val datePillOut: FiniteAnimationSpec<Float> = opacity(LumaSprings.glide)

    /** Snackbar in (opacity plus 16dp rise): [LumaSprings.focus]. Reduced: fade only. */
    val snackbarEnter: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED, easing = LumaEasing.Standard)
        else LumaSprings.focus
    /** Snackbar out: [LumaSprings.carry] (motion.md 4.2). Reduced: fade only. */
    val snackbarExit: FiniteAnimationSpec<Float> =
        if (reduced) tween(LumaDurations.FADE_REDUCED, easing = LumaEasing.Standard)
        else LumaSprings.carry

    /**
     * Small arrivals (chips, pills, return pill, rings fading in): opacity on [LumaSprings.focus].
     */
    val arrive: FiniteAnimationSpec<Float> = opacity(LumaSprings.focus)
    /** Losing focus in place (delete, dropped result, ring release): [LumaSprings.lock]. */
    val loseFocus: FiniteAnimationSpec<Float> = opacity(LumaSprings.lock)
    /** Ambient AI moves (hairline, rerank, glint): [LumaSprings.drift]. */
    val ambient: FiniteAnimationSpec<Float> = spatial(LumaSprings.drift)

    /** Crop ratio change: preserves focal centre; [LumaSprings.carry]. */
    val ratioChange: FiniteAnimationSpec<Float> = spatial(LumaSprings.carry)

    /**
     * Grid to viewer shared bounds: [LumaSprings.glide], about 300ms, no overshoot, interruptible.
     */
    fun <T> sharedBounds(): FiniteAnimationSpec<T> = LumaSprings.glide()

    /** [sharedBounds] or a snap under reduced motion. */
    fun <T> spatialGlide(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        if (reduced) snap() else LumaSprings.glide(visibilityThreshold)

    /** Generic standard tween for any type (e.g. Color, Dp). */
    fun <T> standard(durationMillis: Int = LumaDurations.CROSSFADE): TweenSpec<T> =
        tween(
            if (reduced) LumaDurations.FADE_REDUCED else durationMillis,
            easing = LumaEasing.Standard,
        )
}
