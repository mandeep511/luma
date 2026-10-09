package app.luma.core.telemetry

import java.util.concurrent.atomic.AtomicReferenceArray

/**
 * Every instrument is a [Metric]: an immutable declaration plus two fields written once when the
 * registry freezes ([base] slot offset and [gate] effective level). Before the freeze `gate` is
 * `Int.MAX_VALUE`, so a record is dropped by the ordinary level check; there is no second branch.
 *
 * Record methods take enums only. There is no `String` parameter on any record path (principle T4).
 */
abstract class Metric
internal constructor(
    val group: String,
    val name: String,
    internal val kind: Int,
    val unit: MetricUnit,
    val declaredLevel: Int,
    internal val affine: Boolean,
    internal val dimLabels: List<List<String>>,
) {
    val fullName: String = "$group.$name"

    /** First slot (counter/histogram: region offset; gauge: gauge offset; event: ring index). */
    @JvmField internal var base: Int = -1

    /** Level the runtime level must reach for this metric to record. */
    @JvmField internal var gate: Int = Int.MAX_VALUE

    internal val seriesCount: Int = dimLabels.fold(1) { acc, l -> acc * l.size }

    /** Slots per series: 1 for counters, buckets + 1 (the sum) for histograms. */
    internal open val stride: Int
        get() = 1

    /** Labels of series [index] (row-major over the dimensions). */
    internal fun labelsOf(index: Int): List<String> {
        if (dimLabels.isEmpty()) return emptyList()
        val out = ArrayList<String>(dimLabels.size)
        var rem = index
        var block = seriesCount
        for (d in dimLabels) {
            block /= d.size
            out.add(d[rem / block])
            rem %= block
        }
        return out
    }

    val enabled: Boolean
        get() = TelemetryBuild.MAX_LEVEL != Level.OFF && Cells.level >= gate

    internal companion object {
        const val COUNTER = 0
        const val GAUGE = 1
        const val HISTOGRAM = 2
        const val EVENT = 3
    }
}

private fun labels(vararg dims: Dim<*>): List<List<String>> = dims.map { it.labels }

// ---- counters ---------------------------------------------------------------------------------

abstract class CounterBase
internal constructor(
    group: String,
    name: String,
    minLevel: Int,
    writer: Writer,
    dims: List<List<String>>,
) : Metric(group, name, COUNTER, MetricUnit.Count, minLevel, writer == Writer.Affine, dims) {
    @Suppress("NOTHING_TO_INLINE")
    internal inline fun addAt(series: Int, n: Long) {
        if (TelemetryBuild.MAX_LEVEL == Level.OFF || Cells.level < gate) return
        if (affine) Cells.addAffine(base + series, n) else Cells.addStriped(base + series, n)
    }
}

class Counter0 internal constructor(group: String, name: String, minLevel: Int, writer: Writer) :
    CounterBase(group, name, minLevel, writer, emptyList()) {
    fun inc() = addAt(0, 1L)

    fun add(n: Long) = addAt(0, n)
}

class Counter1<A : Enum<A>>
internal constructor(group: String, name: String, minLevel: Int, writer: Writer, a: Dim<A>) :
    CounterBase(group, name, minLevel, writer, labels(a)) {
    fun inc(a: A) = addAt(a.ordinal, 1L)

    fun add(a: A, n: Long) = addAt(a.ordinal, n)
}

class Counter2<A : Enum<A>, B : Enum<B>>
internal constructor(
    group: String,
    name: String,
    minLevel: Int,
    writer: Writer,
    a: Dim<A>,
    private val b: Dim<B>,
) : CounterBase(group, name, minLevel, writer, labels(a, b)) {
    fun inc(a: A, b: B) = addAt(a.ordinal * this.b.size + b.ordinal, 1L)

    fun add(a: A, b: B, n: Long) = addAt(a.ordinal * this.b.size + b.ordinal, n)
}

// ---- histograms -------------------------------------------------------------------------------

