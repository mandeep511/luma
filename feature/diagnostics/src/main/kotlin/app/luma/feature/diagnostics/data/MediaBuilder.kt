package app.luma.feature.diagnostics.data

import app.luma.feature.diagnostics.model.BarListData
import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.model.MeterData
import app.luma.feature.diagnostics.model.MeterListData
import app.luma.feature.diagnostics.model.RangeBarData
import app.luma.feature.diagnostics.model.Seg
import app.luma.feature.diagnostics.model.Series
import app.luma.feature.diagnostics.model.Status
import app.luma.feature.diagnostics.model.TableData
import app.luma.feature.diagnostics.model.TableSlot
import app.luma.feature.diagnostics.model.TiersData
import app.luma.feature.diagnostics.model.TileData
import app.luma.feature.diagnostics.model.TileGridData
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Media tab (diagnostics.md section 4.3). Dimension values come from the series themselves. */
object MediaBuilder {
    private val Tiers = listOf("Memory", "Disk", "Provider", "Decode")

    fun tiers(c: BuildCtx): TiersData {
        val counts = Tiers.map { c.src.counter(M.THUMB_LOOKUP, labelAt(0, it)) }
        val total = counts.sum()
        val gate = c.gate(total > 0L)
        if (gate != Gate.Open) return TiersData(gate = gate)
        val served = (counts[0] + counts[1]).toDouble() / total
        val spark =
            Series(
                c.src.ratioSeries(
                    M.THUMB_LOOKUP,
                    { it.getOrNull(0) == "Memory" || it.getOrNull(0) == "Disk" },
                    M.THUMB_LOOKUP,
                    AnyLabels,
                )
            )
        return TiersData(
            gate = Gate.Open,
            heroText = Fmt.pct(served, 0),
            heroCaption = "of thumbnails served without decoding",
            spark = spark,
            segs =
                Tiers.indices
                    .map { i ->
                        Seg(
                            Tiers[i],
                            Fmt.pct(counts[i].toDouble() / total, 0),
                            Fmt.coarse((counts[i].toDouble() / total).toFloat()),
                            emphasis = Tiers[i] == "Decode",
                        )
                    }
                    .toImmutableList(),
        )
    }

    fun decode(c: BuildCtx): BarListData {
        val formats = c.src.seriesOf(M.THUMB_DECODE).mapNotNull { it.getOrNull(0) }.distinct()
        val rows = formats.mapNotNull { f ->
            val h = c.src.histogram(M.THUMB_DECODE, labelAt(0, f)) ?: return@mapNotNull null
            Triple(f, h.q(0.95), h.q(0.5))
        }
        val gate = c.gate(rows.isNotEmpty())
        if (gate != Gate.Open) return BarListData(gate = gate)
        val max = rows.maxOf { it.second }.coerceAtLeast(1.0)
        return BarListData(
            gate = Gate.Open,
            bars =
                rows
                    .sortedByDescending { it.second }
                    .map { (f, p95, p50) ->
                        RangeBarData(
                            label = f,
                            valueText = "p95 ${Fmt.ms(p95)}",
                            p95 = Fmt.coarse(clamp01(p95 / max)),
                            p50 = Fmt.coarse(clamp01(p50 / max)),
                        )
                    }
                    .toImmutableList(),
        )
    }

    fun queue(c: BuildCtx): TableSlot {
        val prios = c.src.seriesOf(M.THUMB_QUEUE).mapNotNull { it.getOrNull(0) }.distinct()
        val rows = prios.mapNotNull { p ->
            val h = c.src.histogram(M.THUMB_QUEUE, labelAt(0, p)) ?: return@mapNotNull null
            val inflight = c.src.gauge(key(M.THUMB_INFLIGHT, p))
            persistentListOf(p, inflight?.toString() ?: "–", Fmt.ms(h.q(0.95))).toImmutableList()
        }
        val gate = c.gate(rows.isNotEmpty())
        return TableSlot(
            gate,
            TableData(
                headers = persistentListOf("Priority", "In flight", "Wait p95"),
                rows = rows.toImmutableList(),
            ),
        )
    }

