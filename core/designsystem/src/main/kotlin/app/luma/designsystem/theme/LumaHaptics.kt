package app.luma.designsystem.theme

import android.annotation.SuppressLint
import android.os.Build
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Stable

/** Haptic moments in Luma. Few, quiet, and never one per row or per frame. */
enum class LumaHapticEvent {
    /** Finger acquires the date rail and scrub mode begins. */
    ScrubEnter,
    /** Scrub crosses a month boundary (rate limited). */
    MonthCross,
    /** Scrub crosses a year boundary (rate limited, slightly firmer). */
    YearCross,
    /** Straighten dial or adjustment slider lands on its 0 / neutral detent. */
    Detent,
    /** Long press enters selection mode. */
    SelectionStart,
    /** A tile or item toggles on or off in selection mode. */
    SelectionOn,
    SelectionOff,
    /** Switch toggled. */
    ToggleOn,
    ToggleOff,
    /** An action committed (move done, item added). */
    Confirm,
    /** A gesture was refused (e.g. can't drop here). */
    Reject,
}

/**
 * Maps [LumaHapticEvent] to [HapticFeedbackConstants], picking the best constant per API level.
 * [View.performHapticFeedback] already honours the system "touch feedback" setting; [enabled] adds
 * Luma's own off switch. Turning haptics off never removes function (spec).
 *
 * Not thread-safe; call from the main thread (gesture callbacks are).
 */
@Stable
class LumaHaptics(
    val enabled: Boolean = true,
    private val minIntervalMillis: Long = 80L,
) {
    private val lastFire = LongArray(LumaHapticEvent.entries.size)

    fun perform(view: View, event: LumaHapticEvent) {
        if (!enabled) return
        if (event.isRateLimited()) {
            val now = SystemClock.uptimeMillis()
            val i = event.ordinal
            if (now - lastFire[i] < minIntervalMillis) return
            lastFire[i] = now
        }
        view.performHapticFeedback(constantFor(event))
    }

    private fun LumaHapticEvent.isRateLimited() =
        this == LumaHapticEvent.MonthCross ||
            this == LumaHapticEvent.YearCross ||
            this == LumaHapticEvent.Detent

    companion object {
        val Disabled = LumaHaptics(enabled = false)

        // Constants passed to api34() are compile-time ints, only used when SDK_INT >= 34.
        @SuppressLint("InlinedApi")
        fun constantFor(event: LumaHapticEvent): Int =
            when (event) {
                LumaHapticEvent.ScrubEnter -> scrubEnter()
                LumaHapticEvent.MonthCross -> api34(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
                LumaHapticEvent.YearCross,
                LumaHapticEvent.Detent -> api34(HapticFeedbackConstants.SEGMENT_TICK)
                LumaHapticEvent.SelectionStart -> HapticFeedbackConstants.LONG_PRESS
                LumaHapticEvent.SelectionOn,
                LumaHapticEvent.ToggleOn -> api34(HapticFeedbackConstants.TOGGLE_ON)
                LumaHapticEvent.SelectionOff,
                LumaHapticEvent.ToggleOff -> api34(HapticFeedbackConstants.TOGGLE_OFF)
                LumaHapticEvent.Confirm ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                        HapticFeedbackConstants.CONFIRM
                    else HapticFeedbackConstants.CONTEXT_CLICK
                LumaHapticEvent.Reject ->
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                        HapticFeedbackConstants.REJECT
                    else HapticFeedbackConstants.LONG_PRESS
            }

        private fun scrubEnter(): Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.GESTURE_START
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            }

        /** [constant] on API 34+, a light clock tick before that. */
        private fun api34(constant: Int): Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) constant
            else HapticFeedbackConstants.CLOCK_TICK
    }
}
