package app.luma.designsystem.component

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/**
 * The de-clicked detent (docs/design/motion.md section 3.5): a stateless, monotonic warp of the
 * mapping from finger to content around a boundary `b`. Cinema lenses remove the aperture clicks;
 * the operator feels the stops instead of hearing them.
 *
 * ```
 * x    = (y − b) / w                    y = finger coordinate, w = half-width
 * f(y) = y − s·D·w · x(1 − x²)²         for |x| < 1, otherwise f(y) = y
 * f'   = 1 − s·D·(1 − x²)(1 − 5x²)
 * ```
 *
 * At the boundary the gain is `1 − sD` (the content lingers); at |x| ≈ 0.77 it peaks at `1 + 0.8sD`
 * (the content is drawn in, then catches up); at the window edge it is exactly 1 and smooth, so
 * long-range positions stay exact. Monotonic for `sD < 1`: never moves backwards, no dead zone. It
 * is a pure function of position, so there is no hysteresis and no state to reset. Draw the thumb
 * at the finger; only the content (and the bubble, or the editor value) uses [warp].
 *
 * `s` is the detent strength in 0..1 ([strength] from finger speed); pass 0 under reduced motion,
 * which turns the warp off while detent haptics stay.
 *
 * This supersedes [LumaDateAttraction] (capture window, max pull, hysteresis). `DateRail` uses this
 * model; `LumaDateAttraction` remains only for older previews and its own tests. Every function
 * here is pure and allocation-free, so it is safe in gesture and draw callbacks.
 */
object LumaDetentWarp {

    /** |x| below which the gain drops under 1 (1/√5): where the content starts to linger. */
    const val LINGER_ONSET = 0.4472136f

    /** |x| of the catch-up gain peak (√0.6). */
    const val CATCH_UP_PEAK = 0.7745967f

    /** Warped content coordinate for finger coordinate [y] around boundary [b]. */
    fun warp(y: Float, b: Float, w: Float, depth: Float, s: Float): Float {
        if (w <= 0f || s <= 0f || depth <= 0f) return y
        val x = (y - b) / w
        if (abs(x) >= 1f) return y
        val q = 1f - x * x
        return y - s * depth * w * x * q * q
    }

    /** Gain `f'(y)`: content speed over finger speed at [y]. */
    fun gain(y: Float, b: Float, w: Float, depth: Float, s: Float): Float {
        if (w <= 0f || s <= 0f || depth <= 0f) return 1f
        val x = (y - b) / w
        if (abs(x) >= 1f) return 1f
        val x2 = x * x
        return 1f - s * depth * (1f - x2) * (1f - 5f * x2)
    }

    /**
     * Inverse of [warp]: the finger coordinate whose warped value is [f]. Used to resume a relative
     * drag from a value that was itself warped, so the value doesn't jump on touch-down. Bisection
     * (the warp maps the window onto itself and is monotonic), at most 24 steps, no allocation.
     */
    fun unwarp(f: Float, b: Float, w: Float, depth: Float, s: Float): Float {
        if (w <= 0f || s <= 0f || depth <= 0f || abs(f - b) >= w) return f
        var lo = b - w
        var hi = b + w
        repeat(24) {
            val mid = (lo + hi) * 0.5f
            if (warp(mid, b, w, depth, s) < f) lo = mid else hi = mid
        }
        return (lo + hi) * 0.5f
    }

    /** `smoothstep(a, b, x)`: 0 below [a], 1 above [b], cubic Hermite between. */
    fun smoothstep(a: Float, b: Float, x: Float): Float {
        if (b <= a) return if (x < a) 0f else 1f
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * Detent strength from the smoothed finger [speed]: `1 − smoothstep(fadeStart, fadeEnd, |v|)`.
     * Fast movement switches detents off completely. Units only need to match.
     */
    fun strength(speed: Float, fadeStart: Float, fadeEnd: Float): Float =
        1f - smoothstep(fadeStart, fadeEnd, abs(speed))

    /**
     * Release settle: true if the content should settle onto [b] (with `LumaSprings.detent`). Needs
     * `s > 0.5`, the finger within `w/2` of [b], and the content within [maxContentDistance] of it.
     * Otherwise the content stays exactly where it was released. Never settle under reduced motion.
     */
    fun shouldSettle(
        y: Float,
        b: Float,
        w: Float,
        s: Float,
        contentDistance: Float,
        maxContentDistance: Float,
    ): Boolean = s > 0.5f && abs(y - b) <= w * 0.5f && abs(contentDistance) <= maxContentDistance

    /** Half-width for a level: its token value, capped at [maxShare] of the local [spacing]. */
    fun halfWidth(levelHalfWidth: Float, spacing: Float, maxShare: Float = 0.35f): Float =
        min(levelHalfWidth, maxShare * abs(spacing))

    /**
     * True if a level whose boundaries are [spacing] apart in content units is detentable at the
     * current fine-scrub [gain]: they must be at least [minSpacing] apart under the finger.
     */
    fun isDetentable(spacing: Float, gain: Float, minSpacing: Float): Boolean =
        gain > 0f && abs(spacing) / gain >= minSpacing
}

/**
 * Haptic latch for a detent: fires once when the value approaches the boundary (enters within
 * [fireDistance] while getting closer, or crosses it), then stays quiet until the value has left by
 * at least [rearmDistance]. Moving away from a detent never ticks, and tremor at the detent can't
 * ping-pong. Plain fields, no Compose state: it is touched from gesture callbacks.
 */
class LumaDetentLatch(var fireDistance: Float, var rearmDistance: Float) {
    var armed: Boolean = true
        private set

    private var last = Float.NaN

    /** Starts a gesture at [value]: arms only if the value is already clear of the detent. */
    fun reset(value: Float, boundary: Float) {
        val d = value - boundary
        armed = abs(d) >= rearmDistance
        last = d
    }

    /** Feeds the next value. Returns true when the detent haptic should fire. */
    fun update(value: Float, boundary: Float): Boolean {
        val d = value - boundary
        val prev = last
        last = d
        val dist = abs(d)
        if (!armed) {
            if (dist >= rearmDistance) armed = true
            return false
        }
        if (prev.isNaN()) return false
        val crossed = prev != 0f && (d == 0f || sign(d) != sign(prev))
        val approaching = dist <= fireDistance && dist < abs(prev)
        if (crossed || approaching) {
            armed = false
            return true
        }
        return false
    }
}
