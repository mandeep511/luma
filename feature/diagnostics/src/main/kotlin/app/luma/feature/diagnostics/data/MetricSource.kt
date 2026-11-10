package app.luma.feature.diagnostics.data

import app.luma.core.telemetry.HistogramData
import app.luma.core.telemetry.live.LiveSnapshot
import app.luma.core.telemetry.live.LiveStats
import app.luma.core.telemetry.reader.TelemetryReader
import app.luma.core.telemetry.store.Tier

typealias LabelFilter = (List<String>) -> Boolean

val AnyLabels: LabelFilter = { true }

/** Matches a series whose label at [index] equals [label]. */
fun labelAt(index: Int, label: String): LabelFilter = { it.getOrNull(index) == label }

/**
 * One abstraction over "what was recorded in the selected range", so every builder is written once
 * for Live (in-memory deltas) and for history (segment files). Metric names are `group.metric`;
 * series are addressed by their label lists, never by hard-coded enum names, so a module can add a
 * dimension value without touching this screen.
 *
 * All methods run on an IO thread and may allocate.
 */
interface MetricSource {
    val isLive: Boolean

    /** True when the range holds any persisted or live data at all. */
    val hasAnyData: Boolean

    fun counter(name: String, filter: LabelFilter = AnyLabels): Long

    fun histogram(name: String, filter: LabelFilter = AnyLabels): HistogramData?

    /** Latest value of the series with this exact key (`ml.resident_bytes{Embed}`), or null. */
    fun gauge(key: String): Long?

    /** Label lists of every series known for metric [name] (any process). */
    fun seriesOf(name: String): List<List<String>>

    /** Per-window sums for sparklines. Empty in Live (the screen keeps its own rolling buffer). */
    fun counterSeries(name: String, filter: LabelFilter = AnyLabels): FloatArray

    /**
     * Per-window ratio of two counters (e.g. missed over total); windows where the denominator is
     * zero are skipped. Empty in Live.
     */
    fun ratioSeries(
        num: String,
        numFilter: LabelFilter,
        den: String,
        denFilter: LabelFilter,
    ): FloatArray

    /** Per-window p-quantile of a histogram metric. Empty in Live. */
    fun quantileSeries(name: String, p: Double, filter: LabelFilter = AnyLabels): FloatArray

    /** Per-window gauge values (last). Empty in Live. */
    fun gaugeSeries(key: String): FloatArray

    /** Events (name, tsMs, packed, a, b), newest last. Live has none (events persist at flush). */
    fun events(name: String): List<EventPoint>
}

class EventPoint(val tsMs: Long, val packed: Long, val a: Long, val b: Long)

/** The Live range: the last 30 to 60 s of in-memory deltas. */
class LiveSource(
    private val stats: LiveStats,
    private val newer: LiveSnapshot,
    private val older: LiveSnapshot?,
) : MetricSource {
    override val isLive: Boolean = true
    override val hasAnyData: Boolean = true

    override fun counter(name: String, filter: LabelFilter): Long =
        stats.counterSum(name, newer, older, filter)

    override fun histogram(name: String, filter: LabelFilter): HistogramData? =
        stats.histogramMerged(name, newer, older, filter)?.takeIf { it.count > 0 }

    override fun gauge(key: String): Long? = stats.gauge(key)

    override fun seriesOf(name: String): List<List<String>> =
        stats.keys
            .filter { it == name || it.startsWith("$name{") }
            .map { TelemetryReader.labelsOf(it) }

    override fun counterSeries(name: String, filter: LabelFilter) = FloatArray(0)

    override fun ratioSeries(
        num: String,
        numFilter: LabelFilter,
        den: String,
        denFilter: LabelFilter,
    ) = FloatArray(0)

    override fun quantileSeries(name: String, p: Double, filter: LabelFilter) = FloatArray(0)

    override fun gaugeSeries(key: String) = FloatArray(0)

    override fun events(name: String): List<EventPoint> = emptyList()
}

