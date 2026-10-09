package app.luma.feature.onboarding.hang

import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaEasing
import app.luma.feature.onboarding.ui.OnboardingTokens.DEVELOP_MS
import app.luma.feature.onboarding.ui.OnboardingTokens.FRAME_DEVELOP_STAGGER_MS
import app.luma.feature.onboarding.ui.OnboardingTokens.HANG_DEADLINE_MS
import app.luma.feature.onboarding.ui.OnboardingTokens.HANG_MS
import app.luma.feature.onboarding.ui.OnboardingTokens.HANG_STAGGER_MS
import app.luma.feature.onboarding.ui.OnboardingTokens.HANG_START_MS
import app.luma.feature.onboarding.ui.OnboardingTokens.WALL_FADE_MS

/** What the first grid does after the grant (first-run.md §6.2 item 5). */
sealed interface HangDecision {
    /** Thumbnails are still arriving and the deadline hasn't passed. */
    data object Wait : HangDecision

    /** All eight are ready in time: play the hang. */
    data object Start : HangDecision

    /** No hang: fade the wall over [wallFadeMs] and let the grid develop normally. */
    class Skip private constructor(val wallFadeMs: Int, val reducedMotion: Boolean) : HangDecision {
        override fun toString() = if (reducedMotion) "Skip.ReducedMotion" else "Skip.Slow"

        companion object {
            /** The eight weren't ready at the deadline. Speed is never traded for theatre. */
            val Slow = Skip(WALL_FADE_MS, reducedMotion = false)
            /** Reduced motion: no hang, no stagger, a 120ms fade. */
            val ReducedMotion = Skip(LumaDurations.FADE_REDUCED, reducedMotion = true)
        }
    }
}

/**
 * Starts when all eight are ready or at [HANG_DEADLINE_MS], whichever comes first; not ready at the
 * deadline means skip. Pure, allocation-free, called once per frame until it stops returning Wait.
 */
fun hangDecision(readyCount: Int, elapsedSinceGrantMs: Long, reducedMotion: Boolean): HangDecision =
    when {
        reducedMotion -> HangDecision.Skip.ReducedMotion
        readyCount >= HANG_COUNT -> HangDecision.Start
        elapsedSinceGrantMs >= HANG_DEADLINE_MS -> HangDecision.Skip.Slow
        else -> HangDecision.Wait
    }

/** Dock rise distance and timing (first-run.md §6.1: +860ms, 240ms). */
const val DOCK_RISE_DP = 12
const val DOCK_ARRIVE_MS = 860
const val DOCK_ARRIVE_DURATION_MS = 240

/** When frame [i] starts developing in its mat, from hang start. */
fun hangDevelopStartMs(i: Int): Long = (i * FRAME_DEVELOP_STAGGER_MS).toLong()

/** When photo [i] leaves its frame. */
fun hangFlightStartMs(i: Int): Long = (HANG_START_MS + i * HANG_STAGGER_MS).toLong()

/**
 * When photo [i] lands on its tile: the overlay stops drawing it and the tile stops being a ghost.
 */
fun hangLandMs(i: Int): Long = hangFlightStartMs(i) + HANG_MS

/** The whole choreography is over (last landing; the wall and dock finish earlier). */
val HANG_END_MS: Long =
    maxOf(hangLandMs(HANG_COUNT - 1), (DOCK_ARRIVE_MS + DOCK_ARRIVE_DURATION_MS).toLong())

/** Raw develop progress of frame [i] at [t] ms, 0..1 (linear). */
private fun developProgress(i: Int, t: Long): Float =
    ((t - hangDevelopStartMs(i)).toFloat() / DEVELOP_MS).coerceIn(0f, 1f)

/** Photo opacity in the mat (first-run.md §6.4: easeStandard(min(1, a / 0.6))). */
fun hangPhotoAlpha(i: Int, t: Long): Float =
    LumaEasing.Standard.transform((developProgress(i, t) / 0.6f).coerceAtMost(1f))

/** Exposure layer opacity: 55% when developing starts, eased to 0; nothing before. */
fun hangExposureAlpha(i: Int, t: Long): Float {
    if (t < hangDevelopStartMs(i)) return 0f
    return EXPOSURE_PEAK * (1f - LumaEasing.Standard.transform(developProgress(i, t)))
}

/** Eased flight progress of photo [i] (CubicBezier(0.2, 0, 0, 1)): 0 in the frame, 1 landed. */
fun hangFlightProgress(i: Int, t: Long): Float =
    LumaEasing.Standard.transform(((t - hangFlightStartMs(i)).toFloat() / HANG_MS).coerceIn(0f, 1f))

/** The wall fades out from [HANG_START_MS] over [WALL_FADE_MS]. */
fun hangWallAlpha(t: Long): Float =
    1f -
        LumaEasing.Standard.transform(
            ((t - HANG_START_MS).toFloat() / WALL_FADE_MS).coerceIn(0f, 1f)
        )

/** Dock arrival 0..1 (opacity, and 12dp rise as 1 - value). */
fun hangDockArrival(t: Long): Float =
    LumaEasing.Decelerate.transform(
        ((t - DOCK_ARRIVE_MS).toFloat() / DOCK_ARRIVE_DURATION_MS).coerceIn(0f, 1f)
    )

/** How many photos have landed at [t] (they land in position order). */
fun hangLandedCount(t: Long): Int {
    var n = 0
    while (n < HANG_COUNT && t >= hangLandMs(n)) n++
    return n
}

/** Per-frame pose of the whole hang. Reused: [hangTimeline] fills it without allocating. */
class HangPose {
    val photoAlpha = FloatArray(HANG_COUNT)
    val exposureAlpha = FloatArray(HANG_COUNT)
    val flight = FloatArray(HANG_COUNT)
    var wallAlpha = 1f
    var dockArrival = 0f
    var landedCount = 0
    var elapsedMs = 0L

    fun isLanded(i: Int) = i < landedCount
}

/** The hang at [elapsedMs] since it started, written into [into] (allocation-free when reused). */
fun hangTimeline(elapsedMs: Long, into: HangPose = HangPose()): HangPose {
    for (i in 0 until HANG_COUNT) {
        into.photoAlpha[i] = hangPhotoAlpha(i, elapsedMs)
        into.exposureAlpha[i] = hangExposureAlpha(i, elapsedMs)
        into.flight[i] = hangFlightProgress(i, elapsedMs)
    }
    into.wallAlpha = hangWallAlpha(elapsedMs)
    into.dockArrival = hangDockArrival(elapsedMs)
    into.landedCount = hangLandedCount(elapsedMs)
    into.elapsedMs = elapsedMs
    return into
}

private const val EXPOSURE_PEAK = 0.55f
