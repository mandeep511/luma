package app.luma.core.telemetry

/** Tiers of the on-disk store, in quota eviction order (section 5.4). */
enum class StoreTier {
    Debug,
    Events,
    Minute,
    Hour,
    Day,
    Other,
}

enum class FlushResult {
    Ok,
    Fail,
}

/** Telemetry's own metrics (section 1, last row). Always registered. */
object TelemetryStats : MetricGroup("tel") {
    val eventsDropped = counter("events_dropped")
    val seriesOverflow = counter("series_overflow")
    val flush = counter("flush", dim<FlushResult>())
    val quotaEvict = counter("quota_evict", dim<StoreTier>())
    val flushUs = histogram("flush_us", MetricUnit.Micros, 10L..10_000_000L)
    val encodeBytes = histogram("encode_bytes", MetricUnit.Bytes, 16L..1_000_000L, subBits = 2)
    val diskBytes = gauge("disk_bytes", MetricUnit.Bytes, dim<StoreTier>())
    val level = gauge("level", MetricUnit.Count)
}

/** One concrete series: a metric plus a row-major dimension index. */
class Series internal constructor(val metric: Metric, val index: Int) {
    val labels: List<String> = metric.labelsOf(index)

    /** Stable identity used by the dictionary, e.g. `thumb.lookup{Memory}`. */
    val key: String = seriesKey(metric.fullName, labels)

    /**
     * First cumulative slot in the metric's region (counter value / histogram buckets then sum).
     */
    internal val slot: Int
        get() = metric.base + index * metric.stride
}

internal fun seriesKey(fullName: String, labels: List<String>): String =
    if (labels.isEmpty()) fullName else "$fullName{${labels.joinToString(",")}}"

/**
 * The frozen set of metrics: dense slot offsets, validated names, sized recorder arrays (section
 * 2.3). Rules: `[a-z][a-z0-9_.]*`, at most 48 chars, unique, at most 2 dims, at most
 * [MAX_SERIES_PER_METRIC] series per metric, at most [MAX_SERIES] series in total.
 */
class Registry
private constructor(
    val stripedSlots: Int,
    val affineSlots: Int,
    val gaugeSlots: Int,
    internal val metrics: List<Metric>,
    val series: List<Series>,
    internal val events: List<Event>,
    /** Metrics rejected by validation (counted as `tel.series_overflow`). */
    val rejected: Int,
    val rejectedNames: List<String>,
) {
    companion object {
        const val MAX_NAME = 48
        const val MAX_SERIES_PER_METRIC = 256
        const val MAX_SERIES = 8192
        private val NAME = Regex("[a-z][a-z0-9_.]*")

        internal fun freeze(groups: Collection<MetricGroup>, config: TelemetryConfig): Registry {
            var striped = 0
            var affine = 0
            var gauges = 0
            var totalSeries = 0
            val accepted = ArrayList<Metric>()
            val names = HashSet<String>()
            val series = ArrayList<Series>()
            val events = ArrayList<Event>()
            val rejectedNames = ArrayList<String>()

            fun reject(m: Metric, why: String) {
                if (config.strict) throw IllegalStateException("telemetry: ${m.fullName}: $why")
                m.base = -1
                m.gate = Int.MAX_VALUE
                rejectedNames.add("${m.fullName}: $why")
            }

            val all = LinkedHashSet<MetricGroup>()
            all.add(TelemetryStats)
            all.addAll(groups)
            for (g in all) {
                require(NAME.matches(g.name) && g.name.length <= MAX_NAME) { "bad group ${g.name}" }
                val ms = synchronized(g.metrics) { ArrayList(g.metrics) }
                for (m in ms) {
                    if (!NAME.matches(m.name) || m.fullName.length > MAX_NAME) {
                        reject(m, "invalid name")
                        continue
                    }
                    if (!names.add(m.fullName)) {
                        reject(m, "duplicate name")
                        continue
                    }
                    if (m.seriesCount > MAX_SERIES_PER_METRIC) {
                        reject(m, "${m.seriesCount} series exceeds $MAX_SERIES_PER_METRIC")
                        continue
                    }
                    if (m.kind != Metric.EVENT && totalSeries + m.seriesCount > MAX_SERIES) {
                        reject(m, "series cap $MAX_SERIES reached")
                        continue
                    }
                    when (m.kind) {
                        Metric.COUNTER,
                        Metric.HISTOGRAM -> {
                            val need = m.seriesCount * m.stride
                            if (m.affine) {
                                m.base = affine
                                affine += need
                            } else {
                                m.base = striped
                                striped += need
                            }
                        }
                        Metric.GAUGE -> {
                            m.base = gauges
                            gauges += m.seriesCount
                        }
                        Metric.EVENT -> {
                            m.base = events.size
                            events.add(m as Event)
                        }
                    }
                    if (m.kind != Metric.EVENT) {
                        totalSeries += m.seriesCount
                        for (i in 0 until m.seriesCount) series.add(Series(m, i))
                    }
                    // A metric above the build ceiling can never record.
                    m.gate =
                        if (m.declaredLevel > TelemetryBuild.MAX_LEVEL) Int.MAX_VALUE
                        else m.declaredLevel
                    accepted.add(m)
                }
            }
            return Registry(
                striped,
                affine,
                gauges,
                accepted,
                series,
                events,
                rejectedNames.size,
                rejectedNames,
            )
        }
    }
}
