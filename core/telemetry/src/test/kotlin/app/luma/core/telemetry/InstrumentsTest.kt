package app.luma.core.telemetry

import java.io.File
import java.lang.reflect.Modifier
import org.junit.After
import org.junit.Test

enum class Color {
    Red,
    Green,
    Blue,
}

object LevelProbe : MetricGroup("probe") {
    val basic = counter("basic")
    val full = counter("full", minLevel = Level.FULL)
    val debug = counter("debug", minLevel = Level.DEBUG)
    val byColor = counter("by_color", dim<Color>())
    val pair = counter("pair", dim<Color>(), dim<Mode>())
    val hist = histogram("lat_us", MetricUnit.Micros, 10L..1_000_000L, dim<Color>())
    val ms = histogram("lat_ms", MetricUnit.Millis, 1L..10_000L)
    val gauge = gauge("g", MetricUnit.Count)
    val colorGauge = gauge("gc", MetricUnit.Count, dim<Color>())
    val span = span("sp", sample = Sample.oneIn(4))
    val spanC = span("spc", dim<Color>())
    val ev = event("ev", minLevel = Level.FULL, sampleWith = Sample.oneIn(4))
    val err = event("err", minLevel = Level.BASIC, protected = true)
    val affine = counter("affine", writer = Writer.Affine)
}

class InstrumentsTest {
    @After fun tearDown() = Telemetry.stop()

    private fun snap(r: Registry): LongArray =
        LongArray(r.stripedSlots).also { Cells.snapshotStriped(it) }

    private fun value(r: Registry, s: LongArray, key: String): Long {
        val series = r.series.first { it.key == key }
        return if (series.metric.affine)
            LongArray(r.affineSlots).also { Cells.snapshotAffine(it) }[series.slot]
        else s[series.slot]
    }

    @Test
    fun countersLandInTheirDimensionSlot() {
        val r = Telemetry.start(listOf(LevelProbe))
        LevelProbe.byColor.inc(Color.Green)
        LevelProbe.byColor.add(Color.Blue, 41)
        LevelProbe.pair.inc(Color.Blue, Mode.Fling)
        LevelProbe.pair.add(Color.Red, Mode.Idle, 5)
        LevelProbe.affine.add(7)
        val s = snap(r)
        assertEquals(0L, value(r, s, "probe.by_color{Red}"))
        assertEquals(1L, value(r, s, "probe.by_color{Green}"))
        assertEquals(41L, value(r, s, "probe.by_color{Blue}"))
        assertEquals(1L, value(r, s, "probe.pair{Blue,Fling}"))
        assertEquals(5L, value(r, s, "probe.pair{Red,Idle}"))
        assertEquals(7L, value(r, s, "probe.affine"))
    }

    @Test
    fun histogramRecordsBucketAndSumAndConvertsUnits() {
        val r = Telemetry.start(listOf(LevelProbe))
        LevelProbe.hist.record(Color.Red, 1_000)
        LevelProbe.hist.record(Color.Red, 1_000)
        LevelProbe.hist.record(Color.Red, -5) // clamps to bucket 0, contributes 0 to the sum
        LevelProbe.hist.recordNanos(Color.Blue, 2_500_000) // 2500 us
        LevelProbe.ms.recordNanos(3_000_000) // 3 ms
        val s = snap(r)
        val red = r.series.first { it.key == "probe.lat_us{Red}" }
        val sc = LevelProbe.hist.scheme
        assertEquals(2L, s[red.slot + sc.indexOf(1_000)])
        assertEquals(1L, s[red.slot + 0])
        assertEquals(2_000L, s[red.slot + sc.size])
        val blue = r.series.first { it.key == "probe.lat_us{Blue}" }
        assertEquals(2_500L, s[blue.slot + sc.size])
        val ms = r.series.first { it.key == "probe.lat_ms" }
        assertEquals(3L, s[ms.slot + LevelProbe.ms.scheme.size])
    }

    @Test
    fun timeRecordsElapsedAndReturnsTheBlockValue() {
        val r = Telemetry.start(listOf(LevelProbe))
        val v =
            LevelProbe.ms.time {
                Thread.sleep(3)
                42
            }
        assertEquals(42, v)
        val s = snap(r)
        val ms = r.series.first { it.key == "probe.lat_ms" }
        assertTrue(s[ms.slot + LevelProbe.ms.scheme.size] >= 3L, "sum should hold at least 3 ms")
    }

