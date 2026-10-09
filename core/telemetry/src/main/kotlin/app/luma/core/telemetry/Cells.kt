package app.luma.core.telemetry

import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicLongArray
import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * A thread owned by telemetry's [TelemetryThreadFactory]. It carries its own stripe, so its records
 * are single-writer (`lazySet`, no read-modify-write). A thread that is not a `TelemetryThread`
 * falls back to the two shared stripes.
 */
open class TelemetryThread(target: Runnable?, name: String) : Thread(target, name) {
    @JvmField internal var stripe: AtomicLongArray? = null
    @JvmField internal var stripeTried: Boolean = false
}

/** Creates [TelemetryThread]s (image decode lanes, ML Conductor, `luma-signals`, the flusher). */
class TelemetryThreadFactory(
    private val prefix: String,
    private val priority: Int = Thread.NORM_PRIORITY,
) : ThreadFactory {
    private val n = AtomicInteger()

    override fun newThread(r: Runnable): Thread =
        TelemetryThread(r, "$prefix-${n.getAndIncrement()}").also { it.priority = priority }
}

/**
 * The hot path (section 3). All state is static so call sites are one `getstatic` away and
 * everything is final and small enough to inline.
 *
 * - Every cell is a monotonic cumulative `Long`; writers only add; nothing ever resets one.
 * - Main and owned threads write their own stripe with `lazySet(get + n)`; any other thread uses
 *   one of two shared stripes with `getAndAdd`.
 * - Affine metrics have one writer and live in a single un-striped region.
 */
@PublishedApi
internal object Cells {
    /** Runtime level; plain read, changes are rare and eventually visible. */
    @JvmField var level: Int = Level.OFF

    @JvmField var mainThread: Thread? = null
    @JvmField var main: AtomicLongArray = AtomicLongArray(0)
    @JvmField var shared0: AtomicLongArray = AtomicLongArray(0)
    @JvmField var shared1: AtomicLongArray = AtomicLongArray(0)
    @JvmField var affine: AtomicLongArray = AtomicLongArray(0)
    @JvmField var gaugeLast: AtomicLongArray = AtomicLongArray(0)
    @JvmField var gaugeMax: AtomicLongArray = AtomicLongArray(0)

    const val MAX_OWNED_STRIPES = 14
    private var stripedSlots = 0
    private var owned = AtomicReferenceArray<AtomicLongArray>(MAX_OWNED_STRIPES)
    private val ownedCount = AtomicInteger()

    @JvmField var ring: EventRing = EventRing(2)
    @JvmField var eventRate: AtomicIntegerArray = AtomicIntegerArray(0)
    @JvmField var registry: Registry? = null

    const val PROTECTED_EVENTS_PER_WINDOW = 50

    @Synchronized
    fun install(r: Registry, config: TelemetryConfig) {
        level = Level.OFF
        registry = r
        stripedSlots = r.stripedSlots
        mainThread = config.mainThread
        main = AtomicLongArray(r.stripedSlots)
        shared0 = AtomicLongArray(r.stripedSlots)
        shared1 = AtomicLongArray(r.stripedSlots)
        owned = AtomicReferenceArray(MAX_OWNED_STRIPES)
        ownedCount.set(0)
        affine = AtomicLongArray(r.affineSlots)
        gaugeLast = AtomicLongArray(r.gaugeSlots).also { fillMin(it) }
        gaugeMax = AtomicLongArray(r.gaugeSlots).also { fillMin(it) }
        ring = EventRing(config.ringCapacity)
        eventRate = AtomicIntegerArray(r.events.size)
        level = config.level.coerceIn(Level.OFF, TelemetryBuild.MAX_LEVEL)
        // Count what the freeze rejected, now that the recorder exists.
        if (r.rejected > 0) TelemetryStats.seriesOverflow.add(r.rejected.toLong())
    }

    @Synchronized
    fun uninstall() {
        level = Level.OFF
        registry = null
    }

    private fun fillMin(a: AtomicLongArray) {
        for (i in 0 until a.length()) a.set(i, Long.MIN_VALUE)
    }

    // ---- striped writes -------------------------------------------------------------------------

    /** The calling thread's single-writer stripe, or null when it must use a shared one. */
    @JvmStatic
    private fun ownStripe(t: Thread): AtomicLongArray? {
        if (t === mainThread) return main
        if (t is TelemetryThread) {
            val s = t.stripe
            if (s != null) return s
            if (!t.stripeTried) return acquire(t)
        }
        return null
    }

    private fun acquire(t: TelemetryThread): AtomicLongArray? {
        t.stripeTried = true
        val i = ownedCount.getAndIncrement()
        if (i >= MAX_OWNED_STRIPES) return null
        val s = AtomicLongArray(stripedSlots) // one-time allocation on the owning thread
        owned.set(i, s)
        t.stripe = s
        return s
    }