abstract class HistogramBase
internal constructor(
    group: String,
    name: String,
    unit: MetricUnit,
    range: LongRange,
    subBits: Int,
    minLevel: Int,
    writer: Writer,
    dims: List<List<String>>,
) : Metric(group, name, HISTOGRAM, unit, minLevel, writer == Writer.Affine, dims) {
    val scheme: BucketScheme = BucketScheme(subBits, range.first, range.last)

    @JvmField internal val subBits: Int = subBits
    @JvmField internal val loIndex: Int = scheme.loIndex
    @JvmField internal val buckets: Int = scheme.size
    @JvmField internal val divisor: Long = unit.nanosDivisor

    override val stride: Int
        get() = buckets + 1

    /** Full path: bucket count and value sum in one stripe resolution. */
    @Suppress("NOTHING_TO_INLINE")
    internal inline fun recordAt(series: Int, v: Long) {
        if (TelemetryBuild.MAX_LEVEL == Level.OFF || Cells.level < gate) return
        var i = Buckets.index(v, subBits) - loIndex
        if (i < 0) i = 0 else if (i >= buckets) i = buckets - 1
        val b = base + series * (buckets + 1)
        val value = if (v < 0L) 0L else v
        if (affine) Cells.addAffine2(b + i, 1L, b + buckets, value)
        else Cells.addStriped2(b + i, 1L, b + buckets, value)
    }
}

class Histogram0
internal constructor(
    group: String,
    name: String,
    unit: MetricUnit,
    range: LongRange,
    subBits: Int,
    minLevel: Int,
    writer: Writer,
) : HistogramBase(group, name, unit, range, subBits, minLevel, writer, emptyList()) {
    /** Hot path: ~one clz, one stripe lookup, two single-writer stores. */
    fun record(v: Long) = recordAt(0, v)

    fun recordNanos(ns: Long) = recordAt(0, ns / divisor)

    /** Times [block]. Two clock reads dominate the cost (section 3.3). */
    inline fun <T> time(block: () -> T): T {
        if (!enabled) return block()
        val t0 = System.nanoTime()
        try {
            return block()
        } finally {
            recordNanos(System.nanoTime() - t0)
        }
    }

    /** Metric name, doubling as the Perfetto section label (section 6.3). */
    val traceLabel: String
        get() = fullName
}

class Histogram1<A : Enum<A>>
internal constructor(
    group: String,
    name: String,
    unit: MetricUnit,
    range: LongRange,
    subBits: Int,
    minLevel: Int,
    writer: Writer,
    a: Dim<A>,
) : HistogramBase(group, name, unit, range, subBits, minLevel, writer, labels(a)) {
    fun record(a: A, v: Long) = recordAt(a.ordinal, v)

    fun recordNanos(a: A, ns: Long) = recordAt(a.ordinal, ns / divisor)

    inline fun <T> time(a: A, block: () -> T): T {
        if (!enabled) return block()
        val t0 = System.nanoTime()
        try {
            return block()
        } finally {
            recordNanos(a, System.nanoTime() - t0)
        }
    }
}

class Histogram2<A : Enum<A>, B : Enum<B>>
internal constructor(
    group: String,
    name: String,
    unit: MetricUnit,
    range: LongRange,
    subBits: Int,
    minLevel: Int,
    writer: Writer,
    a: Dim<A>,
    private val b: Dim<B>,
) : HistogramBase(group, name, unit, range, subBits, minLevel, writer, labels(a, b)) {
    fun record(a: A, b: B, v: Long) = recordAt(a.ordinal * this.b.size + b.ordinal, v)

    fun recordNanos(a: A, b: B, ns: Long) =
        recordAt(a.ordinal * this.b.size + b.ordinal, ns / divisor)
}

/**
 * Result of [Span0.begin]: a monotonic start time, or [DISABLED] when the span is not recording.
 */
@JvmInline
value class SpanStart(@PublishedApi internal val nanos: Long) {
    companion object {
        const val DISABLED = Long.MIN_VALUE
    }
}

/**
 * A span is a microsecond histogram plus a deterministic sampling decision keyed by span id, so
 * every phase of a sampled job is kept together (section 3.4).
 */
