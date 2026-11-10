package app.luma.core.telemetry

import app.luma.core.telemetry.catalog.ErrCode
import app.luma.core.telemetry.catalog.ErrDomain
import app.luma.core.telemetry.catalog.ErrorTelemetry as StdErrors
import app.luma.core.telemetry.catalog.FrameTelemetry as StdFrames
import app.luma.core.telemetry.catalog.UiMode
import app.luma.core.telemetry.catalog.UiScreen
import app.luma.core.telemetry.catalog.standardGroups
import app.luma.core.telemetry.live.FrameRing
import app.luma.core.telemetry.live.LaneBatch
import app.luma.core.telemetry.live.LaneRing
import app.luma.core.telemetry.live.LiveWindow
import app.luma.core.telemetry.reader.TelemetryReader
import app.luma.core.telemetry.store.CrashArtifact
import app.luma.core.telemetry.store.DirSource
import app.luma.core.telemetry.store.Scrubber
import app.luma.core.telemetry.store.Tier
import java.io.File
import org.junit.After
import org.junit.Test

object DiagProbe : MetricGroup("dp") {
    val hits = counter("hits", dim<Mode>())
    val lat = histogram("lat_us", MetricUnit.Micros, 100L..1_000_000L, dim<Mode>())
    val affineLat =
        histogram("alat_us", MetricUnit.Micros, 100L..1_000_000L, writer = Writer.Affine)
    val depth = gauge("depth", MetricUnit.Count)
}

class DiagnosticsSupportTest {
    @After fun tearDown() = Telemetry.stop()

    // ---- standard catalog ---------------------------------------------------------------------

    @Test
    fun standardCatalogFreezesWithoutRejectionsAndFitsTheBudgets() {
        val reg =
            Telemetry.start(standardGroups, TelemetryConfig(level = Level.FULL, strict = true))
        assertEquals(0, reg.rejected, "rejected: ${reg.rejectedNames}")
        assertTrue(reg.series.size < Registry.MAX_SERIES)
        // Affine region holds the frame histograms: stays well inside the section 3.5 budget.
        assertTrue(reg.affineSlots * 8L < 128 * 1024, "affine bytes ${reg.affineSlots * 8L}")
        assertTrue(reg.stripedSlots * 8L * 11 < 512 * 1024, "striped bytes")
    }

    @Test
    fun errorTelemetryRecordsOnlyEnumsAndHashes() {
        Telemetry.start(standardGroups, TelemetryConfig(level = Level.FULL))
        StdErrors.raise(ErrDomain.Export, ErrCode.NoSpace)
        StdErrors.raise(ErrDomain.Db, java.io.IOException("/storage/emulated/0/secret.jpg"))
        val live = Telemetry.live()!!
        val snap = live.newSnapshot().also { live.capture(it) }
        assertEquals(1L, live.counter("error.raised{Export,NoSpace}", snap))
        assertEquals(1L, live.counter("error.raised{Db,Io}", snap))
        // No public record API takes text (principle T4).
        val offenders =
            StdErrors::class.java.methods.filter { m ->
                m.declaringClass == StdErrors::class.java &&
                    m.parameterTypes.any { CharSequence::class.java.isAssignableFrom(it) }
            }
        assertTrue(offenders.isEmpty(), "string parameters: $offenders")
    }

    // ---- live rings ---------------------------------------------------------------------------

    @Test
    fun frameRingPacksAndWraps() {
        val ring = FrameRing(8)
        for (i in 0 until 20) ring.record(
            totalUs = 1_000L + i,
            overrunUs = i * 10L,
            uiContext = (3 shl 8) or 2,
        )
        val out = LongArray(8)
        val n = ring.copyLatest(out)
        assertEquals(8, n)
        assertEquals(1_012, FrameRing.totalUs(out[0]))
        assertEquals(190, FrameRing.overrunUs(out[7]))
        assertEquals(3, FrameRing.screen(out[0]))
        assertEquals(2, FrameRing.mode(out[0]))
        assertEquals(20L, ring.written)
    }

    @Test
    fun frameRingSaturatesAndClampsNegatives() {
        val ring = FrameRing(4)
        ring.record(Long.MAX_VALUE, -5L, 0)
        val out = LongArray(4)
        ring.copyLatest(out)
        assertEquals(0xFF_FFFF, FrameRing.totalUs(out[0]))
        assertEquals(0, FrameRing.overrunUs(out[0]))
    }

    @Test
    fun laneRingDeltaReadsSkipLappedRecords() {
        Telemetry.start(listOf(DiagProbe), TelemetryConfig(level = Level.FULL))
        val ring = LaneRing(16)
        for (i in 0 until 40) ring.record(
            i * 1_000L,
            500L + i,
            lane = i % 4,
            cls = i % 5,
            slot = 7,
            batch = 3,
            jobId = i.toLong(),
        )
        val batch = LaneBatch(64)
        ring.readSince(0, batch)
        assertEquals(16, batch.count)
        assertEquals(24L, batch.firstSeq)
        assertEquals(40L, batch.nextSeq)
        assertEquals(24L, batch.jobId(0))
        assertEquals(500L + 24, LaneRing.durUs(batch.w1(0)))
        assertEquals(7, LaneRing.slot(batch.w1(0)))
        // Reading from the returned cursor yields nothing new.
        ring.readSince(batch.nextSeq, batch)
        assertEquals(0, batch.count)
        ring.record(99_000L, 10L, 1, 1, 1, 1, 99L)
        ring.readSince(40, batch)
        assertEquals(1, batch.count)
        assertEquals(99L, batch.jobId(0))
    }

