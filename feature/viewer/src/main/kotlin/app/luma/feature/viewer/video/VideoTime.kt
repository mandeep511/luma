package app.luma.feature.viewer.video

import kotlin.math.roundToLong

/*
 * Pure playback math for the video controls: time labels, rail position <-> milliseconds and the
 * scrub seek throttle. No Android types, so it is unit tested on the JVM.
 */

private const val MS_PER_SECOND = 1_000L
private const val SECONDS_PER_HOUR = 3_600L
private const val ONE_HOUR_MS = SECONDS_PER_HOUR * MS_PER_SECOND
private const val TEN_MINUTES_MS = 600L * MS_PER_SECOND

/** How often the elapsed-time text samples the player while playing (4 Hz, CLAUDE.md). */
internal const val TEXT_TICK_MS = 250L

/** Minimum spacing between seeks while scrubbing (~16 Hz; a decoder cannot show more). */
internal const val SCRUB_SEEK_INTERVAL_MS = 60L

/** Seek step for the TalkBack custom actions. */
internal const val ACCESSIBILITY_SEEK_STEP_MS = 10_000L

/**
 * Formats [positionMs] as `m:ss`, or `h:mm:ss` when the clip ([totalMs]) is an hour or longer, so
 * elapsed and total always share one pattern. Seconds are floored (a clip of 1:12.9 reads 1:12, and
 * so does its last frame). Built by hand: no `String.format` locale or regex work at 4 Hz.
 */
internal fun formatVideoTime(positionMs: Long, totalMs: Long): String {
    val seconds = positionMs.coerceAtLeast(0L) / MS_PER_SECOND
    val sb = StringBuilder(8)
    if (totalMs >= ONE_HOUR_MS) {
        sb.append(seconds / SECONDS_PER_HOUR).append(':')
        appendTwoDigits(sb, (seconds / 60) % 60)
    } else {
        sb.append(seconds / 60)
    }
    sb.append(':')
    appendTwoDigits(sb, seconds % 60)
    return sb.toString()
}

private fun appendTwoDigits(sb: StringBuilder, value: Long) {
    if (value < 10) sb.append('0')
    sb.append(value)
}

/**
 * The widest label any position of a clip of [totalMs] can produce, with every digit as `0`. With
 * tabular figures all digits share one advance, so measuring this once gives a fixed-width slot and
 * the controls never shift as numbers change ("0:09" -> "0:10", "9:59" -> "10:00").
 */
internal fun videoTimeTemplate(totalMs: Long): String =
    when {
        totalMs >= ONE_HOUR_MS -> {
            val hours = totalMs / ONE_HOUR_MS
            "0".repeat(hours.toString().length) + ":00:00"
        }
        totalMs >= TEN_MINUTES_MS -> "00:00"
        else -> "0:00"
    }

/** Played fraction of the clip in 0..1; 0 while the duration is unknown. */
internal fun progressFraction(positionMs: Long, durationMs: Long): Float =
    if (durationMs <= 0L) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

/** Position for a rail [fraction] (clamped to 0..1), rounded to the millisecond. */
internal fun fractionToPositionMs(fraction: Float, durationMs: Long): Long =
    if (durationMs <= 0L) 0L else (fraction.coerceIn(0f, 1f) * durationMs).roundToLong()

/**
 * Rail fraction under a pointer at [x] for a track starting at [trackStart] and [trackWidth] wide.
 * Outside the track clamps to the ends, so a drag past the edge pins to 0 or the end.
 */
internal fun railFraction(x: Float, trackStart: Float, trackWidth: Float): Float =
    if (trackWidth <= 0f) 0f else ((x - trackStart) / trackWidth).coerceIn(0f, 1f)

/** [positionMs] moved by [deltaMs], clamped to the clip. */
internal fun stepPosition(positionMs: Long, deltaMs: Long, durationMs: Long): Long =
    (positionMs + deltaMs).coerceIn(0L, durationMs.coerceAtLeast(0L))

/**
 * Decides which scrub positions become real seeks. A drag reports a position per input event (120+
 * Hz); seeking on each one queues decoder work the screen never shows. This lets at most one seek
 * through per [minIntervalMs] and drops repeats of the last target. The release always seeks
 * exactly (not throttled), see [ViewerPlaybackState.endScrub].
 */
internal class SeekThrottle(private val minIntervalMs: Long = SCRUB_SEEK_INTERVAL_MS) {
    private var lastSeekAt = NEVER
    private var lastTarget = NEVER

    /** True when a seek to [targetMs] at time [nowMs] (monotonic) should be issued. */
    fun shouldSeek(nowMs: Long, targetMs: Long): Boolean {
        if (targetMs == lastTarget) return false
        if (lastSeekAt != NEVER && nowMs - lastSeekAt < minIntervalMs) return false
        lastSeekAt = nowMs
        lastTarget = targetMs
        return true
    }

    fun reset() {
        lastSeekAt = NEVER
        lastTarget = NEVER
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE
    }
}
