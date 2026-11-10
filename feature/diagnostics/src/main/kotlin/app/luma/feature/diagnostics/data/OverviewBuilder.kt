package app.luma.feature.diagnostics.data

import app.luma.core.telemetry.live.FrameRing
import app.luma.feature.diagnostics.model.FooterData
import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.model.HeroData
import app.luma.feature.diagnostics.model.IndexingData
import app.luma.feature.diagnostics.model.MemoryData
import app.luma.feature.diagnostics.model.MeterData
import app.luma.feature.diagnostics.model.RangeBarData
import app.luma.feature.diagnostics.model.Seg
import app.luma.feature.diagnostics.model.Series
import app.luma.feature.diagnostics.model.StartupData
import app.luma.feature.diagnostics.model.Status
import app.luma.feature.diagnostics.model.TableData
import app.luma.feature.diagnostics.model.ThermalData
import app.luma.feature.diagnostics.model.TileData
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Overview tab builders (diagnostics.md section 4.1). Every text is pre-rounded. */
object OverviewBuilder {
    /**
     * The hero: missed frames. Live also gets its sparkline from the frame ring (60 bins of 10
     * frames), because Live has no persisted windows to read back.
     */
    fun hero(c: BuildCtx, ring: LongArray, ringCount: Int): HeroData {
        val total = c.src.counter(M.FRAME_TOTAL, Product)
        val missed = c.src.counter(M.FRAME_MISSED, Product)
        val ratio = ratio(missed, total)
        val h = c.src.histogram(M.FRAME_OVERRUN, Product)
        val spark =
            if (c.src.isLive) ringSpark(ring, ringCount)
            else Series(c.src.ratioSeries(M.FRAME_MISSED, Product, M.FRAME_TOTAL, Product))
        val gate = c.gate(total > 0L)
        if (gate != Gate.Open) return HeroData(gate = gate)
        return HeroData(
            gate = Gate.Open,
            valueText = Fmt.pct(ratio, 2),
            caption = "of frames missed their deadline, target under 1%",
            status = Targets.missedStatus(ratio),
            meterRatio = Fmt.coarse(clamp01(ratio / Targets.MISSED_METER_MAX)),
            spark = spark,
            tiles =
                persistentListOf(
                    TileData("p50 overrun", Fmt.ms(overrunUs(h.q(0.50)))),
                    TileData("p95 overrun", Fmt.ms(overrunUs(h.q(0.95)))),
                    TileData("p99 overrun", Fmt.ms(overrunUs(h.q(0.99)))),
                ),
            partial = total < 100L,
        )
    }

    private fun ringSpark(ring: LongArray, n: Int): Series {
        if (n < 20) return Series.Empty
        val bins = 60
        val per = maxOf(1, n / bins)
        val count = n / per
        val out = FloatArray(count)
        for (b in 0 until count) {
            var missed = 0
            for (i in 0 until per) if (FrameRing.overrunUs(ring[b * per + i]) > 0) missed++
            out[b] = Fmt.coarse(missed.toFloat() / per, 16)
        }
        return Series(out)
    }

    /** Frame overrun by screen, sorted by missed share, at most 8 rows. */
    fun screens(c: BuildCtx): TableData {
        val screens =
            c.src
                .seriesOf(M.FRAME_TOTAL)
                .mapNotNull { it.getOrNull(0) }
                .distinct()
                .filter { it != "Diagnostics" }
        class Row(val name: String, val missed: Double, val cells: List<String>, val status: Status)
        val rows = screens.mapNotNull { s ->
            val f = labelAt(0, s)
            val total = c.src.counter(M.FRAME_TOTAL, f)
            if (total <= 0L) return@mapNotNull null
            val missed = ratio(c.src.counter(M.FRAME_MISSED, f), total)
            val h = c.src.histogram(M.FRAME_OVERRUN, f)
            Row(
                s,
                missed,
                listOf(
                    s,
                    Fmt.msBare(overrunUs(h.q(0.50))),
                    Fmt.msBare(overrunUs(h.q(0.95))),
                    Fmt.msBare(overrunUs(h.q(0.99))),
                    Fmt.pct(missed, 1),
                ),
                Targets.missedStatus(missed),
            )
        }
        val sorted = rows.sortedByDescending { it.missed }.take(8)
        return TableData(
            headers = persistentListOf("Screen", "p50 ms", "p95 ms", "p99 ms", "Missed"),
            rows = sorted.map { it.cells.toImmutableList() }.toImmutableList(),
            rowStatus = sorted.map { it.status }.toImmutableList(),
            emptyText = "No frames recorded in this range",
        )
    }

