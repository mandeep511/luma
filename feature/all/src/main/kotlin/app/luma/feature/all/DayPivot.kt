package app.luma.feature.all

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.model.TimelineLayout

/**
 * A day taken as one object: the header is its handle, and its photos are in the selection as a
 * unit. The ids are the membership (so nothing forks the id-based [SelectionState]); the ordinal
 * span is only the day's *address* in the layout the header was under, kept so a relayout can tell
 * that the span no longer means anything. There is no separate count: the ids are the count.
 *
 * [ids] are in timeline order: `ids[i]` is media ordinal `startOrdinal + i`.
 */
class DayHold(
    val day: Int,
    val startOrdinal: Int,
    val ids: LongArray,
    /** The catalog snapshot [startOrdinal] describes. A different snapshot invalidates the span. */
    val snapshotSeq: Long,
) {
    /** Whether this day's handle covers [id]. */
    fun has(id: Long): Boolean {
        for (v in ids) if (v == id) return true
        return false
    }
}

/** How much of the day under the header is selected. */
enum class DayState {
    None,
    Partial,
    Full,
}

/** The fractional rail interval one held day occupies, newest layout at the time of reading. */
internal fun heldDaySpan(layout: TimelineLayout, hold: DayHold): ClosedFloatingPointRange<Float>? {
    if (layout.dayCount == 0) return null
    val index = layout.dayIndexForDay(hold.day)
    if (index !in 0 until layout.dayCount || layout.day(index) != hold.day) return null
    val last = (layout.itemCount + AllViewModel.FIRST_TIMELINE_INDEX - 1).coerceAtLeast(1)
    val first = layout.mediaStart(index)
    val from = (AllViewModel.FIRST_TIMELINE_INDEX + first).toFloat() / last
    val to = (AllViewModel.FIRST_TIMELINE_INDEX + first + layout.count(index) - 1).toFloat() / last
    return from..to
}

/** The fractional rail intervals of every held day, newest layout at the time of reading. */
internal fun heldDaySpans(
    layout: TimelineLayout,
    selection: SelectionState,
): List<ClosedFloatingPointRange<Float>> {
    val holds = selection.holds
    if (holds.isEmpty() || layout.dayCount == 0) return emptyList()
    var out: MutableList<ClosedFloatingPointRange<Float>>? = null
    for (hold in holds) {
        val span = heldDaySpan(layout, hold) ?: continue
        (out ?: ArrayList<ClosedFloatingPointRange<Float>>(holds.size).also { out = it }).add(span)
    }
    return out ?: emptyList()
}

/**
 * The ordinal window a sweep should cover for [hold], or null when the layout has moved past the
 * snapshot the hold was resolved against: the ids stay exact, but their address is gone, so the
 * wave has nowhere to travel and the tiles simply settle.
 */
internal fun DayHold.sweepStart(layout: TimelineLayout): Int? =
    if (layout.snapshotSeq == snapshotSeq) startOrdinal else null

/**
 * The one motion a day pivot has: a single progress shared by every cell of the day, so a whole day
 * joins or leaves the selection in one 160 ms sweep instead of a pop of independent springs.
 *
 * Each cell draws its own slice of that clock: cell `i` of `rows` fills during its own window of
 * the progress, top-down when taking ([rise]) and bottom-up when dropping, so the day returns
 * toward its date. All values reach the target at `progress == 1`, which is where the tile hands
 * back to its own settlement spring.
 *
 * Recomposition: [progress] and [running] are read in the tiles' draw phase, so a sweep invalidates
 * draw only. Nothing here restructures the list, animates a layout property, or starts per-item
 * effects.
 */
@Stable
internal class DaySweep {
    /** 0..1 shared clock. Read in draw; written only by the screen's one sweep coroutine. */
    var progress by mutableFloatStateOf(1f)

    /** True while a sweep owns its cells' rings. Read in draw. */
    var running by mutableStateOf(false)
        private set

    /** True while the running sweep is taking a day (rings come on), false while dropping one. */
    val rising: Boolean
        get() = rise

    private var start = 0
    private var count = 0
    private var columns = 1
    private var rows = 1
    private var rise = true

    /** One flag per ordinal in the span: only cells whose membership changed take part. */
    private var changed: BooleanArray = EMPTY_FLAGS

    /**
     * Starts a sweep over ordinals `[startOrdinal, startOrdinal + count)`. [changedOrdinals] are
     * the cells whose selection answer actually changed; a photo that was already selected (the one
     * the long press took, say) keeps its ring instead of blinking out and back in.
     */
    fun begin(
        startOrdinal: Int,
        count: Int,
        columns: Int,
        changedOrdinals: IntArray,
        rise: Boolean,
    ) {
        this.start = startOrdinal
        this.count = count.coerceAtLeast(0)
        this.columns = columns.coerceAtLeast(1)
        this.rows = ((this.count + this.columns - 1) / this.columns).coerceIn(1, MAX_SWEEP_ROWS)
        this.rise = rise
        changed = if (this.count == 0) EMPTY_FLAGS else BooleanArray(this.count)
        for (ordinal in changedOrdinals) {
            val i = ordinal - startOrdinal
            if (i in 0 until this.count) changed[i] = true
        }
        progress = 0f
        running = this.count > 0
    }

    /** The sweep reached its end: every cell is exactly at its target. */
    fun finish() {
        running = false
        progress = 1f
    }

    /** The selection moved on (mode left, a new hold): stop drawing the old wave at once. */
    fun cancel() {
        running = false
        progress = 1f
    }

    /**
     * The ring value this tile should draw (0..1), or [Float.NaN] when the tile keeps its own
     * settlement spring. Read in draw: it allocates nothing and touches only snapshot floats.
     */
    fun valueFor(ordinal: Int): Float {
        if (!running) return Float.NaN
        val i = ordinal - start
        if (i < 0 || i >= count || !changed[i]) return Float.NaN
        val row = (i / columns).coerceAtMost(rows - 1)
        return dayWave(progress, row, rows, rise)
    }

    private companion object {
        val EMPTY_FLAGS = BooleanArray(0)
    }
}

/**
 * One row's value at [progress]. Taking a day sweeps down from its header; dropping it sweeps back
 * up, so the day visibly returns to its date. Pure, so the timing is testable without a frame
 * clock.
 */
internal fun dayWave(progress: Float, row: Int, rows: Int, rise: Boolean): Float {
    if (rows <= 0) return if (rise) 1f else 0f
    val order = if (rise) row else rows - 1 - row
    val wave = (progress * (rows + 1) - order).coerceIn(0f, 1f)
    return if (rise) wave else 1f - wave
}

/** The ordinal flags of the cells whose answer changed, for [DaySweep.begin]. */
internal fun changedOrdinals(
    start: Int,
    ids: LongArray,
    isSelected: (Long) -> Boolean,
    want: Boolean,
): IntArray {
    var n = 0
    val flags = BooleanArray(ids.size)
    for (i in ids.indices) {
        if (isSelected(ids[i]) != want) {
            flags[i] = true
            n++
        }
    }
    if (n == 0) return EMPTY_ORDINALS
    val out = IntArray(n)
    var at = 0
    for (i in ids.indices) if (flags[i]) out[at++] = start + i
    return out
}

private val EMPTY_ORDINALS = IntArray(0)

/**
 * The widest sweep still reads as a wave: a day taller than this (a screenshot dump) fills the rows
 * past the cap together rather than pretending to sweep a screen no one can see.
 */
private const val MAX_SWEEP_ROWS = 12
