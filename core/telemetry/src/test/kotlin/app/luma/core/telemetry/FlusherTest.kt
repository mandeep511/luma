package app.luma.core.telemetry

import app.luma.core.telemetry.codec.Accumulator
import app.luma.core.telemetry.codec.Block
import app.luma.core.telemetry.reader.TelemetryReader
import app.luma.core.telemetry.store.DirSource
import app.luma.core.telemetry.store.Tier
import java.io.File
import java.util.Random
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.After
import org.junit.Test

object FlushProbe : MetricGroup("fp") {
    val hits = counter("hits")
    val byMode = counter("by_mode", dim<Mode>())
    val lat = histogram("lat_us", MetricUnit.Micros, 10L..1_000_000L)
    val fullOnly = histogram("full_us", MetricUnit.Micros, 10L..1_000_000L, minLevel = Level.FULL)
    val depth = gauge("depth", MetricUnit.Count)
    val ev = event("ev", minLevel = Level.FULL)
    val err = event("err", minLevel = Level.BASIC, protected = true)
}

class FlusherTest {
    private val clock = FakeClock()
    private var flusher: Flusher? = null

    @After fun tearDown() = Telemetry.stop()

    private fun open(
        dir: File,
        level: Int = Level.FULL,
        groups: List<MetricGroup> = listOf(FlushProbe),
        freeSpace: () -> Long = { Long.MAX_VALUE },
        zone: java.time.ZoneId = java.time.ZoneId.of("UTC"),
    ): Flusher {
        val reg = Telemetry.start(groups, TelemetryConfig(level = level))
        return Flusher.open(reg, dir, clock, zone, freeSpace = freeSpace).also { flusher = it }
    }

    private fun minute() = clock.advance(60_000)

    @Test
    fun repeatedIdleTicksDoNotWriteSelfInstrumentationBlocks() {
        val dir = tempDir()
        val f = open(dir)
        FlushProbe.hits.inc()
        minute()
        f.tick()
        repeat(10) {
            minute()
            assertTrue(f.tick() == null, "idle tick $it writes no block")
        }
        f.persist(true)
        assertEquals(1, TelemetryReader(listOf(DirSource(dir))).blockCount(Tier.Minute))
    }

    @Test
    fun recordedValuesSurviveSnapshotDeltaPersistAndDecode() {
        val dir = tempDir()
        val f = open(dir)
        FlushProbe.hits.add(5)
        FlushProbe.byMode.add(Mode.Fling, 7)
        FlushProbe.lat.record(100)
        FlushProbe.lat.record(100)
        FlushProbe.lat.record(5_000)
        FlushProbe.depth.set(11)
        FlushProbe.depth.set(40)
        FlushProbe.depth.set(12)
        minute()
        val b1 = f.tick()!!
        FlushProbe.hits.add(3)
        minute()
        f.tick()
        minute()
        assertTrue(f.tick() == null, "an idle window writes no block")
        f.persist(true)

        val r = TelemetryReader(listOf(DirSource(dir)))
        assertEquals(listOf(5L, 3L), r.counterPoints("fp.hits", Tier.Minute).map { it.value })
        assertEquals(7L, r.counterTotal("fp.by_mode{Fling}", Tier.Minute))
        assertEquals(0L, r.counterTotal("fp.by_mode{Idle}", Tier.Minute))
        val h = r.histogram("fp.lat_us", Tier.Minute)!!
        assertEquals(3L, h.count)
        assertEquals(5_200L, h.sum)
        assertTrue(Math.abs(h.percentile(0.5) - 100.0) / 100.0 <= 0.0625)
        val g = r.gaugePoints("fp.depth", Tier.Minute).first()
        assertEquals(12L, g.last)
        assertEquals(40L, g.max)
        assertEquals(60, b1.durationSec)
        assertTrue(b1.flags and Block.PROCESS_START != 0)
    }

    @Test
    fun noUpdateIsLostAcrossAThousandInterleavedFlushes() {
        val dir = tempDir()
        val f = open(dir)
        val n = 3_000_000L
        val done = AtomicBoolean(false)
        val writer =
            TelemetryThreadFactory("fl").newThread {
                for (i in 0 until n) {
                    FlushProbe.hits.inc()
                    FlushProbe.lat.record(10 + (i and 0xFFF))
                }
                done.set(true)
            }
        writer.start()
        var ticks = 0
        while (ticks < 1000 || !done.get()) {
            minute()
            f.tick()
            ticks++
            if (ticks % 100 == 0) f.persist(false)
        }
        writer.join()
        minute()
        f.tick()
        f.persist(true)
        val r = TelemetryReader(listOf(DirSource(dir)))
        assertEquals(n, r.counterTotal("fp.hits", Tier.Minute))
        val h = r.histogram("fp.lat_us", Tier.Minute)!!
        assertEquals(n, h.count)
        var sum = 0L
        for (i in 0 until n) sum += 10 + (i and 0xFFF)
        assertEquals(sum, h.sum)
    }