    fun startup(c: BuildCtx): StartupData {
        val cold = c.src.histogram(M.START_FULL, labelAt(0, "Cold"))
        val warm = c.src.histogram(M.START_FULL, labelAt(0, "Warm"))
        val first = c.src.histogram(M.START_FIRST)
        val full = c.src.histogram(M.START_FULL)
        val gate = c.gate(cold != null || warm != null || first != null)
        if (gate != Gate.Open) return StartupData(gate = gate)

        fun bar(
            label: String,
            h: app.luma.core.telemetry.HistogramData?,
            target: Double,
        ): RangeBarData {
            val p95 = h.q(0.95)
            val max = target * 2.0
            return RangeBarData(
                label = label,
                valueText = if (p95.isNaN()) "No data yet" else "p95 ${Fmt.ms(p95)}",
                p95 = Fmt.coarse(clamp01(if (p95.isNaN()) 0.0 else p95 / max)),
                p50 = Fmt.coarse(clamp01(if (h.q(0.5).isNaN()) 0.0 else h.q(0.5) / max)),
                target = 0.5f,
                status = Targets.startStatus(p95, target),
            )
        }
        return StartupData(
            gate = Gate.Open,
            bars =
                persistentListOf(
                    bar("Cold start", cold, Targets.COLD_START_US),
                    bar("Warm start", warm, Targets.WARM_START_US),
                ),
            tiles =
                persistentListOf(
                    TileData("First frame p95", Fmt.ms(first.q(0.95))),
                    TileData("Fully drawn p95", Fmt.ms(full.q(0.95))),
                    TileData(
                        "Baseline profile",
                        c.src.gauge(M.START_PROFILE)?.let { "status $it" } ?: "unknown",
                    ),
                ),
        )
    }

    fun memory(c: BuildCtx): MemoryData {
        val java = c.src.gauge(M.JAVA)
        val native = c.src.gauge(M.NATIVE)
        val pss = c.src.gauge(M.PSS)
        val mlBytes = c.src.gaugeSum(M.ML_RESIDENT)
        val mlBudget = c.src.gaugeSum(M.ML_BUDGET)
        val gate = c.gate(java != null || pss != null || mlBytes != null)
        if (gate != Gate.Open) return MemoryData(gate = gate)

        val pssKib = pss ?: 0L
        val javaKib = java ?: 0L
        val nativeKib = native ?: 0L
        val other = (pssKib - javaKib - nativeKib).coerceAtLeast(0L)
        val sum = (javaKib + nativeKib + other).coerceAtLeast(1L)
        return MemoryData(
            gate = Gate.Open,
            stack =
                persistentListOf(
                    Seg("Java", Fmt.kib(javaKib), Fmt.coarse(javaKib.toFloat() / sum)),
                    Seg("Native", Fmt.kib(nativeKib), Fmt.coarse(nativeKib.toFloat() / sum)),
                    Seg("Graphics and code", Fmt.kib(other), Fmt.coarse(other.toFloat() / sum)),
                ),
            pss =
                if (pss == null) null
                else
                    MeterData(
                        label = "App memory (PSS)",
                        valueText = "${Fmt.kib(pssKib)} of ${Fmt.kib(Targets.PSS_CEILING_KIB)}",
                        ratio = Fmt.coarse(clamp01(pssKib.toDouble() / Targets.PSS_CEILING_KIB)),
                        tick = 1f,
                        status = Targets.pssStatus(pssKib),
                    ),
            ml =
                if (mlBytes == null) null
                else
                    MeterData(
                        label = "ML models resident",
                        valueText =
                            if (mlBudget != null && mlBudget > 0L)
                                "${Fmt.bytes(mlBytes)} of ${Fmt.bytes(mlBudget)}"
                            else Fmt.bytes(mlBytes),
                        ratio =
                            if (mlBudget != null && mlBudget > 0L)
                                Fmt.coarse(clamp01(mlBytes.toDouble() / mlBudget))
                            else 0f,
                        tick = if (mlBudget != null && mlBudget > 0L) 1f else -1f,
                    ),
            lmk = "${c.src.counter(M.EXIT_REASON, labelAt(0, "Lmk"))} killed for memory in range",
        )
    }