    @Test
    fun levelOffRecordsNothingAndFullOnlyMetricsStopAtBasic() {
        val r = Telemetry.start(listOf(LevelProbe), TelemetryConfig(level = Level.OFF))
        LevelProbe.basic.inc()
        LevelProbe.hist.record(Color.Red, 5)
        LevelProbe.gauge.set(5)
        LevelProbe.ev.emit(1, 2)
        assertTrue(snap(r).all { it == 0L }, "Off must not touch any cell")
        assertEquals(0, Cells.ring.drain { _, _, _, _, _ -> })
        assertTrue(Cells.gaugeLast.get(0) == Long.MIN_VALUE, "Off must not set gauges")

        Telemetry.level = Level.FULL
        LevelProbe.basic.inc()
        LevelProbe.full.inc()
        LevelProbe.debug.inc()
        var s = snap(r)
        assertEquals(1L, value(r, s, "probe.basic"))
        assertEquals(1L, value(r, s, "probe.full"))
        assertEquals(0L, value(r, s, "probe.debug"))

        Telemetry.level = Level.BASIC // downgrade: Full-only series stop
        LevelProbe.basic.inc()
        LevelProbe.full.inc()
        s = snap(r)
        assertEquals(2L, value(r, s, "probe.basic"))
        assertEquals(1L, value(r, s, "probe.full"))

        Telemetry.level = Level.DEBUG
        LevelProbe.debug.inc()
        assertEquals(1L, value(r, snap(r), "probe.debug"))
        var ran = false
        debugOnly { ran = true }
        assertTrue(ran)
        Telemetry.level = Level.FULL
        ran = false
        debugOnly { ran = true }
        assertFalse(ran)
    }

    @Test
    fun metricsOutsideTheStartedRegistryAreDroppedSilently() {
        class Orphan : MetricGroup("orphan") {
            val c = counter("c")
            val h = histogram("h", MetricUnit.Count, 1L..10L)
            val g = gauge("g", MetricUnit.Count)
            val e = event("e")
        }
        val o = Orphan()
        Telemetry.start(listOf(ThumbTelemetry)) // Orphan is not registered
        o.c.inc()
        o.h.record(1)
        o.g.set(1)
        o.e.emit(1, 1)
        // no exception, nothing recorded
        assertEquals(0, Cells.ring.drain { _, _, _, _, _ -> })
    }

    @Test
    fun recordingBeforeStartIsANoOp() {
        Telemetry.stop()
        FrameTelemetry.total.inc(Screen.All, Mode.Idle) // never started in this state
    }

    @Test
    fun gaugesPushAndPull() {
        val r = Telemetry.start(listOf(LevelProbe))
        LevelProbe.gauge.set(10)
        LevelProbe.gauge.set(30)
        LevelProbe.gauge.set(20)
        val gi = r.series.first { it.key == "probe.g" }.let { it.metric.base + it.index }
        assertEquals(20L, Cells.gaugeLast.get(gi))
        assertEquals(30L, Cells.gaugeMax.get(gi))
        LevelProbe.colorGauge.bind(Color.Green) { 99L }
        assertEquals(99L, LevelProbe.colorGauge.sources.get(Color.Green.ordinal).read())
    }

    @Test
    fun eventsDrainInOrderAndDropWhenFull() {
        Telemetry.start(listOf(LevelProbe), TelemetryConfig(ringCapacity = 8))
        for (i in 0 until 8) LevelProbe.ev.emit(i.toLong(), i * 10L)
        LevelProbe.ev.emit(99, 99) // ring full -> dropped and counted
        val got = ArrayList<Long>()
        assertEquals(8, Cells.ring.drain { _, _, _, a, _ -> got.add(a) })
        assertEquals((0L until 8L).toList(), got)
        val s = snap(Cells.registry!!)
        assertEquals(1L, value(Cells.registry!!, s, "tel.events_dropped"))
        // The ring is reusable after a drain.
        LevelProbe.ev.emit(5, 6)
        assertEquals(1, Cells.ring.drain { _, _, _, _, _ -> })
    }

    @Test
    fun protectedEventsAreRateCappedNotSampled() {
        val r = Telemetry.start(listOf(LevelProbe))
        repeat(80) { LevelProbe.err.emit(it.toLong(), 0) }
        assertEquals(Cells.PROTECTED_EVENTS_PER_WINDOW, Cells.ring.drain { _, _, _, _, _ -> })
        assertEquals(30L, value(r, snap(r), "tel.events_dropped"))
    }

    @Test
    fun samplingIsDeterministicAndKeepsAllPhasesOfASampledJob() {
        val s = Sample.oneIn(8)
        var kept = 0
        for (id in 0L until 80_000L) {
            val k = s.keeps(id)
            assertEquals(k, s.keeps(id))
            if (k) kept++
        }
        assertTrue(kept in 8_000..12_000, "about 1 in 8 kept, got $kept")
        for (id in 0L until 1000L) {
            assertEquals(LevelProbe.span.isSampled(id), LevelProbe.span.sample.keeps(id))
        }
        Telemetry.start(listOf(LevelProbe))
        var emitted = 0
        for (id in 0L until 4000L) {
            LevelProbe.ev.emitSampled(id, 0, id, 0)
            if (LevelProbe.ev.sample.keeps(id)) emitted++
        }
        assertEquals(emitted, Cells.ring.drain { _, _, _, _, _ -> })
        assertTrue(Sample.All.keeps(12345))
    }

