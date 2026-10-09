package app.luma.feature.onboarding.hang

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import app.luma.designsystem.theme.LumaDurations
import app.luma.designsystem.theme.LumaEasing

/** How the first-grid choreography ended (telemetry-friendly enum). */
enum class HangOutcome {
    /** The hang played to the end. */
    Completed,
    /** The eight weren't ready at the deadline; the wall faded and the grid developed normally. */
    SkippedSlow,
    /** A touch completed everything early. */
    FinishedByTouch,
    /** Reduced motion: no hang, 120ms fade. */
    ReducedMotion,
}

/**
 * Drives the frame hang (first-run.md §6.3) from one clock: a `mutableLongState` written by a
 * single `withFrameNanos` loop in [run]. The clock is read only by draw and `graphicsLayer` readers
 * ([wallAlpha], [dockArrival], the overlay's Canvas). [isGhost] reads a landed count that changes
 * eight times, so tile draw nodes invalidate on landings, not on every frame. Nothing recomposes
 * per frame.
 *
 * Main thread only.
 */
@Stable
class FrameHangController {
    private val phase = mutableIntStateOf(PHASE_WAITING)
    private val clockMs = mutableLongStateOf(0L)
    private val landed = mutableIntStateOf(0)
    private val flyingMask = mutableIntStateOf(0)
    private var outcomeState by mutableStateOf<HangOutcome?>(null)

    // Written once, before the phase transition that makes them visible to readers.
    private var skipFadeMs = 0
    private var skipDockMs = 0
    internal val bitmaps = arrayOfNulls<ImageBitmap>(HANG_COUNT)
    /** left, top, right, bottom per photo, in root px. */
    internal val from = FloatArray(HANG_COUNT * 4)
    internal val to = FloatArray(HANG_COUNT * 4)
    /** Draw scratch; main thread only. */
    internal val pose = HangPose()

    /** True once everything is in its final state (natural end, skip end, or [finish]). State. */
    val finished: Boolean
        get() = phase.intValue == PHASE_DONE

    /** Null until decided. State. */
    val outcome: HangOutcome?
        get() = outcomeState

    /**
     * Whether the grid tile at [position] must draw at alpha 0 (its photo is still in the air).
     * Read it in the tile's draw node. Positions 8+ return false without reading state.
     */
    fun isGhost(position: Int): Boolean {
        if (position < 0 || position >= HANG_COUNT) return false
        return when (phase.intValue) {
            PHASE_WAITING -> true // under the wall; might still hang
            PHASE_HANGING ->
                (flyingMask.intValue and (1 shl position)) != 0 && position >= landed.intValue
            else -> false
        }
    }

    /** Wall opacity for its `graphicsLayer`. */
    fun wallAlpha(): Float =
        when (phase.intValue) {
            PHASE_WAITING -> 1f
            PHASE_HANGING -> hangWallAlpha(clockMs.longValue)
            PHASE_SKIPPING ->
                1f - LumaEasing.Standard.transform(fraction(clockMs.longValue, skipFadeMs))
            else -> 0f
        }

    /** Dock arrival 0..1 for its `graphicsLayer`: alpha, and a 12dp rise as (1 - value). */
    fun dockArrival(): Float =
        when (phase.intValue) {
            PHASE_WAITING -> 0f
            PHASE_HANGING -> hangDockArrival(clockMs.longValue)
            PHASE_SKIPPING ->
                LumaEasing.Decelerate.transform(fraction(clockMs.longValue, skipDockMs))
            else -> 1f
        }

    /** Reduced motion fades the dock in place. */
    internal val dockRises: Boolean
        get() = outcomeState != HangOutcome.ReducedMotion

    /** Completes everything; the next frame draws the final state. Safe at any time, idempotent. */
    fun finish() {
        if (phase.intValue == PHASE_DONE) return
        if (phase.intValue == PHASE_WAITING || phase.intValue == PHASE_HANGING) {
            outcomeState = HangOutcome.FinishedByTouch
        }
        landed.intValue = HANG_COUNT
        phase.intValue = PHASE_DONE
    }

