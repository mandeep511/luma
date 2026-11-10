package app.luma.feature.diagnostics.data

import app.luma.core.telemetry.HistogramData
import app.luma.core.telemetry.Level
import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.model.HistogramView
import app.luma.feature.diagnostics.model.MultipleData
import app.luma.feature.diagnostics.model.PhasesData
import app.luma.feature.diagnostics.model.Seg
import app.luma.feature.diagnostics.model.Series
import app.luma.feature.diagnostics.model.Status
import app.luma.feature.diagnostics.model.TableData
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** Frames tab (diagnostics.md section 4.2). */
object FramesBuilder {
    val Screens =
        listOf(
            "All",
            "DateScrub",
            "Folders",
            "Explore",
            "Search",
            "People",
            "Viewer",
            "Editor",
            "Wardrobe",
            "Sources",
            "Other",
        )
    val Modes = listOf("Scroll", "Fling", "Scrub", "Pinch", "Drag")

    /**
     * `screen == null` and `mode == null` mean "all". Diagnostics' own frames are always excluded.
     */
    fun filter(screen: String?, mode: String?): LabelFilter = { l ->
        Product(l) &&
            (screen == null || l.getOrNull(0) == screen) &&
            (mode == null || l.getOrNull(1) == mode)
    }

    fun distribution(c: BuildCtx, screen: String?, mode: String?): HistogramView {
        val h = c.src.histogram(M.FRAME_TOTAL_US, filter(screen, mode))
        val gate = c.gate(h != null)
        if (gate != Gate.Open || h == null) return HistogramView(gate = gate)
        val scheme = h.scheme
        val counts = FloatArray(scheme.size)
        for (i in h.buckets.indices) counts[h.buckets[i]] = h.counts[i].toFloat()
        fun at(us: Double): Float {
            val idx = scheme.indexOf(us.toLong())
            return idx + 0.5f
        }
        val labels = ArrayList<String>(scheme.size)
        for (b in 0 until scheme.size) {
            labels.add(
                "${Fmt.msBare(scheme.lowerBound(b).toDouble())} to ${Fmt.ms(scheme.upperBound(b).toDouble())}"
            )
        }
        val deadline = c.deadlineUs
        val over =
            h.counts.indices
                .filter { scheme.lowerBound(h.buckets[it]) >= deadline }
                .sumOf { h.counts[it] }
        return HistogramView(
            gate = Gate.Open,
            counts = Series(counts),
            deadlineAt = at(deadline),
            p50At = at(h.q(0.50)),
            p95At = at(h.q(0.95)),
            p99At = at(h.q(0.99)),
            loLabel = Fmt.ms(scheme.lowerBound(0).toDouble()),
            hiLabel = Fmt.ms(scheme.upperBound(scheme.size - 1).toDouble()),
            bucketLabels = labels.toImmutableList(),
            summary =
                "p50 ${Fmt.ms(h.q(0.5))}, p95 ${Fmt.ms(h.q(0.95))}, p99 ${Fmt.ms(h.q(0.99))}; " +
                    "${Fmt.pct(over.toDouble() / h.count, 1)} past the ${Fmt.ms(deadline)} deadline",
            total = h.count,
            sampleCaveat = if (h.count < 100L) "Based on only ${h.count} frames" else "",
        )
    }

    /** p95 per window for four slices; Live shows the single current value per slice. */
    fun multiples(c: BuildCtx): List<MultipleData> {
        val slices =
            listOf(
                "Scroll" to filter(null, "Scroll"),
                "Scrub" to filter(null, "Scrub"),
                "Viewer" to filter("Viewer", null),
                "Editor" to filter("Editor", null),
            )
        val dl = (c.deadlineUs / 14_000.0).toFloat()
        return slices.map { (label, f) ->
            val s = c.src.quantileSeries(M.FRAME_TOTAL_US, 0.95, f)
            val live = c.src.histogram(M.FRAME_TOTAL_US, f).q(0.95)
            val series =
                if (c.src.isLive) FloatArray(0)
                else FloatArray(s.size) { Fmt.coarse((s[it] / 14_000f).coerceIn(0f, 1f)) }
            val now = if (series.isNotEmpty()) s.last().toDouble() else live
            MultipleData(label, Series(series), if (now.isNaN()) "No data yet" else Fmt.ms(now), dl)
        }
    }

    fun phases(c: BuildCtx, nowMs: Long): PhasesData {
        val names = listOf("Input", "Anim", "Layout", "Draw", "Sync", "Swap")
        val means = names.map { c.src.histogram(M.FRAME_PHASE, labelAt(0, it))?.mean }
        val any = means.any { it != null }
        val gate = c.gate(any, needsFull = true)
        if (gate != Gate.Open) return PhasesData(gate = gate)
        val total = means.sumOf { it ?: 0.0 }.coerceAtLeast(1.0)
        val max = means.maxOf { it ?: 0.0 }
        val segs =
            names.indices.map { i ->
                val m = means[i] ?: 0.0
                Seg(
                    names[i],
                    Fmt.ms(m),
                    Fmt.coarse((m / total).toFloat()),
                    emphasis = m == max && m > 0.0,
                )
            }
        val jank = c.src.events(M.FRAME_JANK).takeLast(3).reversed()
        val rows = jank.map { e ->
            val ctx = e.b.toInt()
            val screen = Screens.getOrElse(ctx ushr 8) { "Other" }
            val mode =
                (listOf("Idle", "Scroll", "Fling", "Scrub", "Pinch", "Drag", "Animating"))
                    .getOrElse(ctx and 0xFF) { "Idle" }
            persistentListOf(Fmt.ago(nowMs, e.tsMs), "$screen, $mode", Fmt.ms(e.a.toDouble()))
                .toImmutableList()
        }
        return PhasesData(
            gate = Gate.Open,
            segs = segs.toImmutableList(),
            jank =
                TableData(
                    headers = persistentListOf("When", "Where", "Overrun"),
                    rows = rows.toImmutableList(),
                    rowStatus = rows.map { Status.Over }.toImmutableList(),
                    emptyText = "No janky frames were logged in this range",
                ),
        )
    }

    /** Percentile marker position for a [HistogramData] (used by tests). */
    internal fun markerAt(h: HistogramData, p: Double): Float =
        h.scheme.indexOf(h.percentile(p).toLong()) + 0.5f

    internal val needsFull = Level.FULL
}