/** A closed range read from segment files. [fromMin] and [toMin] are epoch minutes. */
class HistorySource(
    private val reader: TelemetryReader,
    private val tier: Tier,
    private val fromMin: Long,
    private val toMin: Long,
) : MetricSource {
    override val isLive: Boolean = false

    override val hasAnyData: Boolean
        get() = reader.range(tier)?.let { it.last >= fromMin } ?: false

    override fun counter(name: String, filter: LabelFilter): Long =
        reader.counterTotalMerged(name, tier, fromMin, toMin, filter)

    override fun histogram(name: String, filter: LabelFilter): HistogramData? =
        reader.histogramMerged(name, tier, fromMin, toMin, filter)?.takeIf { it.count > 0 }

    override fun gauge(key: String): Long? =
        reader.gaugePoints(key, tier).lastOrNull { it.windowStartMin in fromMin..toMin }?.last

    override fun seriesOf(name: String): List<List<String>> =
        reader.keysOf(name).map { TelemetryReader.labelsOf(it) }

    override fun counterSeries(name: String, filter: LabelFilter): FloatArray =
        reader
            .counterPointsMerged(name, tier, filter)
            .filter { it.windowStartMin in fromMin..toMin }
            .map { it.value.toFloat() }
            .toFloatArray()

    override fun ratioSeries(
        num: String,
        numFilter: LabelFilter,
        den: String,
        denFilter: LabelFilter,
    ): FloatArray {
        val n =
            reader.counterPointsMerged(num, tier, numFilter).associate {
                it.windowStartMin to it.value
            }
        return reader
            .counterPointsMerged(den, tier, denFilter)
            .filter { it.windowStartMin in fromMin..toMin && it.value > 0L }
            .map { ((n[it.windowStartMin] ?: 0L).toDouble() / it.value).toFloat() }
            .toFloatArray()
    }

    override fun quantileSeries(name: String, p: Double, filter: LabelFilter): FloatArray =
        reader
            .percentileSeries(name, tier, p, filter)
            .filter { it.first in fromMin..toMin }
            .map { it.second.toFloat() }
            .toFloatArray()

    override fun gaugeSeries(key: String): FloatArray =
        reader
            .gaugePoints(key, tier)
            .filter { it.windowStartMin in fromMin..toMin }
            .map { it.last.toFloat() }
            .toFloatArray()

    override fun events(name: String): List<EventPoint> =
        reader
            .events()
            .filter { it.name == name && it.tsMs / 60_000L in fromMin..toMin }
            .map { EventPoint(it.tsMs, it.packed, it.a, it.b) }
}

/** Series key for a gauge with labels. */
fun key(name: String, vararg labels: String): String =
    if (labels.isEmpty()) name else "$name{${labels.joinToString(",")}}"

/**
 * Names the screen reads (telemetry.md section 1). Metrics that do not exist yet show "No data
 * yet".
 */
object M {
    // frames
    const val FRAME_TOTAL = "frame.total"
    const val FRAME_MISSED = "frame.missed"
    const val FRAME_FROZEN = "frame.frozen"
    const val FRAME_OVERRUN = "frame.overrun_us"
    const val FRAME_TOTAL_US = "frame.total_us"
    const val FRAME_PHASE = "frame.phase_us"
    const val FRAME_HZ = "frame.refresh_hz"
    const val FRAME_JANK = "frame.jank"

    // startup
    const val START_COUNT = "startup.count"
    const val START_FIRST = "startup.first_frame_us"
    const val START_FULL = "startup.fully_drawn_us"
    const val START_PROFILE = "startup.profile_status"

    // proc and exits
    const val RSS = "proc.rss_kib"
    const val JAVA = "proc.java_kib"
    const val NATIVE = "proc.native_kib"
    const val PSS = "proc.pss_kib"
    const val EXIT_REASON = "exit.reason"
    const val EXIT_CRASH = "exit.crash"
    const val EXIT_ANR = "exit.anr"
    const val EXIT_NATIVE = "exit.native_crash"
    const val ERR_RAISED = "error.raised"
    const val ERR_RECOVERED = "error.recovered"
    const val ERR_RECOVERY_US = "error.recovery_us"

    // thumbnails, db, sync
    const val THUMB_LOOKUP = "thumb.lookup"
    const val THUMB_DECODE = "thumb.decode_us"
    const val THUMB_QUEUE = "thumb.queue_wait_us"
    const val THUMB_INFLIGHT = "thumb.inflight"
    const val THUMB_MEM = "thumb.mem_bytes"
    const val THUMB_DISK = "thumb.disk_bytes"
    const val DB_STEP = "db.step_us"
    const val DB_MAIN = "db.main_thread_query"
    const val DB_WAL = "db.wal_kib"
    const val DB_SIZE = "db.db_kib"
    const val DB_CHECKPOINT = "db.checkpoint_us"
    const val SYNC_RUN = "sync.run"
    const val SYNC_OBSERVER = "sync.observer_to_visible_us"
    const val SYNC_LAG = "sync.generation_lag"
    const val SYNC_WALK = "sync.saf_walk_us"

    // ml
    const val ML_Q_MODE = "ml.q_mode"
    const val ML_DUTY = "ml.duty_cycle"
    const val ML_THERMAL = "ml.thermal_headroom"
    const val ML_BATTERY = "ml.battery_pct"
    const val ML_CHARGING = "ml.charging"
    const val ML_BULK = "ml.bulk_assets_per_min"
    const val ML_RESIDENT = "ml.resident_bytes"
    const val ML_BUDGET = "ml.ml_budget"
    const val ML_QUEUE_DEPTH = "ml.queue_depth"
    const val ML_PREEMPT = "ml.preempt_us"
    const val ML_OVERRUN = "ml.quantum_overrun_us"
    const val ML_BLAMED = "ml.overrun_blamed"
    const val ML_SPEC_HIT = "ml.spec_hit"
    const val ML_SPEC_WASTE = "ml.spec_waste"
    const val ML_QUARANTINED = "ml.quarantined"
    const val ML_INVOKE = "ml.invoke_us"
    const val ML_E2E = "ml.e2e_us"
    const val ML_QUEUE_WAIT = "ml.queue_wait_us"

    // telemetry itself
    const val TEL_LEVEL = "tel.level"
}