    @Test
    fun hourRollupEqualsDirectAccumulationAndMergedMinutesKeepPercentiles() {
        val dir = tempDir()
        val start = clock.wall - clock.wall % 3_600_000L // align to an hour
        clock.wall = start
        val f = open(dir)
        val rnd = Random(3)
        f.recover()
        val scheme = FlushProbe.lat.scheme
        val rawCounts = java.util.TreeMap<Int, Long>()
        var rawSum = 0L
        var rawHits = 0L
        for (m in 0 until 120) { // two full hours
            repeat(1 + rnd.nextInt(30)) {
                val v = Math.exp(Math.log(3_000.0) + rnd.nextGaussian()).toLong()
                if (m < 60) {
                    rawCounts.merge(scheme.indexOf(v), 1L, Long::plus)
                    rawSum += v
                }
                FlushProbe.lat.record(v)
                if (m < 60) rawHits++
                if (m < 60) FlushProbe.hits.inc()
            }
            minute()
            f.tick()
            if (m % 5 == 4) f.persist(false)
        }
        minute()
        f.tick() // first flush after the second boundary closes hour 2
        f.persist(true)

        val r = TelemetryReader(listOf(DirSource(dir)))
        val hours = r.blockCount(Tier.Hour)
        assertEquals(2, hours)
        val h0Start = start / 60_000L
        // Hour 0 straight from the hour tier == the 60 minutes of data accumulated directly.
        val hourHist = r.histogram("fp.lat_us", Tier.Hour, h0Start, h0Start + 59)!!
        assertEquals(rawCounts.keys.toList(), hourHist.buckets.toList())
        assertEquals(rawCounts.values.toList(), hourHist.counts.toList())
        assertEquals(rawSum, hourHist.sum)
        assertEquals(rawHits, r.counterTotal("fp.hits", Tier.Hour, h0Start, h0Start + 59))
        // ... and equals the minute tier merged over the same hour, bucket for bucket.
        val minuteHist = r.histogram("fp.lat_us", Tier.Minute, h0Start, h0Start + 59)!!
        assertEquals(minuteHist.buckets.toList(), hourHist.buckets.toList())
        assertEquals(minuteHist.counts.toList(), hourHist.counts.toList())
        for (p in listOf(0.5, 0.95, 0.99)) assertEquals(
            minuteHist.percentile(p),
            hourHist.percentile(p),
        )
        // The stored hour block is exactly Accumulator.merge of that hour's minute blocks.
        val minutes =
            f.let { SegmentStoreAccess.minutes(dir) }
                .filter { it.windowStartMin in h0Start..h0Start + 59 }
        val stored = SegmentStoreAccess.hours(dir).first { it.windowStartMin == h0Start }
        val merged = Accumulator.merge(minutes, h0Start)
        assertTrue(stored.contentEquals(merged), "hour block != merged minutes")
    }

    @Test
    fun dayRollupSumsTheHours() {
        val dir = tempDir()
        clock.wall = clock.wall - clock.wall % 86_400_000L
        val f = open(dir)
        f.recover()
        var expected = 0L
        for (m in 0 until 24 * 60 + 5) {
            if (m % 7 == 0) {
                FlushProbe.hits.add(3)
                if (m < 24 * 60) expected += 3
            }
            minute()
            f.tick()
            if (m % 5 == 0) f.persist(false)
        }
        f.persist(true)
        val r = TelemetryReader(listOf(DirSource(dir)))
        assertEquals(1, r.blockCount(Tier.Day))
        assertEquals(expected, r.counterTotal("fp.hits", Tier.Day))
        assertEquals(expected, r.counterTotal("fp.hits", Tier.Hour))
        assertEquals(24, r.blockCount(Tier.Hour))
    }

