package app.luma.core.telemetry.live

import app.luma.core.telemetry.BucketScheme
import app.luma.core.telemetry.Cells
import app.luma.core.telemetry.CounterBase
import app.luma.core.telemetry.GaugeBase
import app.luma.core.telemetry.HistogramBase
import app.luma.core.telemetry.HistogramData
import app.luma.core.telemetry.Metric
import app.luma.core.telemetry.Registry
import app.luma.core.telemetry.Series

/**
 * A copy of every cumulative cell at one instant. Cells are monotonic, so the difference of two
 * snapshots is exactly what was recorded between them (section 3.1). Allocate a few, reuse them.
 */
class LiveSnapshot(registry: Registry) {
    @JvmField internal val striped = LongArray(registry.stripedSlots)
    @JvmField internal val affine = LongArray(registry.affineSlots)

    /** `System.nanoTime()` of the capture; 0 when never captured. */
    var atNanos: Long = 0L
        internal set

    val isCaptured: Boolean
        get() = atNanos != 0L

    fun copyFrom(o: LiveSnapshot) {
        System.arraycopy(o.striped, 0, striped, 0, striped.size)
        System.arraycopy(o.affine, 0, affine, 0, affine.size)
        atNanos = o.atNanos
    }
}

/**
 * Read-only access to the in-memory aggregates for the Diagnostics Live range. Diagnostics reads,
 * it never records into what it displays (diagnostics.md section 7 rule 1). All queries run on the
 * caller's thread (an IO thread); they allocate, which is fine off the hot path.
 */
class LiveStats(private val registry: Registry) {
    private val bySeries =
        HashMap<String, Series>(registry.series.size * 2).also { m ->
            for (s in registry.series) m[s.key] = s
        }

    private val metricByName =
        HashMap<String, Metric>().also { m ->
            for (s in registry.series) m.putIfAbsent(s.metric.fullName, s.metric)
        }

    /** Series keys, e.g. `thumb.lookup{Memory}`. */
    val keys: Set<String>
        get() = bySeries.keys

    fun newSnapshot(): LiveSnapshot = LiveSnapshot(registry)

    /** Copies the current cumulative cells into [into]. About 10k longs: sub-100 microseconds. */
    fun capture(into: LiveSnapshot) {
        Cells.snapshotStriped(into.striped)
        Cells.snapshotAffine(into.affine)
        into.atNanos = System.nanoTime()
    }

    fun hasSeries(key: String): Boolean = bySeries.containsKey(key)

    /** Counter delta between [older] and [newer]; with `older == null` the lifetime total. */
    fun counter(key: String, newer: LiveSnapshot, older: LiveSnapshot? = null): Long {
        val s = bySeries[key] ?: return 0L
        val m = s.metric as? CounterBase ?: return 0L
        val cur = cells(newer, m)
        val prev = older?.let { cells(it, m) }
        val i = s.slotIndex()
        return cur[i] - (prev?.get(i) ?: 0L)
    }

    /** Sum of counter deltas of every series of metric [fullName] whose label list matches. */
    fun counterSum(
        fullName: String,
        newer: LiveSnapshot,
        older: LiveSnapshot?,
        filter: (List<String>) -> Boolean = { true },
    ): Long {
        var sum = 0L
        for (s in registry.series) {
            if (s.metric.fullName != fullName || !filter(s.labels)) continue
            sum += counter(s.key, newer, older)
        }
        return sum
    }

    /** Histogram of what was recorded between [older] and [newer] (exact bucket subtraction). */
    fun histogram(key: String, newer: LiveSnapshot, older: LiveSnapshot? = null): HistogramData? {
        val s = bySeries[key] ?: return null
        val h = s.metric as? HistogramBase ?: return null
        return histogramOf(s, h, newer, older)
    }

    /**
     * Bucket-wise sum of every series of histogram metric [fullName] passing [filter]: the exact
     * merge the rollups use, so "all screens, scroll mode" is one call.
     */
    fun histogramMerged(
        fullName: String,
        newer: LiveSnapshot,
        older: LiveSnapshot?,
        filter: (List<String>) -> Boolean = { true },
    ): HistogramData? {
        val m = metricByName[fullName] as? HistogramBase ?: return null
        val counts = java.util.TreeMap<Int, Long>()
        var sum = 0L
        for (s in registry.series) {
            if (s.metric !== m || !filter(s.labels)) continue
            val d = histogramOf(s, m, newer, older) ?: continue
            for (i in d.buckets.indices) counts.merge(d.buckets[i], d.counts[i], Long::plus)
            sum += d.sum
        }
        return HistogramData(m.scheme, counts.keys.toIntArray(), counts.values.toLongArray(), sum)
    }

    /** Latest pushed or pulled gauge value, or null when never set. */
    fun gauge(key: String): Long? {
        val s = bySeries[key] ?: return null
        val g = s.metric as? GaugeBase ?: return null
        val src = g.sources.get(s.index)
        if (src != null) return src.read()
        val v = Cells.gaugeLast.get(g.base + s.index)
        return if (v == Long.MIN_VALUE) null else v
    }

    fun scheme(fullName: String): BucketScheme? = (metricByName[fullName] as? HistogramBase)?.scheme

    private fun histogramOf(
        s: Series,
        h: HistogramBase,
        newer: LiveSnapshot,
        older: LiveSnapshot?,
    ): HistogramData {
        val cur = cells(newer, h)
        val prev = older?.let { cells(it, h) }
        val base = s.slotIndex()
        var nz = 0
        for (b in 0 until h.scheme.size) if (cur[base + b] - (prev?.get(base + b) ?: 0L) > 0L) nz++
        val idx = IntArray(nz)
        val cnt = LongArray(nz)
        var k = 0
        for (b in 0 until h.scheme.size) {
            val d = cur[base + b] - (prev?.get(base + b) ?: 0L)
            if (d > 0L) {
                idx[k] = b
                cnt[k] = d
                k++
            }
        }
        val sum = cur[base + h.scheme.size] - (prev?.get(base + h.scheme.size) ?: 0L)
        return HistogramData(h.scheme, idx, cnt, sum)
    }

    private fun cells(snap: LiveSnapshot, m: Metric): LongArray =
        if (m.affine) snap.affine else snap.striped

    private fun Series.slotIndex(): Int = slot
}

/**
 * Two rotating baselines, so the Live range always reads "the last 30 to 60 seconds" without
 * keeping a snapshot per second (a snapshot is ~80 KB, so a minute of them would be megabytes).
 */
class LiveWindow(private val stats: LiveStats, private val spanNanos: Long = 30_000_000_000L) {
    val now: LiveSnapshot = stats.newSnapshot()
    private var a: LiveSnapshot = stats.newSnapshot()
    private var b: LiveSnapshot = stats.newSnapshot()

    /** The baseline to subtract for "recent" (older than [spanNanos] once available), or null. */
    var baseline: LiveSnapshot? = null
        private set

    /** Call from the Diagnostics ticker (1 Hz is plenty). Allocation-free after construction. */
    fun tick() {
        stats.capture(now)
        if (!a.isCaptured) {
            a.copyFrom(now)
            baseline = null
            return
        }
        // a is the older baseline, b the newer. Rotate when b has aged a full span.
        if (!b.isCaptured) {
            if (now.atNanos - a.atNanos >= spanNanos) b.copyFrom(now)
        } else if (now.atNanos - b.atNanos >= spanNanos) {
            val t = a
            a = b
            b = t
            b.copyFrom(now)
        }
        baseline = a
    }
}