    @Test
    fun laneRingStaysColdBelowFull() {
        Telemetry.start(listOf(DiagProbe), TelemetryConfig(level = Level.BASIC))
        val ring = LaneRing(16)
        ring.record(1L, 1L, 0, 0, 0, 0, 1L)
        assertEquals(0L, ring.nextSeq)
    }

    // ---- live stats ---------------------------------------------------------------------------

    @Test
    fun liveStatsSubtractsSnapshotsExactly() {
        Telemetry.start(listOf(DiagProbe), TelemetryConfig(level = Level.FULL))
        val live = Telemetry.live()!!
        val a = live.newSnapshot()
        val b = live.newSnapshot()
        DiagProbe.hits.add(Mode.Scroll, 5)
        DiagProbe.lat.record(Mode.Scroll, 1_000)
        live.capture(a)
        DiagProbe.hits.add(Mode.Scroll, 3)
        DiagProbe.hits.add(Mode.Fling, 2)
        repeat(10) { DiagProbe.lat.record(Mode.Scroll, 4_000) }
        DiagProbe.affineLat.record(8_000)
        live.capture(b)

        assertEquals(3L, live.counter("dp.hits{Scroll}", b, a))
        assertEquals(8L, live.counter("dp.hits{Scroll}", b))
        assertEquals(5L, live.counterSum("dp.hits", b, a, filter = { true }))
        val h = live.histogram("dp.lat_us{Scroll}", b, a)!!
        assertEquals(10L, h.count)
        assertTrue(Math.abs(h.percentile(0.5) - 4_000.0) / 4_000.0 < 0.0625)
        val merged = live.histogramMerged("dp.lat_us", b, a)!!
        assertEquals(10L, merged.count)
        assertEquals(1L, live.histogram("dp.alat_us", b, a)!!.count)
        assertEquals(null, live.gauge("dp.depth"))
        DiagProbe.depth.set(12)
        assertEquals(12L, live.gauge("dp.depth"))
    }

    @Test
    fun liveWindowKeepsABaselineOnceItHasAged() {
        Telemetry.start(listOf(DiagProbe), TelemetryConfig(level = Level.FULL))
        val live = Telemetry.live()!!
        val w = LiveWindow(live, spanNanos = 1L) // every tick ages
        w.tick()
        assertEquals(null, w.baseline)
        DiagProbe.hits.add(Mode.Scroll, 4)
        Thread.sleep(2)
        w.tick()
        Thread.sleep(2)
        w.tick()
        val base = w.baseline!!
        assertTrue(live.counter("dp.hits{Scroll}", w.now, base) in 0L..4L)
    }

    // ---- scrubbing and artifacts --------------------------------------------------------------

    @Test
    fun scrubberRedactsPathsAndUris() {
        val raw =
            "open /storage/emulated/0/DCIM/a.jpg and content://media/external/images/9 " +
                "also file:///sdcard/x and /sdcard/Download/y.png ok"
        val out = Scrubber.redact(raw)
        assertFalse(out.contains("/storage/"))
        assertFalse(out.contains("content://"))
        assertFalse(out.contains("/sdcard"))
        assertFalse(out.contains("file://"))
        assertTrue(out.contains("ok"))
        assertEquals(out, Scrubber.redact(out), "idempotent")
    }

    @Test
    fun describeKeepsTheClassChainAndDropsMessages() {
        val e =
            IllegalStateException(
                "secret /storage/emulated/0/x.jpg",
                java.io.IOException("inner secret"),
            )
        val text = Scrubber.describe(e)
        assertTrue(text.startsWith("chain=java.lang.IllegalStateException < java.io.IOException"))
        assertFalse(text.contains("secret"))
        assertTrue(text.lines().count { it.startsWith("at ") } <= Scrubber.MAX_FRAMES)
    }

    @Test
    fun clipCapsFramesAndBytes() {
        val text = buildString {
            append("chain=X\n")
            repeat(200) { append("at a.B.c(F.kt:$it)\n") }
        }
        val out = Scrubber.clip(text)
        assertEquals(Scrubber.MAX_FRAMES, out.lines().count { it.startsWith("at ") })
        assertTrue(out.length <= Scrubber.MAX_ARTIFACT_BYTES)
    }

