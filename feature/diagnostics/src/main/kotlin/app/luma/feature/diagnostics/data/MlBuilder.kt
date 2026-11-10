package app.luma.feature.diagnostics.data

import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.model.MeterData
import app.luma.feature.diagnostics.model.MeterListData
import app.luma.feature.diagnostics.model.QueueData
import app.luma.feature.diagnostics.model.QueueRow
import app.luma.feature.diagnostics.model.ResidencyData
import app.luma.feature.diagnostics.model.ResidencyRow
import app.luma.feature.diagnostics.model.Status
import app.luma.feature.diagnostics.model.TableData
import app.luma.feature.diagnostics.model.TableSlot
import app.luma.feature.diagnostics.model.TileData
import app.luma.feature.diagnostics.model.TileGridData
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * ML tab (diagnostics.md section 4.4). The `:ml` process owns these series; they are read like any
 * other (merged by name across the two processes). The lane timeline is separate: it is pulled over
 * the binder, not read from segments.
 */
object MlBuilder {
    fun governor(c: BuildCtx): Pair<TileGridData, MeterListData> {
        val mode = c.src.gauge(M.ML_Q_MODE)
        val duty = c.src.gauge(M.ML_DUTY)
        val head = c.src.gauge(M.ML_THERMAL)
        val bytes = c.src.gaugeSum(M.ML_RESIDENT)
        val budget = c.src.gaugeSum(M.ML_BUDGET)
        val gate = c.gate(mode != null || head != null || bytes != null)
        if (gate != Gate.Open) return TileGridData(gate = gate) to MeterListData(gate = gate)
        val tiles =
            persistentListOf(
                TileData("Mode", mode?.let { "mode $it" } ?: "–"),
                TileData("Duty cycle", duty?.let { Fmt.pct(it / 1000.0, 0) } ?: "–"),
                TileData(
                    "Thermal headroom",
                    head?.let { Fmt.fixed(it / 1000.0, 2) } ?: "–",
                    when {
                        head == null -> Status.None
                        head >= Targets.BULK_OFF -> Status.Over
                        head >= Targets.DUTY_STARTS -> Status.Near
                        else -> Status.Ok
                    },
                ),
                TileData("Battery", c.src.gauge(M.ML_BATTERY)?.let { "$it%" } ?: "–"),
            )
        val meters =
            if (bytes == null) persistentListOf<MeterData>()
            else
                persistentListOf(
                    MeterData(
                        "Memory budget",
                        if (budget != null && budget > 0L)
                            "${Fmt.bytes(bytes)} of ${Fmt.bytes(budget)}"
                        else Fmt.bytes(bytes),
                        if (budget != null && budget > 0L)
                            Fmt.coarse(clamp01(bytes.toDouble() / budget))
                        else -1f,
                        tick = if (budget != null && budget > 0L) 1f else -1f,
                    )
                )
        return TileGridData(Gate.Open, tiles) to MeterListData(Gate.Open, meters)
    }

    fun queueDepth(c: BuildCtx): QueueData {
        val labels = c.src.seriesOf(M.ML_QUEUE_DEPTH).mapNotNull { it.getOrNull(0) }.distinct()
        val ordered =
            if (labels.containsAll(listOf("C0", "C1", "C2", "C3", "C4")))
                listOf("C0", "C1", "C2", "C3", "C4")
            else labels.sorted()
        val gate = c.gate(ordered.isNotEmpty())
        if (gate != Gate.Open) return QueueData(gate = gate)
        val charging = c.src.gauge(M.ML_CHARGING)
        val rows = ordered.mapIndexed { i, l ->
            val n = c.src.gauge(key(M.ML_QUEUE_DEPTH, l)) ?: 0L
            val paused = l == "C4" && charging == 0L
            QueueRow(
                cls = i,
                name = ClassNames.getOrElse(i) { l },
                count = if (paused) "paused" else n.toString(),
                fraction = if (paused) 0f else Fmt.coarse(logFraction(n)),
                note = if (paused) "Waits for a charger" else "",
            )
        }
        return QueueData(Gate.Open, rows.toImmutableList())
    }

    /**
     * One row per slot. The five-notch ladder uses `ml.resident_state{slot}` (0 absent to 5 hot)
     * when the runtime publishes it; until then resident bytes decide between absent and resident.
     */
    fun residency(c: BuildCtx): ResidencyData {
        val slots = c.src.seriesOf(M.ML_RESIDENT).mapNotNull { it.getOrNull(0) }.distinct().sorted()
        val gate = c.gate(slots.isNotEmpty())
        if (gate != Gate.Open) return ResidencyData(gate = gate)
        val names = listOf("Absent", "On disk", "Mapped", "Prepared", "On accelerator", "Hot")
        val rows = slots.map { s ->
            val bytes = c.src.gauge(key(M.ML_RESIDENT, s)) ?: 0L
            val state =
                c.src.gauge("ml.resident_state{$s}")?.toInt()?.coerceIn(0, 5)
                    ?: if (bytes > 0L) 4 else 0
            ResidencyRow(s, state, names[state], Fmt.mib(bytes))
        }
        return ResidencyData(Gate.Open, rows.toImmutableList())
    }

