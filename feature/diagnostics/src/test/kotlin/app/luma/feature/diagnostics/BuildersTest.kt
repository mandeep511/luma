package app.luma.feature.diagnostics

import app.luma.core.telemetry.BucketScheme
import app.luma.core.telemetry.HistogramData
import app.luma.core.telemetry.Level
import app.luma.core.telemetry.live.LaneSource
import app.luma.feature.diagnostics.data.AnyLabels
import app.luma.feature.diagnostics.data.BuildCtx
import app.luma.feature.diagnostics.data.EventPoint
import app.luma.feature.diagnostics.data.Fmt
import app.luma.feature.diagnostics.data.LabelFilter
import app.luma.feature.diagnostics.data.M
import app.luma.feature.diagnostics.data.MetricSource
import app.luma.feature.diagnostics.data.OverviewBuilder
import app.luma.feature.diagnostics.data.Targets
import app.luma.feature.diagnostics.model.Gate
import app.luma.feature.diagnostics.model.Series
import app.luma.feature.diagnostics.model.Status
import app.luma.feature.diagnostics.state.LaneAccumulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A source backed by maps keyed by metric name, ignoring label filters except by prefix list. */
private class FakeSource(
    private val counters: Map<String, Long> = emptyMap(),
    private val hists: Map<String, HistogramData> = emptyMap(),
    private val gauges: Map<String, Long> = emptyMap(),
    override val isLive: Boolean = true,
) : MetricSource {
    override val hasAnyData = true

    override fun counter(name: String, filter: LabelFilter) = counters[name] ?: 0L

    override fun histogram(name: String, filter: LabelFilter) = hists[name]

    override fun gauge(key: String) = gauges[key]

    override fun seriesOf(name: String) =
        (counters.keys + hists.keys).filter { it == name }.map { emptyList<String>() }

    override fun counterSeries(name: String, filter: LabelFilter) = FloatArray(0)

    override fun ratioSeries(
        num: String,
        numFilter: LabelFilter,
        den: String,
        denFilter: LabelFilter,
    ) = FloatArray(0)

    override fun quantileSeries(name: String, p: Double, filter: LabelFilter) = FloatArray(0)

    override fun gaugeSeries(key: String) = FloatArray(0)

    override fun events(name: String) = emptyList<EventPoint>()
}

private fun hist(vararg valuesUs: Long): HistogramData {
    val s = BucketScheme(2, 250L, 64_000L)
    val counts = java.util.TreeMap<Int, Long>()
    for (v in valuesUs) counts.merge(s.indexOf(v), 1L, Long::plus)
    return HistogramData(s, counts.keys.toIntArray(), counts.values.toLongArray(), valuesUs.sum())
}

class BuildersTest {
    private fun ctx(src: MetricSource, level: Int = Level.FULL) = BuildCtx(src, level, 0L, 16_667.0)

    @Test
    fun missedStatusThresholdsFollowTheSpec() {
        assertEquals(Status.Ok, Targets.missedStatus(0.006))
        assertEquals(Status.Near, Targets.missedStatus(0.0085))
        assertEquals(Status.Over, Targets.missedStatus(0.01))
        assertEquals(Status.None, Targets.missedStatus(Double.NaN))
    }

    @Test
    fun heroShowsRoundedRatioAndStatus() {
        val src =
            FakeSource(
                counters = mapOf(M.FRAME_TOTAL to 1000L, M.FRAME_MISSED to 12L),
                hists = mapOf(M.FRAME_OVERRUN to hist(250, 250, 250, 4_000)),
            )
        val h = OverviewBuilder.hero(ctx(src), LongArray(600), 0)
        assertEquals(Gate.Open, h.gate)
        assertEquals("1.20%", h.valueText)
        assertEquals(Status.Over, h.status)
        assertEquals(3, h.tiles.size)
    }

    @Test
    fun equalInputsGiveEqualDataSoSlotsDoNoWork() {
        val src =
            FakeSource(
                counters = mapOf(M.FRAME_TOTAL to 1000L, M.FRAME_MISSED to 3L),
                hists = mapOf(M.FRAME_OVERRUN to hist(250, 500)),
            )
        val a = OverviewBuilder.hero(ctx(src), LongArray(600), 0)
        val b = OverviewBuilder.hero(ctx(src), LongArray(600), 0)
        assertEquals(a, b)
    }

    @Test
    fun noFramesGivesAGateNotZero() {
        val h = OverviewBuilder.hero(ctx(FakeSource()), LongArray(600), 0)
        assertEquals(Gate.NoData, h.gate)
    }

    @Test
    fun levelOffWithNoHistoryExplainsItself() {
        class Empty : MetricSource by FakeSource() {
            override val hasAnyData = false
        }
        val h = OverviewBuilder.hero(ctx(Empty(), Level.OFF), LongArray(600), 0)
        assertEquals(Gate.LevelOff, h.gate)
    }

    @Test
    fun formattingIsRoundedToTheDisplayedPrecision() {
        assertEquals("0.0 ms", Fmt.ms(40.0))
        assertEquals("2.5 ms", Fmt.ms(2_500.0))
        assertEquals("120 ms", Fmt.ms(120_000.0))
        assertEquals("1.0 s", Fmt.ms(1_000_000.0))
        assertEquals("12.5 MiB", Fmt.bytes(13_107_200L))
        assertEquals("5:00", Fmt.clock(300_000L))
        assertEquals(0.25f, Fmt.coarse(0.2501f, 4))
    }

    @Test
    fun seriesComparesByContent() {
        assertEquals(Series(floatArrayOf(1f, 2f)), Series(floatArrayOf(1f, 2f)))
        assertTrue(Series(floatArrayOf(1f)) != Series(floatArrayOf(2f)))
    }

    @Test
    fun laneAccumulatorKeepsDeltasAndDropsOldQuanta() {
        var seq = 0L
        val src = LaneSource { since, batch ->
            batch.alive = true
            batch.count = 1
            batch.firstSeq = since
            batch.words[0] = 1_000_000_000L * (seq + 1)
            batch.words[1] = 500L // dur 500 us
            batch.words[2] = seq
            seq++
            batch.nextSeq = since + 1
        }
        val acc = LaneAccumulator(src, 8)
        repeat(3) { acc.pull() }
        val out = LongArray(8 * 3)
        val inWindow = acc.window(nowNanos = 3_000_500_000L, windowNs = 1_500_000_000L, out = out)
        assertEquals(2, inWindow) // quanta at 2 s and 3 s; the one at 1 s ended before the window
        assertEquals(1L, out[2]) // job ids 1 and 2 are in the window, oldest first
    }

    @Test
    fun anyLabelsMatchesEverything() {
        assertTrue(AnyLabels(listOf("x")))
    }
}