    fun caches(c: BuildCtx): MeterListData {
        val mem = c.src.gauge(M.THUMB_MEM)
        val disk = c.src.gauge(M.THUMB_DISK)
        val gate = c.gate(mem != null || disk != null)
        if (gate != Gate.Open) return MeterListData(gate = gate)
        // Budgets live in CacheBudgets (:core:imageloading); until it publishes them as gauges the
        // meters show the value only (ratio < 0 draws no bar).
        return MeterListData(
            gate = Gate.Open,
            meters =
                listOfNotNull(
                        mem?.let { MeterData("Thumbnail memory cache", Fmt.bytes(it), -1f) },
                        disk?.let { MeterData("Thumbnail disk cache", Fmt.bytes(it), -1f) },
                    )
                    .toImmutableList(),
        )
    }

    fun database(c: BuildCtx): Pair<BarListData, TileGridData> {
        val stmts = c.src.seriesOf(M.DB_STEP).mapNotNull { it.getOrNull(0) }.distinct()
        val ranked =
            stmts
                .mapNotNull { s ->
                    c.src.histogram(M.DB_STEP, labelAt(0, s))?.let {
                        Triple(s, it.q(0.95), it.q(0.5))
                    }
                }
                .sortedByDescending { it.second }
                .take(5)
        val main = c.src.counter(M.DB_MAIN)
        val wal = c.src.gauge(M.DB_WAL)
        val size = c.src.gauge(M.DB_SIZE)
        val ckpt = c.src.histogram(M.DB_CHECKPOINT)
        val gate = c.gate(ranked.isNotEmpty() || wal != null)
        if (gate != Gate.Open) return BarListData(gate = gate) to TileGridData(gate = gate)
        val max = ranked.maxOfOrNull { it.second }?.coerceAtLeast(1.0) ?: 1.0
        return BarListData(
            Gate.Open,
            ranked
                .map { (s, p95, p50) ->
                    RangeBarData(
                        s,
                        "p95 ${Fmt.ms(p95)}",
                        Fmt.coarse(clamp01(p95 / max)),
                        Fmt.coarse(clamp01(p50 / max)),
                    )
                }
                .toImmutableList(),
        ) to
            TileGridData(
                Gate.Open,
                persistentListOf(
                    TileData(
                        "Main-thread queries",
                        main.toString(),
                        if (main == 0L) Status.Ok else Status.Over,
                    ),
                    TileData("WAL", wal?.let { Fmt.kib(it) } ?: "–"),
                    TileData("Database", size?.let { Fmt.kib(it) } ?: "–"),
                    TileData("Checkpoint p95", Fmt.ms(ckpt.q(0.95))),
                ),
            )
    }

    fun sync(c: BuildCtx): Pair<TileGridData, TableSlot> {
        val inc = c.src.counter(M.SYNC_RUN, labelAt(0, "Incremental"))
        val full = c.src.counter(M.SYNC_RUN, labelAt(0, "Full"))
        val obs = c.src.histogram(M.SYNC_OBSERVER)
        val lag = c.src.gauge(M.SYNC_LAG)
        val providers = c.src.seriesOf(M.SYNC_WALK).mapNotNull { it.getOrNull(0) }.distinct()
        val walk = providers.mapNotNull { p ->
            c.src.histogram(M.SYNC_WALK, labelAt(0, p))?.let {
                persistentListOf(p, Fmt.ms(it.q(0.5)), Fmt.ms(it.q(0.95))).toImmutableList()
            }
        }
        val gate = c.gate(inc + full > 0L || obs != null || lag != null)
        if (gate != Gate.Open) return TileGridData(gate = gate) to TableSlot(gate)
        return TileGridData(
            Gate.Open,
            persistentListOf(
                TileData("Incremental runs", inc.toString()),
                TileData("Full runs", full.toString()),
                TileData("Change to visible p95", Fmt.ms(obs.q(0.95))),
                TileData("Generation lag", lag?.toString() ?: "–"),
            ),
        ) to
            TableSlot(
                Gate.Open,
                TableData(
                    headers = persistentListOf("Provider", "Walk p50", "Walk p95"),
                    rows = walk.toImmutableList(),
                    emptyText = "No folder walks in this range",
                ),
            )
    }
}
