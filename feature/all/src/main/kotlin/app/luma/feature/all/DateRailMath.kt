package app.luma.feature.all

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure decisions behind the date rail's second generation. Kept out of the gesture so the parts
 * that are easy to get wrong can be pinned without a composition:
 *
 * - which time boundary (year or month) is legible under the finger;
 * - which label granularity the current speed can carry;
 * - how a finger sample becomes a stable smoothed speed;
 * - whether a release may settle onto a boundary.
 *
 * Nothing here allocates or reads Compose state.
 */

/** The boundary a deliberate rail drag can feel. [None] means the boundaries are too dense. */
internal enum class RailDetentLevel { Year, Month, None }

/** Bubble granularity: the year leads, the month explains it, the day confirms it. */
internal enum class RailLabelLevel { Year, Month, Day }

/** Index of the boundary nearest [fraction] in the ascending [fractions], or -1 when empty. */
internal fun nearestBoundaryIndex(fractions: FloatArray, fraction: Float): Int {
    if (fractions.isEmpty()) return -1
    var lo = 0
    var hi = fractions.size - 1
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (fractions[mid] < fraction) lo = mid + 1 else hi = mid
    }
    if (lo > 0 && abs(fractions[lo - 1] - fraction) <= abs(fractions[lo] - fraction)) return lo - 1
    return lo
}

/**
 * Local gap around [index] as a share of the whole rail. A single boundary owns the whole track;
 * ends use their one-sided gap.
 */
internal fun localSpacing(fractions: FloatArray, index: Int): Float {
    if (fractions.isEmpty() || index !in fractions.indices) return 1f
    if (fractions.size == 1) return 1f
    val before =
        if (index > 0) fractions[index] - fractions[index - 1]
        else Float.MAX_VALUE
    val after =
        if (index < fractions.size - 1) fractions[index + 1] - fractions[index]
        else Float.MAX_VALUE
    return min(before, after).coerceIn(0f, 1f)
}

/**
 * The finest boundary whose neighbours are at least [minSpacingPx] apart *under the finger*. Months
 * in a large library are only a few pixels apart, so they stop being detentable; years remain.
 */
internal fun railDetentLevel(
    fingerFraction: Float,
    monthFractions: FloatArray,
    yearFractions: FloatArray,
    trackPx: Float,
    minSpacingPx: Float,
): RailDetentLevel {
    if (trackPx <= 0f) return RailDetentLevel.None
    val month = nearestBoundaryIndex(monthFractions, fingerFraction)
    if (month >= 0) {
        val spacing = localSpacing(monthFractions, month) * trackPx
        if (spacing >= minSpacingPx) return RailDetentLevel.Month
    }
    val year = nearestBoundaryIndex(yearFractions, fingerFraction)
    if (year >= 0) {
        val spacing = localSpacing(yearFractions, year) * trackPx
        if (spacing >= minSpacingPx) return RailDetentLevel.Year
    }
    return RailDetentLevel.None
}

/**
 * Fraction of the chosen boundary nearest [fingerFraction], or the finger itself when [level] is
 * [RailDetentLevel.None].
 */
internal fun detentBoundary(
    fingerFraction: Float,
    level: RailDetentLevel,
    monthFractions: FloatArray,
    yearFractions: FloatArray,
): Float {
    val fractions =
        when (level) {
            RailDetentLevel.Month -> monthFractions
            RailDetentLevel.Year -> yearFractions
            RailDetentLevel.None -> return fingerFraction
        }
    val index = nearestBoundaryIndex(fractions, fingerFraction)
    return if (index >= 0) fractions[index] else fingerFraction
}

/**
 * How far the thumb travelled from the detent boundary before release, in rail fractions. Callers
 * convert it to grid rows only when they know the density; this keeps the rule testable.
 */
internal fun detentDistance(fingerFraction: Float, boundaryFraction: Float): Float =
    abs(fingerFraction - boundaryFraction)

/**
 * Label granularity from smoothed finger speed: the day below 150 dp/s, the month below 700, the
 * year above (docs/design/motion.md section 3.4). Fast travel should only be allowed to say the
 * coarse fact; a slow drag earns the precise one.
 */
internal fun railLabelLevel(
    speedPxPerSec: Float,
    dayMaxPxPerSec: Float,
    monthMaxPxPerSec: Float,
): RailLabelLevel =
    when {
        speedPxPerSec >= monthMaxPxPerSec -> RailLabelLevel.Year
        speedPxPerSec >= dayMaxPxPerSec -> RailLabelLevel.Month
        else -> RailLabelLevel.Day
    }

/**
 * One-pole low-pass for finger speed, with a [timeConstantMillis] 60 ms default. A single jittery
 * sample can never flip the label or switch the detent off; a real direction change settles within
 * a few frames. Returns [previous] for a non-positive time step.
 */
internal fun lowPassSpeed(
    previous: Float,
    sample: Float,
    dtMillis: Float,
    timeConstantMillis: Float,
): Float {
    if (dtMillis <= 0f) return previous
    if (timeConstantMillis <= 0f) return sample
    val alpha = 1f - exp(-dtMillis / timeConstantMillis)
    return previous + (sample - previous) * alpha
}

/**
 * Release rule for a de-clicked detent: settle only when the detent was actually on, the finger is
 * still inside its window, and the content is close enough that the settle reads as finishing a
 * gesture rather than moving the library after the user let go.
 */
internal fun shouldSettleOnDetent(
    fingerFraction: Float,
    boundaryFraction: Float,
    trackPx: Float,
    halfWidthPx: Float,
    strength: Float,
    contentDistanceRows: Float,
    maxContentRows: Float,
): Boolean =
    strength > 0.5f &&
        detentDistance(fingerFraction, boundaryFraction) * trackPx <= halfWidthPx * 0.5f &&
        contentDistanceRows <= maxContentRows

/** Grid rows between two rail targets, given a fixed column count. */
internal fun rowsBetween(fromIndex: Int, toIndex: Int, columns: Int): Float {
    if (columns <= 0) return Float.MAX_VALUE
    return abs(toIndex - fromIndex).toFloat() / columns
}

/** Round the assisted fraction to a grid index, clamped to the real range. */
internal fun railIndexFor(fraction: Float, last: Int): Int =
    (fraction.coerceIn(0f, 1f) * last).roundToInt()