class Span0
internal constructor(
    group: String,
    name: String,
    range: LongRange,
    val sample: Sample,
    minLevel: Int,
    writer: Writer,
) : HistogramBase(group, name, MetricUnit.Micros, range, 3, minLevel, writer, emptyList()) {
    fun begin(): SpanStart = SpanStart(if (enabled) System.nanoTime() else SpanStart.DISABLED)

    fun end(start: SpanStart) {
        if (start.nanos != SpanStart.DISABLED)
            recordAt(0, (System.nanoTime() - start.nanos) / divisor)
    }

    fun isSampled(id: Long): Boolean = sample.keeps(id)
}

class Span1<A : Enum<A>>
internal constructor(
    group: String,
    name: String,
    range: LongRange,
    val sample: Sample,
    minLevel: Int,
    writer: Writer,
    a: Dim<A>,
) : HistogramBase(group, name, MetricUnit.Micros, range, 3, minLevel, writer, labels(a)) {
    fun begin(): SpanStart = SpanStart(if (enabled) System.nanoTime() else SpanStart.DISABLED)

    fun end(start: SpanStart, a: A) {
        if (start.nanos != SpanStart.DISABLED) {
            recordAt(a.ordinal, (System.nanoTime() - start.nanos) / divisor)
        }
    }

    fun isSampled(id: Long): Boolean = sample.keeps(id)
}

/** `traced {}`: records the histogram and brackets a Perfetto section with the metric name. */
inline fun <T> traced(h: Histogram0, block: () -> T): T {
    Telemetry.tracer.begin(h.traceLabel)
    val t0 = System.nanoTime()
    try {
        return block()
    } finally {
        h.recordNanos(System.nanoTime() - t0)
        Telemetry.tracer.end()
    }
}

// ---- gauges -----------------------------------------------------------------------------------

/** Read on the flusher thread at each window; must be cheap, thread-safe and allocation-light. */
fun interface GaugeSource {
    fun read(): Long
}

abstract class GaugeBase
internal constructor(
    group: String,
    name: String,
    unit: MetricUnit,
    minLevel: Int,
    dims: List<List<String>>,
) : Metric(group, name, GAUGE, unit, minLevel, false, dims) {
    internal val sources = AtomicReferenceArray<GaugeSource>(seriesCount)

    @Suppress("NOTHING_TO_INLINE")
    internal inline fun setAt(series: Int, v: Long) {
        if (TelemetryBuild.MAX_LEVEL == Level.OFF || Cells.level < gate) return
        Cells.gaugeSet(base + series, v)
    }
}

class Gauge0 internal constructor(group: String, name: String, unit: MetricUnit, minLevel: Int) :
    GaugeBase(group, name, unit, minLevel, emptyList()) {
    /** Push gauge: a component's own sampling writes the latest value. */
    fun set(v: Long) = setAt(0, v)

    /** Pull gauge: [source] is read once per window on `luma-telemetry`. */
    fun bind(source: GaugeSource) = sources.set(0, source)
}

class Gauge1<A : Enum<A>>
internal constructor(group: String, name: String, unit: MetricUnit, minLevel: Int, a: Dim<A>) :
    GaugeBase(group, name, unit, minLevel, labels(a)) {
    fun set(a: A, v: Long) = setAt(a.ordinal, v)

    fun bind(a: A, source: GaugeSource) = sources.set(a.ordinal, source)
}

// ---- events -----------------------------------------------------------------------------------

/**
 * A sparse record in the lock-free ring (section 3.4). Arguments are numbers only; [packed] carries
 * up to 48 bits of small enum ordinals.
 */
class Event
internal constructor(
    group: String,
    name: String,
    minLevel: Int,
    val isProtected: Boolean,
    val sample: Sample,
) : Metric(group, name, EVENT, MetricUnit.Count, minLevel, false, emptyList()) {
    fun emit(a: Long, b: Long) = emitAt(0L, a, b)

    fun emit(packed: Long, a: Long, b: Long) = emitAt(packed, a, b)

    /** Emits only if [id]'s head-based sampling decision keeps it (same decision as the span). */
    fun emitSampled(id: Long, packed: Long, a: Long, b: Long) {
        if (sample.keeps(id)) emitAt(packed, a, b)
    }

    private fun emitAt(packed: Long, a: Long, b: Long) {
        if (TelemetryBuild.MAX_LEVEL == Level.OFF || Cells.level < gate) return
        Cells.emit(this, packed, a, b)
    }
}
