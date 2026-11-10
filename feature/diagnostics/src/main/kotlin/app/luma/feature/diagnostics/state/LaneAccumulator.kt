package app.luma.feature.diagnostics.state

import app.luma.core.telemetry.live.LaneBatch
import app.luma.core.telemetry.live.LaneRing
import app.luma.core.telemetry.live.LaneSource

/**
 * Pulls lane records as a delta since the last sequence number (at most 4 Hz, only while the ML tab
 * is visible, diagnostics.md section 7 rule 4) and keeps the last [capacity] quanta. Single
 * threaded: owned by the controller's tick.
 */
class LaneAccumulator(
    private val source: LaneSource,
    private val capacity: Int = LaneRing.CAPACITY,
) {
    private val batch = LaneBatch(capacity)
    private val ring = LongArray(capacity * 3)
    private var head = 0L
    private var nextSeq = 0L

    var alive: Boolean = true
        private set

    /** Pulls new records. Returns the number appended. */
    fun pull(): Int {
        source.pull(nextSeq, batch)
        alive = batch.alive
        if (!alive) return 0
        // A lapped delta (or a restarted `:ml`, sequence went backwards) restarts the window.
        if (batch.nextSeq < nextSeq) {
            head = 0L
        }
        for (i in 0 until batch.count) {
            val o = ((head % capacity).toInt()) * 3
            ring[o] = batch.words[i * 3]
            ring[o + 1] = batch.words[i * 3 + 1]
            ring[o + 2] = batch.words[i * 3 + 2]
            head++
        }
        nextSeq = batch.nextSeq
        return batch.count
    }

    /**
     * Copies records that overlap `[nowNanos - windowNs, nowNanos]` into [out] (triples, oldest
     * first). Returns the record count. [out] must hold `capacity * 3` words.
     */
    fun window(nowNanos: Long, windowNs: Long, out: LongArray): Int {
        val total = minOf(head, capacity.toLong()).toInt()
        var n = 0
        val first = head - total
        for (k in 0 until total) {
            val o = (((first + k) % capacity).toInt()) * 3
            val start = ring[o]
            val end = start + LaneRing.durUs(ring[o + 1]) * 1_000L
            if (end < nowNanos - windowNs) continue
            if (start > nowNanos) continue
            out[n * 3] = start
            out[n * 3 + 1] = ring[o + 1]
            out[n * 3 + 2] = ring[o + 2]
            n++
        }
        return n
    }

    val recordCapacity: Int
        get() = capacity
}