    @Test
    fun spansRecordMicrosecondsAndDisabledSpansRecordNothing() {
        val r = Telemetry.start(listOf(LevelProbe))
        val st = LevelProbe.span.begin()
        Thread.sleep(2)
        LevelProbe.span.end(st)
        LevelProbe.spanC.end(LevelProbe.spanC.begin(), Color.Blue)
        val s = snap(r)
        val sp = r.series.first { it.key == "probe.sp" }
        assertTrue(s[sp.slot + LevelProbe.span.scheme.size] >= 2_000L, "span sum >= 2000 us")
        Telemetry.level = Level.BASIC // spans are Full
        val before = snap(r).sum()
        LevelProbe.span.end(LevelProbe.span.begin())
        assertEquals(before, snap(r).sum())
    }

    @Test
    fun registryEnforcesNameRulesDuplicatesAndCaps() {
        class Bad : MetricGroup("bad") {
            val ok = counter("ok")
            val upper = counter("Upper")
            val long = counter("x".repeat(60))
            val first = counter("dup")
            val second = counter("dup")
            val huge = counter("huge", dim<Stmt>(), dim<Stmt>()) // 1024 series
        }
        val bad = Bad()
        val r = Telemetry.start(listOf(bad))
        assertEquals(4, r.rejected)
        assertEquals(4L, value(r, snap(r), "tel.series_overflow"))
        bad.upper.inc() // rejected metrics never record
        bad.ok.inc()
        assertEquals(1L, value(r, snap(r), "bad.ok"))
        assertFalse(r.series.any { it.key.startsWith("bad.Upper") })
        assertFailsWith<IllegalStateException> {
            Telemetry.start(listOf(Bad()), TelemetryConfig(strict = true))
        }
    }

    @Test
    fun registryCapsTotalSeries() {
        val groups =
            (0 until 40).map { n ->
                object : MetricGroup("big$n") {
                    val a = counter("a", dim<Stmt>(), dim<Format>()) // 256 series each
                }
            }
        val r = Telemetry.start(groups)
        assertTrue(r.series.size <= Registry.MAX_SERIES)
        assertTrue(r.rejected > 0)
    }

    @Test
    fun recordApiHasNoStringOrFileParameters() {
        val classes =
            listOf(
                Counter0::class,
                Counter1::class,
                Counter2::class,
                Histogram0::class,
                Histogram1::class,
                Histogram2::class,
                Gauge0::class,
                Gauge1::class,
                Span0::class,
                Span1::class,
                Event::class,
            )
        val banned =
            listOf(
                CharSequence::class.java,
                File::class.java,
                java.net.URI::class.java,
                java.nio.file.Path::class.java,
                Throwable::class.java,
            )
        for (k in classes) {
            for (m in k.java.methods) {
                if (!Modifier.isPublic(m.modifiers) || m.declaringClass == Any::class.java) continue
                if (m.declaringClass != k.java) continue
                for (p in m.parameterTypes) {
                    assertTrue(
                        banned.none { it.isAssignableFrom(p) },
                        "${k.simpleName}.${m.name} takes ${p.simpleName}",
                    )
                }
            }
        }
    }

    @Test
    fun uiContextPacksScreenAndMode() {
        UiContext.set(Screen.Viewer.ordinal, Mode.Pinch.ordinal)
        assertEquals(Screen.Viewer.ordinal, UiContext.screen)
        assertEquals(Mode.Pinch.ordinal, UiContext.mode)
    }

    @Test
    fun tracedRecordsAndBracketsTheTracer() {
        val r = Telemetry.start(listOf(LevelProbe))
        val log = ArrayList<String>()
        Telemetry.tracer =
            object : Tracer {
                override fun begin(label: String) {
                    log.add("b:$label")
                }

                override fun end() {
                    log.add("e")
                }
            }
        try {
            val v = traced(LevelProbe.ms) { 7 }
            assertEquals(7, v)
        } finally {
            Telemetry.tracer = NoopTracer
        }
        assertEquals(listOf("b:probe.lat_ms", "e"), log)
        val ms = r.series.first { it.key == "probe.lat_ms" }
        assertTrue(snap(r)[ms.slot + LevelProbe.ms.scheme.size] >= 0L)
    }
}