    @JvmStatic
    fun addStriped(slot: Int, n: Long) {
        val t = Thread.currentThread()
        val s = ownStripe(t)
        if (s != null) s.lazySet(slot, s.get(slot) + n) else sharedFor(t).getAndAdd(slot, n)
    }

    @JvmStatic
    fun addStriped2(a: Int, na: Long, b: Int, nb: Long) {
        val t = Thread.currentThread()
        val s = ownStripe(t)
        if (s != null) {
            s.lazySet(a, s.get(a) + na)
            s.lazySet(b, s.get(b) + nb)
        } else {
            val sh = sharedFor(t)
            sh.getAndAdd(a, na)
            sh.getAndAdd(b, nb)
        }
    }

    private fun sharedFor(t: Thread): AtomicLongArray =
        if ((t.id and 1L) == 0L) shared0 else shared1

    // ---- affine writes (single writer by contract) ---------------------------------------------

    @JvmStatic
    fun addAffine(slot: Int, n: Long) {
        val c = affine
        c.lazySet(slot, c.get(slot) + n)
    }

    @JvmStatic
    fun addAffine2(a: Int, na: Long, b: Int, nb: Long) {
        val c = affine
        c.lazySet(a, c.get(a) + na)
        c.lazySet(b, c.get(b) + nb)
    }

    // ---- gauges ---------------------------------------------------------------------------------

    @JvmStatic
    fun gaugeSet(slot: Int, v: Long) {
        gaugeLast.lazySet(slot, v)
        if (v > gaugeMax.get(slot)) gaugeMax.set(slot, v)
    }

    // ---- events ---------------------------------------------------------------------------------

    @JvmStatic
    fun emit(e: Event, packed: Long, a: Long, b: Long) {
        val idx = e.base
        if (idx < 0) return
        if (e.isProtected && eventRate.incrementAndGet(idx) > PROTECTED_EVENTS_PER_WINDOW) {
            TelemetryStats.eventsDropped.inc()
            return
        }
        if (!ring.emit(idx, packed, a, b, System.nanoTime())) TelemetryStats.eventsDropped.inc()
    }

    // ---- snapshots (flusher side) ---------------------------------------------------------------

    /** Sums every stripe into [out]. Each cell is monotonic, so the sum never decreases. */
    fun snapshotStriped(out: LongArray) {
        java.util.Arrays.fill(out, 0L)
        addInto(out, main)
        addInto(out, shared0)
        addInto(out, shared1)
        val n = minOf(ownedCount.get(), MAX_OWNED_STRIPES)
        for (i in 0 until n) owned.get(i)?.let { addInto(out, it) }
    }

    fun snapshotAffine(out: LongArray) {
        val c = affine
        for (i in 0 until minOf(out.size, c.length())) out[i] = c.get(i)
    }

    private fun addInto(out: LongArray, cells: AtomicLongArray) {
        val n = minOf(out.size, cells.length())
        for (i in 0 until n) out[i] += cells.get(i)
    }
}

/** Fixed-capacity MPSC ring of 4-long records (section 3.4). Writers never wait or block. */
class EventRing(requested: Int) {
    private val capacity = maxOf(2, Integer.highestOneBit(maxOf(1, requested - 1)) * 2)
    private val mask = (capacity - 1).toLong()
    private val data = AtomicLongArray(capacity * 4)
    private val published = AtomicLongArray(capacity)
    private val head = java.util.concurrent.atomic.AtomicLong()
    @Volatile private var tail = 0L

    fun interface Sink {
        fun accept(tsNanos: Long, defIndex: Int, packed: Long, a: Long, b: Long)
    }

    /** False (event dropped) when the ring is full; the caller counts it. */
    fun emit(def: Int, packed: Long, a: Long, b: Long, tsNanos: Long): Boolean {
        while (true) {
            val h = head.get()
            if (h - tail >= capacity) return false
            if (head.compareAndSet(h, h + 1)) {
                val slot = (h and mask).toInt()
                val o = slot * 4
                data.lazySet(o, tsNanos)
                data.lazySet(o + 1, (def.toLong() shl 48) or (packed and PACKED_MASK))
                data.lazySet(o + 2, a)
                data.lazySet(o + 3, b)
                published.set(slot, h + 1) // release: the record is complete
                return true
            }
        }
    }

    /** Single reader. Stops at the first record whose writer has not published yet. */
    fun drain(sink: Sink): Int {
        var t = tail
        val h = head.get()
        var n = 0
        while (t < h) {
            val slot = (t and mask).toInt()
            if (published.get(slot) != t + 1) break
            val o = slot * 4
            val hdr = data.get(o + 1)
            sink.accept(
                data.get(o),
                (hdr ushr 48).toInt(),
                hdr and PACKED_MASK,
                data.get(o + 2),
                data.get(o + 3),
            )
            t++
            n++
        }
        tail = t
        return n
    }

    companion object {
        const val DEFAULT_CAPACITY = 4096
        const val PACKED_MASK = 0xFFFF_FFFF_FFFFL
    }
}