    /**
     * Call when the grant arrives (elapsed time is measured from the first frame of this call).
     * Waits for [hangDecision], then animates on one frame loop and returns when [finished].
     *
     * @param fromRects the frame aperture of photo `i` on the wall, in root px.
     */
    suspend fun run(host: FirstGridHost, fromRects: (Int) -> Rect, reducedMotion: Boolean) {
        if (finished) return
        var grantNanos = -1L
        while (true) {
            val now = withFrameNanos { it }
            if (finished) return
            if (grantNanos < 0) grantNanos = now
            val elapsed = (now - grantNanos) / NANOS_PER_MS
            when (val d = hangDecision(host.readyThumbnails.value, elapsed, reducedMotion)) {
                HangDecision.Wait -> continue
                HangDecision.Start -> {
                    if (prepare(host, fromRects)) animate(PHASE_HANGING, HANG_END_MS, now)
                    else skip(HangDecision.Skip.Slow, now)
                    return
                }
                is HangDecision.Skip -> {
                    skip(d, now)
                    return
                }
            }
        }
    }

    /** Captures the eight (from, to, bitmap) triples once. False if none can fly. */
    private fun prepare(host: FirstGridHost, fromRects: (Int) -> Rect): Boolean {
        var mask = 0
        for (i in 0 until HANG_COUNT) {
            val bitmap = host.thumbnail(i) ?: continue
            val target = host.tileRectInRoot(i) ?: continue
            val source = fromRects(i)
            if (source.isEmpty || target.isEmpty) continue
            bitmaps[i] = bitmap
            source.writeTo(from, i)
            target.writeTo(to, i)
            mask = mask or (1 shl i)
        }
        flyingMask.intValue = mask
        return mask != 0
    }

    private suspend fun skip(d: HangDecision.Skip, startNanos: Long) {
        outcomeState = if (d.reducedMotion) HangOutcome.ReducedMotion else HangOutcome.SkippedSlow
        skipFadeMs = d.wallFadeMs
        skipDockMs = if (d.reducedMotion) LumaDurations.FADE_REDUCED else DOCK_ARRIVE_DURATION_MS
        animate(PHASE_SKIPPING, maxOf(skipFadeMs, skipDockMs).toLong(), startNanos)
    }

    /** The single frame loop. [startNanos] is t = 0. */
    private suspend fun animate(newPhase: Int, endMs: Long, startNanos: Long) {
        clockMs.longValue = 0L
        landed.intValue = 0
        phase.intValue = newPhase
        while (true) {
            val now = withFrameNanos { it }
            if (finished) return
            val t = (now - startNanos) / NANOS_PER_MS
            if (t >= endMs) {
                if (newPhase == PHASE_HANGING) outcomeState = HangOutcome.Completed
                clockMs.longValue = endMs
                landed.intValue = HANG_COUNT
                phase.intValue = PHASE_DONE
                return
            }
            clockMs.longValue = t
            if (newPhase == PHASE_HANGING) {
                val n = hangLandedCount(t)
                if (n != landed.intValue) landed.intValue = n
            }
        }
    }

    // Overlay reads (draw phase only).
    internal val isHanging: Boolean
        get() = phase.intValue == PHASE_HANGING

    internal val elapsedMs: Long
        get() = clockMs.longValue

    internal fun flies(i: Int): Boolean = (flyingMask.intValue and (1 shl i)) != 0

    private companion object {
        const val PHASE_WAITING = 0
        const val PHASE_HANGING = 1
        const val PHASE_SKIPPING = 2
        const val PHASE_DONE = 3
        const val NANOS_PER_MS = 1_000_000L

        fun fraction(t: Long, durationMs: Int): Float =
            if (durationMs <= 0) 1f else (t.toFloat() / durationMs).coerceIn(0f, 1f)

        fun Rect.writeTo(into: FloatArray, i: Int) {
            into[i * 4] = left
            into[i * 4 + 1] = top
            into[i * 4 + 2] = right
            into[i * 4 + 3] = bottom
        }
    }
}
