package app.luma.feature.settings.ai

import app.luma.feature.settings.SettingsCopy
import kotlin.math.roundToInt

/**
 * Pure math and copy for the battery threshold (docs/design/settings.md section 2.3). Kept out of
 * the composable so it is unit-tested and so the control only recomposes on detent crossings.
 */
object BatteryMath {
    const val MIN = 20
    const val MAX = 90
    const val STEP = 10

    /** Values 30..80 between the ends: `progressBarRangeInfo(steps = 6)`. */
    const val STEPS = 6

    /** Nearest 10% detent in [MIN]..[MAX] for a fraction 0..1 of the battery body. */
    fun detentOf(fraction: Float): Int = snap(fraction * 100f)

    /** Nearest detent for a percent value. */
    fun snap(percent: Float): Int = ((percent / STEP).roundToInt() * STEP).coerceIn(MIN, MAX)

    fun fractionOf(percent: Int): Float = percent.coerceIn(0, 100) / 100f

    /**
     * The estimate line under the control. Null when nothing needs saying (control disabled, or
     * nothing left). [minutes] is the runtime's rough remaining time; null means there is no honest
     * estimate, so the copy does not invent one. [batteryPercent] and [charging] are null when the
     * runtime link is disconnected: an unknown charge is never shown as a real percentage.
     */
    fun estimate(
        threshold: Int,
        batteryPercent: Int?,
        charging: Boolean?,
        left: Int,
        minutes: Int?,
        hasCoverage: Boolean = left > 0,
    ): String? {
        if (!hasCoverage) return "Not indexed yet."
        if (left <= 0) return "Every photo is understood."
        val photos = SettingsCopy.count(left)
        val time = minutes?.let { SettingsCopy.duration(it) }
        return when {
            charging == true ->
                "Charging now, so it's working. $photos photos left" +
                    (time?.let { ", about $it." } ?: ".")
            batteryPercent == null -> "$photos photos left. Current charge is unknown."
            batteryPercent < threshold ->
                "Now $batteryPercent%, below $threshold%. $photos photos wait for a charger."
            time != null -> "Now $batteryPercent%. The last $photos photos finish in about $time."
            else ->
                "Now $batteryPercent%. The last $photos photos finish when your phone is idle."
        }
    }

    /**
     * Splits a sentence into its content part and its secondary rest ("…50%" / ", then waits…").
     */
    fun splitSentence(s: String): Pair<String, String> {
        val comma = s.indexOf(", ")
        val dot = s.indexOf(". ")
        val cut =
            when {
                comma >= 0 && (dot < 0 || comma < dot) -> comma
                dot >= 0 -> dot + 1
                else -> return s to ""
            }
        return s.substring(0, cut) to s.substring(cut)
    }
}
