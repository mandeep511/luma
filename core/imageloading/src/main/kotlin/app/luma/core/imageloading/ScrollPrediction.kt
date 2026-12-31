package app.luma.core.imageloading

import kotlin.math.abs
import kotlin.math.roundToInt

/** Per viewport. Estimate travel over a 160 ms decode horizon from row crossings.
 * No per-frame sampling, and no speculative work beyond the pipeline's 32-request cap.
 */
class ScrollPrediction(private val columns: Int, private val baseRows: Int = 2) {
    init { require(columns > 0 && baseRows in 1..6) }

    private var previous = -1
    private var timestamp = 0L
    private var direction = true
    private var rowsPerSecond = 0f
    private var pivot = 0
    private var span = 0

    fun reset() {
        previous = -1
        rowsPerSecond = 0f
        pivot = 0
    }

    fun sample(first: Int, forward: Boolean, nowNanos: Long = System.nanoTime()): Int {
        val elapsed = nowNanos - timestamp
        val delta = abs(first - previous)
        if (previous < 0 || forward != direction || elapsed > 450_000_000L ||
            elapsed <= 0L || delta > columns * 12
        ) {
            rowsPerSecond = 0f
        } else if (delta == 0) {
            return span
        } else {
            val rate = (delta * 1_000_000_000f / elapsed / columns).coerceAtMost(40f)
            rowsPerSecond = if (rowsPerSecond == 0f) rate else rowsPerSecond * 0.55f + rate * 0.45f
        }
        previous = first
        timestamp = nowNanos
        direction = forward
        val lead = (rowsPerSecond * 0.16f).roundToInt().coerceIn(0, 4)
        span = (columns.coerceAtMost(32) * (baseRows + lead).coerceAtMost(6)).coerceAtMost(32)
        pivot = (lead * columns).coerceAtMost((span - columns).coerceAtLeast(0))
        return span
    }

    /** Protect the immediate row, then prioritize the predicted landing row and fill gaps. */
    fun offset(slot: Int): Int {
        if (pivot <= columns || slot < columns || slot >= pivot + columns) return slot
        return if (slot < 2 * columns) pivot + slot - columns else slot - columns
    }
}