    @Test
    fun catchUpRebuildsAnHourTheProcessDiedInsideAndNeverDoubleCounts() {
        val dir = tempDir()
        val hourStart = clock.wall - clock.wall % 3_600_000L
        clock.wall = hourStart
        val a = open(dir)
        a.recover()
        var recorded = 0L
        for (m in 0 until 40) { // process A dies 40 minutes into the hour
            FlushProbe.hits.add(2)
            recorded += 2
            minute()
            a.tick()
        }
        a.persist(true) // blocks are on disk, the hour accumulator died with the process
        assertEquals(0, TelemetryReader(listOf(DirSource(dir))).blockCount(Tier.Hour))

        // Process B starts 3 hours later: catch-up must write the missing hour block.
        clock.advance(3 * 3_600_000L)
        val b = open(dir)
        b.recover()
        val after = TelemetryReader(listOf(DirSource(dir)))
        assertEquals(1, after.blockCount(Tier.Hour))
        assertEquals(recorded, after.counterTotal("fp.hits", Tier.Hour))
        val merged = Accumulator.merge(SegmentStoreAccess.minutes(dir), hourStart / 60_000L)
        assertTrue(SegmentStoreAccess.hours(dir).single().contentEquals(merged))

        // Restart inside the SAME hour: accumulators are seeded, so the final hour block is whole.
        val dir2 = tempDir()
        clock.wall = hourStart + 10 * 3_600_000L
        val c = open(dir2)
        c.recover()
        repeat(20) {
            FlushProbe.hits.add(1)
            minute()
            c.tick()
        }
        c.persist(true)
        val d = open(dir2) // a second process, same hour, fresh cells
        d.recover()
        repeat(20) {
            FlushProbe.hits.add(1)
            minute()
            d.tick()
        }
        clock.advance(2 * 3_600_000L)
        d.tick()
        d.persist(true)
        val r2 = TelemetryReader(listOf(DirSource(dir2)))
        assertEquals(1, r2.blockCount(Tier.Hour))
        assertEquals(40L, r2.counterTotal("fp.hits", Tier.Hour))
        assertEquals(40L, r2.counterTotal("fp.hits", Tier.Minute))
    }