    @Test
    fun crashArtifactRoundTripsThroughFilesAndTheReader() {
        val dir = tempDir()
        val crash = File(dir, "crash").also { it.mkdirs() }
        File(crash, "0000000000200-ui-crash.txt")
            .writeText(
                CrashArtifact.format(
                    "crash",
                    "ui",
                    "main",
                    200L,
                    "chain=java.lang.IllegalStateException\nat a.B.c(F.kt:1)\nsee /sdcard/leak.txt\n",
                )
            )
        File(crash, "0000000000100-ml-anr.txt")
            .writeText(
                CrashArtifact.format(
                    "anr",
                    "ml",
                    "main",
                    100L,
                    "\"main\" tid=1\nat x.Y.z(Z.kt:9)\n",
                )
            )
        val r = TelemetryReader(listOf(DirSource(dir)))
        val all = r.crashArtifacts()
        assertEquals(2, all.size)
        assertEquals("crash", all[0].kind)
        assertEquals(200L, all[0].tsMs)
        assertEquals("IllegalStateException", all[0].title)
        assertFalse(all[0].body.contains("/sdcard"))
        assertEquals("anr", all[1].kind)
        assertEquals("ml", all[1].process)
    }

    // ---- reader merges, debug revert, delete --------------------------------------------------

    @Test
    fun readerMergesDimensionsAndBuildsPercentileSeries() {
        val dir = tempDir()
        val clock = FakeClock()
        val reg = Telemetry.start(listOf(DiagProbe), TelemetryConfig(level = Level.FULL))
        val f = Flusher.open(reg, dir, clock)
        repeat(3) { w ->
            repeat(50) { DiagProbe.lat.record(Mode.Scroll, 1_000L * (w + 1)) }
            repeat(50) { DiagProbe.lat.record(Mode.Fling, 1_000L * (w + 1)) }
            DiagProbe.hits.add(Mode.Scroll, 2)
            DiagProbe.hits.add(Mode.Fling, 3)
            clock.advance(60_000)
            f.tick()
        }
        f.persist(false)
        val r = TelemetryReader.open(dir)
        assertEquals(15L, r.counterTotalMerged("dp.hits", Tier.Minute))
        assertEquals(6L, r.counterTotalMerged("dp.hits", Tier.Minute) { it == listOf("Scroll") })
        val merged = r.histogramMerged("dp.lat_us", Tier.Minute)!!
        assertEquals(300L, merged.count)
        val series = r.percentileSeries("dp.lat_us", Tier.Minute, 0.5)
        assertEquals(3, series.size)
        assertTrue(series[0].second < series[2].second)
        assertEquals(listOf("Scroll"), TelemetryReader.labelsOf("dp.lat_us{Scroll}"))
        assertEquals(emptyList<String>(), TelemetryReader.labelsOf("dp.depth"))
    }

    @Test
    fun deleteAllDataLeavesAWorkingStore() {
        val dir = tempDir()
        val clock = FakeClock()
        val reg = Telemetry.start(listOf(DiagProbe), TelemetryConfig(level = Level.FULL))
        val f = Flusher.open(reg, dir, clock)
        DiagProbe.hits.add(Mode.Scroll, 7)
        clock.advance(60_000)
        f.tick()
        f.persist(false)
        File(dir, "crash.mmap").writeBytes(ByteArray(8))
        f.deleteAllData(dir)
        assertTrue(File(dir, "crash.mmap").exists(), "crash mmap belongs to the crash path")
        assertEquals(0, TelemetryReader.open(dir).blockCount(Tier.Minute))

        DiagProbe.hits.add(Mode.Scroll, 5)
        clock.advance(60_000)
        f.tick()
        f.persist(false)
        val r = TelemetryReader.open(dir)
        // Cumulative cells were never reset, so only the post-delete delta is on disk, with names.
        assertEquals(5L, r.counterTotal("dp.hits{Scroll}", Tier.Minute))
    }

    @Test
    fun debugRevertsToFullAfterThirtyMinutes() {
        Telemetry.start(listOf(DiagProbe), TelemetryConfig(level = Level.FULL))
        Telemetry.level = Level.DEBUG
        val t0 = System.nanoTime()
        assertTrue(Telemetry.debugRemainingMs(t0) in 1L..Telemetry.DEBUG_REVERT_MS)
        Telemetry.revertDebugIfExpired(t0 + 29L * 60_000_000_000L)
        assertEquals(Level.DEBUG, Telemetry.level)
        Telemetry.revertDebugIfExpired(t0 + 31L * 60_000_000_000L)
        assertEquals(Level.FULL, Telemetry.level)
        assertEquals(-1L, Telemetry.debugRemainingMs())
    }

    @Test
    fun frameSeriesAreSelectedByScreenAndMode() {
        Telemetry.start(standardGroups, TelemetryConfig(level = Level.FULL))
        StdFrames.total.inc(UiScreen.All, UiMode.Scroll)
        StdFrames.totalUs.record(UiScreen.All, UiMode.Scroll, 9_000)
        StdFrames.overrunUs.record(UiScreen.All, UiMode.Scroll, 0)
        val live = Telemetry.live()!!
        val s = live.newSnapshot().also { live.capture(it) }
        assertEquals(1L, live.counter("frame.total{All,Scroll}", s))
        assertEquals(0L, live.counter("frame.total{All,Fling}", s))
        assertEquals(1L, live.histogramMerged("frame.total_us", s, null)!!.count)
    }
}