    fun speculation(c: BuildCtx): Pair<MeterListData, TileGridData> {
        val hit = c.src.counter(M.ML_SPEC_HIT)
        val waste = c.src.counter(M.ML_SPEC_WASTE)
        val pre = c.src.histogram(M.ML_PREEMPT)
        val overruns = c.src.counter(M.ML_BLAMED)
        val quarantined = c.src.counter(M.ML_QUARANTINED)
        val gate = c.gate(hit + waste > 0L || pre != null || overruns > 0L)
        if (gate != Gate.Open) return MeterListData(gate = gate) to TileGridData(gate = gate)
        val wasteShare = if (hit + waste == 0L) Double.NaN else waste.toDouble() / (hit + waste)
        val p99 = pre.q(0.99)
        return MeterListData(
            Gate.Open,
            persistentListOf(
                MeterData(
                    "Speculation waste",
                    if (wasteShare.isNaN()) "No data yet"
                    else "${Fmt.pct(wasteShare, 0)} of ${Fmt.pct(Targets.WASTE_BUDGET, 0)} budget",
                    Fmt.coarse(
                        clamp01(
                            if (wasteShare.isNaN()) 0.0 else wasteShare / (Targets.WASTE_BUDGET * 2)
                        )
                    ),
                    tick = 0.5f,
                    status = statusOfRatio(wasteShare, Targets.WASTE_BUDGET),
                )
            ),
        ) to
            TileGridData(
                Gate.Open,
                persistentListOf(
                    TileData(
                        "Speculation hit",
                        if (hit + waste == 0L) "–" else Fmt.pct(hit.toDouble() / (hit + waste), 0),
                    ),
                    TileData("Preempt p50", Fmt.ms(pre.q(0.5))),
                    TileData(
                        "Preempt p99",
                        Fmt.ms(p99),
                        if (p99.isNaN()) Status.None
                        else if (p99 <= Targets.STILL_QUANTUM_US) Status.Ok else Status.Over,
                    ),
                    TileData(
                        "Overruns blamed",
                        overruns.toString(),
                        if (overruns == 0L) Status.Ok else Status.Near,
                    ),
                    TileData(
                        "Quarantined",
                        quarantined.toString(),
                        if (quarantined == 0L) Status.Ok else Status.Over,
                    ),
                ),
            )
    }

    /** Model, lane, invoke p50 and p95 from the calibration histograms. */
    fun speed(c: BuildCtx): TableSlot {
        val series = c.src.seriesOf(M.ML_INVOKE)
        val rows =
            series
                .mapNotNull { l ->
                    val h = c.src.histogram(M.ML_INVOKE) { it == l } ?: return@mapNotNull null
                    persistentListOf(
                            l.getOrElse(0) { "" },
                            l.getOrElse(1) { "" },
                            Fmt.ms(h.q(0.5)),
                            Fmt.ms(h.q(0.95)),
                        )
                        .toImmutableList()
                }
                .sortedBy { it[0] + it[1] }
        val gate = c.gate(rows.isNotEmpty())
        return TableSlot(
            gate,
            TableData(
                headers = persistentListOf("Model", "Lane", "p50", "p95"),
                rows = rows.toImmutableList(),
                emptyText = "No model has run in this range",
            ),
        )
    }

    /** Last six sampled jobs from `ml.job` events (history ranges only; Live has none). */
    fun recentJobs(c: BuildCtx): TableSlot {
        val jobs = c.src.events("ml.job").takeLast(6).reversed()
        val rows = jobs.map { e ->
            persistentListOf(
                    "C${(e.packed and 0xF)}",
                    Fmt.ago(c.nowMs, e.tsMs),
                    "#${java.lang.Long.toHexString(e.a)}",
                    Fmt.ms(e.b.toDouble()),
                )
                .toImmutableList()
        }
        return TableSlot(
            if (rows.isEmpty()) Gate.NoData else Gate.Open,
            TableData(
                headers = persistentListOf("Class", "When", "Job", "End to end"),
                rows = rows.toImmutableList(),
                emptyText =
                    if (c.src.isLive) "Pick a longer range to see sampled jobs"
                    else "No sampled jobs yet",
            ),
        )
    }
}