    @Test
    fun levelOffWritesNoCellsAndNoFiles() {
        val dir = tempDir()
        val f = open(dir, level = Level.OFF)
        FlushProbe.hits.add(5)
        FlushProbe.lat.record(10)
        FlushProbe.err.emit(1, 1)
        minute()
        assertTrue(f.tick() == null)
        f.persist(true)
        assertEquals(0L, dir.dirSize())
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test
    fun downgradingFullToBasicStopsFullOnlySeries() {
        val dir = tempDir()
        val f = open(dir)
        FlushProbe.hits.inc()
        FlushProbe.fullOnly.record(100)
        minute()
        f.tick()
        f.level = Level.BASIC
        FlushProbe.hits.inc()
        FlushProbe.fullOnly.record(100)
        FlushProbe.ev.emit(1, 1)
        FlushProbe.err.emit(2, 2)
        minute()
        f.tick()
        f.persist(true)
        val r = TelemetryReader(listOf(DirSource(dir)))
        assertEquals(1L, r.histogram("fp.full_us", Tier.Minute)!!.count)
        assertEquals(2L, r.counterTotal("fp.hits", Tier.Minute))
        // Basic still persists protected error events but not sampled ones.
        val names = r.events().map { it.name }
        assertEquals(listOf("fp.err"), names)
    }

    @Test
    fun eventsPersistWithProtectedFlagAndDecodeByName() {
        val dir = tempDir()
        val f = open(dir)
        FlushProbe.ev.emit(7, 8, 9)
        FlushProbe.err.emit(1, 2, 3)
        minute()
        f.tick()
        f.persist(true)
        val ev = TelemetryReader(listOf(DirSource(dir))).events()
        assertEquals(2, ev.size)
        val e = ev.first { it.name == "fp.ev" }
        assertEquals(7L, e.packed)
        assertEquals(8L, e.a)
        assertEquals(9L, e.b)
        assertFalse(e.isProtected)
        assertTrue(ev.first { it.name == "fp.err" }.isProtected)
        assertTrue(
            File(dir, "ev").list()!!.any { it.startsWith("p-") } &&
                File(dir, "ev").list()!!.any { it.startsWith("s-") }
        )
    }

    @Test
    fun tornTailInTheMinuteFileOnlyLosesTheTornBlock() {
        val dir = tempDir()
        val f = open(dir)
        for (i in 1..5) {
            FlushProbe.hits.add(i.toLong())
            minute()
            f.tick()
        }
        f.persist(true)
        val seg = File(dir, "m").listFiles()!!.single()
        val bytes = seg.readBytes()
        seg.writeBytes(bytes.copyOf(bytes.size - 3))
        val r = TelemetryReader(listOf(DirSource(dir)))
        assertEquals(
            listOf(1L, 2L, 3L, 4L),
            r.counterPoints("fp.hits", Tier.Minute).map { it.value },
        )
    }

    @Test
    fun closedDaysAreDeflatedAndStillReadable() {
        val dir = tempDir()
        val f = open(dir)
        clock.wall = clock.wall - clock.wall % 86_400_000L + 23 * 3_600_000L
        for (i in 0 until 180) {
            FlushProbe.hits.add(1)
            FlushProbe.lat.record(100L + i)
            minute()
            f.tick()
            if (i % 10 == 0) f.persist(false)
        }
        f.persist(true)
        val names = File(dir, "m").list()!!.sorted()
        assertEquals(2, names.size)
        assertTrue(names[0].endsWith(".segz"), "yesterday is deflated: $names")
        assertTrue(names[1].endsWith(".seg"), "today is still appendable: $names")
        val r = TelemetryReader(listOf(DirSource(dir)))
        assertEquals(180L, r.counterTotal("fp.hits", Tier.Minute))
    }

    @Test
    fun lowFreeSpaceStopsMinuteBlocksButHourAndDayContinue() {
        val dir = tempDir()
        var free = Long.MAX_VALUE
        val f = open(dir, freeSpace = { free })
        clock.wall = clock.wall - clock.wall % 3_600_000L
        f.recover()
        FlushProbe.hits.add(1)
        minute()
        f.tick()
        free = 100L * 1024 * 1024 // below the 200 MB floor
        for (i in 0 until 130) {
            FlushProbe.hits.add(1)
            minute()
            f.tick()
        }
        f.persist(true)
        val r = TelemetryReader(listOf(DirSource(dir)))
        assertEquals(1, r.blockCount(Tier.Minute))
        assertTrue(r.blockCount(Tier.Hour) >= 1, "hour tier keeps writing")
    }

    @Test
    fun twoProcessesMergeByNameEvenWhenDictionaryIdsCollide() {
        val ui = tempDir()
        val ml = tempDir()
        val fUi = open(ui, groups = listOf(FlushProbe))
        FlushProbe.hits.add(4)
        minute()
        fUi.tick()
        fUi.persist(true)
        val fMl =
            open(
                ml,
                groups = listOf(ThumbTelemetry, FlushProbe),
            ) // different registry, different ids
        ThumbTelemetry.peekMiss.add(9)
        FlushProbe.hits.add(1)
        minute()
        fMl.tick()
        fMl.persist(true)
        val merged = TelemetryReader(listOf(DirSource(ui), DirSource(File(ml.path))))
        assertEquals(5L, merged.counterTotal("fp.hits", Tier.Minute))
        assertEquals(9L, merged.counterTotal("thumb.peek_miss", Tier.Minute))
    }

    @Test
    fun bundleRoundTripsThroughTheDesktopDecoder() {
        val dir = tempDir()
        val f = open(dir)
        FlushProbe.hits.add(21)
        FlushProbe.lat.record(1234)
        FlushProbe.err.emit(1, 2, 3)
        minute()
        f.tick()
        f.persist(true)
        val bundle = File(tempDir(), "export.lumatel")
        bundle.outputStream().use { TelemetryReader.writeBundle(dir, it) }
        val r = TelemetryReader.open(bundle)
        assertEquals(21L, r.counterTotal("fp.hits", Tier.Minute))
        assertEquals(1L, r.histogram("fp.lat_us", Tier.Minute)!!.count)
        assertEquals(1, r.events().size)
        // The CLI runs on both forms without throwing.
        app.luma.core.telemetry.reader.DecoderCli.main(arrayOf(dir.path))
        app.luma.core.telemetry.reader.DecoderCli.main(arrayOf(bundle.path))
        app.luma.core.telemetry.reader.DecoderCli.main(arrayOf(bundle.path, "fp.hits"))
    }

    @Test
    fun telemetryReportsItsOwnFlushAndEncodeStats() {
        val dir = tempDir()
        val f = open(dir)
        FlushProbe.hits.inc()
        minute()
        f.tick()
        f.persist(false)
        minute()
        f.tick()
        f.persist(false)
        val r = TelemetryReader(listOf(DirSource(dir)))
        assertTrue(r.counterTotal("tel.flush{Ok}", Tier.Minute) >= 1L)
        assertTrue(r.gaugePoints("tel.level", Tier.Minute).isNotEmpty())
    }
}

/**
 * Reads blocks straight from the segment files of [dir] (test oracle independent of the Reader).
 */
object SegmentStoreAccess {
    fun minutes(dir: File): List<Block> =
        app.luma.core.telemetry.store.SegmentReader.readBlocks(DirSource(dir), Tier.Minute)

    fun hours(dir: File): List<Block> =
        app.luma.core.telemetry.store.SegmentReader.readBlocks(DirSource(dir), Tier.Hour)
}
