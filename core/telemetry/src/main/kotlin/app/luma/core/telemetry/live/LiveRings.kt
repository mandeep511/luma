package app.luma.core.telemetry.live

import app.luma.core.telemetry.Cells
import app.luma.core.telemetry.Level
import java.util.concurrent.atomic.AtomicLongArray

/**
 * In-memory live rings (telemetry.md section 8.1). Not persisted below Debug. Both rings are
 * single-writer and allocation-free on the write path; readers copy into caller-owned buffers and
 * tolerate a torn record at the overwrite edge (a ribbon bar, never a crash).
 */
object LiveRings {
    /** The last 600 frames, 8 B each. Written on `luma-signals`. */
    @JvmField val frames = FrameRing(FrameRing.CAPACITY)

    /** The last 2,048 ML quanta, 24 B each. Written on the Conductor (in the `:ml` process). */
    @JvmField val lanes = LaneRing(LaneRing.CAPACITY)
}

/**
 * Ring of `(totalUs, overrunUs, UiContext)` packed in one long: `ctx(16) shl 48 | overrunUs(24) shl
 * 24 | totalUs(24)`. Both times saturate at 16.7 s.
 */
class FrameRing(val capacity: Int) {
    private val data = AtomicLongArray(capacity)
    @Volatile private var head = 0L

    /** Total frames ever recorded (monotonic). */
    val written: Long
        get() = head

    /** Single writer (the frame listener). Zero allocation. */
    fun record(totalUs: Long, overrunUs: Long, uiContext: Int) {
        val h = head
        data.lazySet(
            (h % capacity).toInt(),
            ((uiContext.toLong() and 0xFFFF) shl 48) or
                (clamp24(overrunUs) shl 24) or
                clamp24(totalUs),
        )
        head = h + 1
    }

    /**
     * Copies up to [out].size newest frames, oldest first, and returns how many were copied. Read
     * `written` first if you need a sequence number for change detection.
     */
    fun copyLatest(out: LongArray): Int {
        val h = head
        val n = minOf(h, capacity.toLong(), out.size.toLong()).toInt()
        val start = h - n
        for (i in 0 until n) out[i] = data.get(((start + i) % capacity).toInt())
        return n
    }

    fun clear() {
        head = 0L
    }

    companion object {
        const val CAPACITY = 600

        @JvmStatic fun totalUs(packed: Long): Int = (packed and 0xFF_FFFF).toInt()

        @JvmStatic fun overrunUs(packed: Long): Int = ((packed ushr 24) and 0xFF_FFFF).toInt()

        @JvmStatic fun screen(packed: Long): Int = ((packed ushr 56) and 0xFF).toInt()

        @JvmStatic fun mode(packed: Long): Int = ((packed ushr 48) and 0xFF).toInt()

        private fun clamp24(v: Long): Long =
            if (v < 0L) 0L else if (v > 0xFF_FFFFL) 0xFF_FFFFL else v
    }
}

/**
 * One ML quantum: three longs (24 B).
 * - `w0`: start, `System.nanoTime()` nanoseconds
 * - `w1`: `batch(16) shl 48 | slot(8) shl 40 | class(4) shl 36 | lane(4) shl 32 | durUs(32)`
 * - `w2`: job id (the correlation key shared with Perfetto and sampled events)
 */
class LaneRing(val capacity: Int) {
    private val data = AtomicLongArray(capacity * 3)
    @Volatile private var head = 0L

    /** Sequence number of the next record to be written. */
    val nextSeq: Long
        get() = head

    /** Single writer (the Conductor). Gated at Full so Basic keeps the ring cold. */
    fun record(
        startNanos: Long,
        durUs: Long,
        lane: Int,
        cls: Int,
        slot: Int,
        batch: Int,
        jobId: Long,
    ) {
        if (Cells.level < Level.FULL) return
        val h = head
        val o = ((h % capacity).toInt()) * 3
        data.lazySet(o, startNanos)
        data.lazySet(
            o + 1,
            ((batch.toLong() and 0xFFFF) shl 48) or
                ((slot.toLong() and 0xFF) shl 40) or
                ((cls.toLong() and 0xF) shl 36) or
                ((lane.toLong() and 0xF) shl 32) or
                (durUs.coerceIn(0L, 0xFFFF_FFFFL)),
        )
        data.lazySet(o + 2, jobId)
        head = h + 1
    }

    /**
     * Copies records with sequence >= [sinceSeq] (at most `out.size / 3`) into [out] as triples and
     * returns how many. Lapped records are skipped: the first copied record is `max(sinceSeq,
     * nextSeq - capacity)`. [LaneBatch.firstSeq] reports where the copy began.
     */
    fun readSince(sinceSeq: Long, out: LaneBatch): Int {
        val h = head
        var from = maxOf(sinceSeq, h - capacity)
        if (from > h) from = h
        val n = minOf(h - from, (out.words.size / 3).toLong()).toInt()
        for (i in 0 until n) {
            val o = (((from + i) % capacity).toInt()) * 3
            out.words[i * 3] = data.get(o)
            out.words[i * 3 + 1] = data.get(o + 1)
            out.words[i * 3 + 2] = data.get(o + 2)
        }
        out.count = n
        out.firstSeq = from
        out.nextSeq = from + n
        return n
    }

    fun clear() {
        head = 0L
    }

    companion object {
        const val CAPACITY = 2048

        @JvmStatic fun durUs(w1: Long): Long = w1 and 0xFFFF_FFFFL

        @JvmStatic fun lane(w1: Long): Int = ((w1 ushr 32) and 0xF).toInt()

        @JvmStatic fun cls(w1: Long): Int = ((w1 ushr 36) and 0xF).toInt()

        @JvmStatic fun slot(w1: Long): Int = ((w1 ushr 40) and 0xFF).toInt()

        @JvmStatic fun batch(w1: Long): Int = ((w1 ushr 48) and 0xFFFF).toInt()
    }
}

/** Reusable copy buffer for lane records. Allocate once per consumer. */
class LaneBatch(maxRecords: Int = LaneRing.CAPACITY) {
    @JvmField val words = LongArray(maxRecords * 3)
    @JvmField var count = 0
    @JvmField var firstSeq = 0L
    @JvmField var nextSeq = 0L

    /** False when the `:ml` process is not reachable (timeline greys, section 8). */
    @JvmField var alive = true

    fun start(i: Int): Long = words[i * 3]

    fun w1(i: Int): Long = words[i * 3 + 1]

    fun jobId(i: Int): Long = words[i * 3 + 2]
}

/**
 * Where Diagnostics pulls lane records from: a delta since the last sequence number, at most 4 Hz
 * and only while the ML tab is visible (diagnostics.md section 7 rule 4). The `:core:ml` client
 * implements this over the existing binder; the default reads the local ring.
 */
fun interface LaneSource {
    /** Fills [batch]; sets `alive = false` and `count = 0` when `:ml` is unreachable. */
    fun pull(sinceSeq: Long, batch: LaneBatch)

    companion object {
        val Local = LaneSource { since, batch ->
            batch.alive = true
            LiveRings.lanes.readSince(since, batch)
        }
    }
}