    fun thermal(c: BuildCtx): ThermalData {
        val head = c.src.gauge(M.ML_THERMAL)
        val series =
            if (c.src.isLive) c.live?.thermalSnapshot() ?: FloatArray(0)
            else c.src.gaugeSeries(M.ML_THERMAL)
        val gate = c.gate(head != null || series.isNotEmpty())
        if (gate != Gate.Open) return ThermalData(gate = gate)
        val v = head ?: 0L
        val zone =
            when {
                v >= Targets.BULK_OFF -> "Bulk work is off"
                v >= Targets.DUTY_STARTS -> "Duty cycling"
                else -> "Normal"
            }
        val charging = c.src.gauge(M.ML_CHARGING)
        return ThermalData(
            gate = Gate.Open,
            valueText = Fmt.fixed(v / 1000.0, 2),
            zoneText = zone,
            series =
                Series(
                    FloatArray(series.size) {
                        Fmt.coarse((series[it] / 1000f).coerceIn(0f, 1.2f) / 1.2f)
                    }
                ),
            zones =
                Series(
                    floatArrayOf(
                        Targets.DUTY_STARTS / 1000f / 1.2f,
                        Targets.BULK_OFF / 1000f / 1.2f,
                    )
                ),
            tiles =
                persistentListOf(
                    TileData("Battery", c.src.gauge(M.ML_BATTERY)?.let { "$it%" } ?: "–"),
                    TileData(
                        "Charging",
                        when (charging) {
                            null -> "–"
                            0L -> "No"
                            else -> "Yes"
                        },
                    ),
                    TileData("Governor", c.src.gauge(M.ML_Q_MODE)?.let { "mode $it" } ?: "–"),
                    TileData(
                        "Duty cycle",
                        c.src.gauge(M.ML_DUTY)?.let { Fmt.pct(it / 1000.0, 0) } ?: "–",
                    ),
                ),
        )
    }

    fun indexing(c: BuildCtx): IndexingData {
        val rate = c.src.gauge(M.ML_BULK)
        val charging = c.src.gauge(M.ML_CHARGING)
        val head = c.src.gauge(M.ML_THERMAL) ?: 0L
        val gate = c.gate(rate != null)
        if (gate != Gate.Open) return IndexingData(gate = gate)
        val status =
            when {
                head >= Targets.BULK_OFF -> "Paused: the device is warm"
                charging == 0L -> "Waiting for a charger"
                (rate ?: 0L) == 0L -> "Nothing queued"
                else -> "Indexing in the background"
            }
        return IndexingData(
            gate = Gate.Open,
            meters =
                persistentListOf(
                    MeterData(
                        label = "Bulk work",
                        valueText = "${rate ?: 0} assets per minute",
                        ratio = Fmt.coarse(clamp01((rate ?: 0L) / 120.0)),
                    )
                ),
            statusLine = status,
        )
    }

    /** Always a 7 day read, whatever the range chip says ("Exits, 7 days"). */
    fun exits(week: MetricSource): List<TileData> {
        fun n(vararg reasons: String): Long = reasons.sumOf { r ->
            week.counter(M.EXIT_REASON, labelAt(0, r))
        }
        return listOf(
            TileData(
                "Crashes",
                n("Crash", "NativeCrash").toString(),
                statusOfCount(n("Crash", "NativeCrash")),
            ),
            TileData("ANRs", n("Anr").toString(), statusOfCount(n("Anr"))),
            TileData("Killed for memory", n("Lmk").toString(), statusOfCount(n("Lmk"))),
            TileData("Background freezes", n("Freezer").toString()),
        )
    }

    private fun statusOfCount(n: Long) = if (n == 0L) Status.Ok else Status.Over

    fun footer(level: Int, usedBytes: Long, levelOff: Boolean = level == 0): FooterData =
        FooterData(
            levelText = "Recording level: ${app.luma.core.telemetry.Level.name(level)}",
            bytesText = "${Fmt.bytes(usedBytes)} of 8 MiB used",
            levelOff = levelOff,
        )
}
