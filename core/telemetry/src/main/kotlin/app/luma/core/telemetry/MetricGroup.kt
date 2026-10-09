package app.luma.core.telemetry

/** Unit tag stored in the dictionary; also decides how [Histogram0.recordNanos] converts. */
enum class MetricUnit(internal val nanosDivisor: Long) {
    Count(1L),
    Micros(1_000L),
    Millis(1_000_000L),
    Seconds(1_000_000_000L),
    Bytes(1L),
    Kib(1L),
    Permille(1L),
}

/** Which threads write a metric (section 3.2). [Affine] metrics have exactly one writer thread. */
enum class Writer {
    Striped,
    Affine,
}

/** A dimension: an enum's cardinality and labels, captured once at declaration. */
class Dim<E : Enum<E>>(@JvmField val size: Int, val labels: List<String>)

inline fun <reified E : Enum<E>> dim(): Dim<E> {
    val values = enumValues<E>()
    return Dim(values.size, values.map { it.name })
}

/** 1-in-N deterministic head sampling; N is rounded up to a power of two. */
class Sample private constructor(@JvmField val mask: Long) {
    fun keeps(id: Long): Boolean = (mix64(id) and mask) == 0L

    companion object {
        val All = Sample(0L)

        fun oneIn(n: Int): Sample {
            require(n >= 1)
            return Sample(Integer.highestOneBit(maxOf(1, n * 2 - 1)).toLong() - 1)
        }

        @JvmStatic
        fun mix64(x: Long): Long {
            var z = x + -0x61c8864680b583ebL
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
            return z xor (z ushr 31)
        }
    }
}

/**
 * A module's metrics, declared beside the code it measures and contributed to a Metro `@IntoSet`
 * `Set<MetricGroup>` (section 6.1). Instruments are created in the subclass initialisers:
 * ```
 * object ThumbTelemetry : MetricGroup("thumb") {
 *     val lookup = counter("lookup", dim<Tier>())
 *     val decodeUs = histogram("decode_us", MetricUnit.Micros, 50L..2_000_000L, dim<Format>())
 * }
 * ```
 */
abstract class MetricGroup(val name: String) {
    internal val metrics = ArrayList<Metric>()

    private fun <M : Metric> add(m: M): M {
        synchronized(metrics) { metrics.add(m) }
        return m
    }

    // ---- counters -------------------------------------------------------------------------------

    protected fun counter(
        name: String,
        minLevel: Int = Level.BASIC,
        writer: Writer = Writer.Striped,
    ): Counter0 = add(Counter0(this.name, name, minLevel, writer))

    protected fun <A : Enum<A>> counter(
        name: String,
        a: Dim<A>,
        minLevel: Int = Level.BASIC,
        writer: Writer = Writer.Striped,
    ): Counter1<A> = add(Counter1(this.name, name, minLevel, writer, a))

    protected fun <A : Enum<A>, B : Enum<B>> counter(
        name: String,
        a: Dim<A>,
        b: Dim<B>,
        minLevel: Int = Level.BASIC,
        writer: Writer = Writer.Striped,
    ): Counter2<A, B> = add(Counter2(this.name, name, minLevel, writer, a, b))

    // ---- histograms -----------------------------------------------------------------------------

    protected fun histogram(
        name: String,
        unit: MetricUnit,
        range: LongRange,
        subBits: Int = 3,
        minLevel: Int = Level.BASIC,
        writer: Writer = Writer.Striped,
    ): Histogram0 = add(Histogram0(this.name, name, unit, range, subBits, minLevel, writer))

    protected fun <A : Enum<A>> histogram(
        name: String,
        unit: MetricUnit,
        range: LongRange,
        a: Dim<A>,
        subBits: Int = 3,
        minLevel: Int = Level.BASIC,
        writer: Writer = Writer.Striped,
    ): Histogram1<A> = add(Histogram1(this.name, name, unit, range, subBits, minLevel, writer, a))

    protected fun <A : Enum<A>, B : Enum<B>> histogram(
        name: String,
        unit: MetricUnit,
        range: LongRange,
        a: Dim<A>,
        b: Dim<B>,
        subBits: Int = 3,
        minLevel: Int = Level.BASIC,
        writer: Writer = Writer.Striped,
    ): Histogram2<A, B> =
        add(Histogram2(this.name, name, unit, range, subBits, minLevel, writer, a, b))

    // ---- gauges ---------------------------------------------------------------------------------

    protected fun gauge(name: String, unit: MetricUnit, minLevel: Int = Level.BASIC): Gauge0 =
        add(Gauge0(this.name, name, unit, minLevel))

    protected fun <A : Enum<A>> gauge(
        name: String,
        unit: MetricUnit,
        a: Dim<A>,
        minLevel: Int = Level.BASIC,
    ): Gauge1<A> = add(Gauge1(this.name, name, unit, minLevel, a))

    // ---- spans and events -----------------------------------------------------------------------

    protected fun span(
        name: String,
        range: LongRange = 10L..600_000_000L,
        sample: Sample = Sample.All,
        minLevel: Int = Level.FULL,
        writer: Writer = Writer.Striped,
    ): Span0 = add(Span0(this.name, name, range, sample, minLevel, writer))

    protected fun <A : Enum<A>> span(
        name: String,
        a: Dim<A>,
        range: LongRange = 10L..600_000_000L,
        sample: Sample = Sample.All,
        minLevel: Int = Level.FULL,
        writer: Writer = Writer.Striped,
    ): Span1<A> = add(Span1(this.name, name, range, sample, minLevel, writer, a))

    /**
     * An event. [sampleWith] ties it to a sampling decision; [protected] events (errors, crashes,
     * exits) are never sampled out, only rate-capped, and survive quota eviction longest.
     */
    protected fun event(
        name: String,
        minLevel: Int = Level.FULL,
        protected: Boolean = false,
        sampleWith: Sample = Sample.All,
    ): Event = add(Event(this.name, name, minLevel, protected, sampleWith))
}
