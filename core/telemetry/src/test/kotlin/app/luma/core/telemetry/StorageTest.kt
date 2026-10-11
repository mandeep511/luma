package app.luma.core.telemetry

import app.luma.core.telemetry.reader.TelemetryReader
import app.luma.core.telemetry.store.DirSource
import app.luma.core.telemetry.store.Maintenance
import app.luma.core.telemetry.store.Policy
import app.luma.core.telemetry.store.Tier
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.After
import org.junit.Test

private const val KB = 1024L
private const val MB = 1024L * 1024L
private const val DAY_MS = 86_400_000L

class StorageTest {
    private val utc: ZoneId = ZoneOffset.UTC

    @After fun tearDown() = Telemetry.stop()

    private fun file(
        root: File,
        path: String,
        size: Long,
        modified: Long = System.currentTimeMillis(),
    ) {
        val f = File(root, path)
        f.parentFile.mkdirs()
        f.writeBytes(ByteArray(size.toInt()))
        f.setLastModified(modified)
    }

    private fun exists(root: File, path: String) = File(root, path).exists()

    @Test
    fun quotaCompressesOversizedCurrentMinutePeriodWithoutLosingItsBytes() {
        val root = tempDir()
        val store =
            app.luma.core.telemetry.store.SegmentStore(root, utc, freeSpace = { Long.MAX_VALUE })
        val start = LocalDate.of(2026, 10, 11).atStartOfDay(utc).toEpochSecond() / 60
        fun block(value: Long) =
            app.luma.core.telemetry.codec.Block(
                start,
                60,
                Level.BASIC,
                intArrayOf(1),
                longArrayOf(value),
                intArrayOf(),
                longArrayOf(),
                longArrayOf(),
                intArrayOf(),
                emptyArray(),
                emptyArray(),
                longArrayOf(),
            )
        repeat(3_000) { store.append(Tier.Minute, block(1)) }
        store.persist(true)
        val maintenance = Maintenance(root, utc, Policy(capBytes = 16 * KB, targetBytes = 12 * KB))
        maintenance.enforceQuota()
        assertTrue(maintenance.totalBytes() < 12 * KB, "current period must respect quota")
        val compressed = File(root, "m/2026-10-11.segz")
        assertTrue(compressed.exists(), "newest period remains readable")
        assertEquals(3_000, store.readBlocks(Tier.Minute).size)
        // Simulate a crash after publishing the compressed replacement but before deleting raw.
        File(root, "m/2026-10-11.seg")
            .writeBytes(app.luma.core.telemetry.store.Layout.inflate(compressed.readBytes()))
        store.append(Tier.Minute, block(7))
        store.persist(true)
        maintenance.enforceQuota()
        val blocks = store.readBlocks(Tier.Minute)
        assertEquals(3_001, blocks.size)
        assertEquals(3_007L, blocks.sumOf { it.counterValues.single() })
        assertEquals(7L, blocks.last().counterValues.single())
        assertTrue(maintenance.totalBytes() < 16 * KB, "append remains under quota")
        assertTrue(
            root.walkTopDown().none { it.name.endsWith(".tmp") },
            "atomic rewrite leaves no temporary file",
        )
    }

    private fun layout(root: File) {
        file(root, "dict.bin", 20 * KB)
        file(root, "dbg/ring.bin", 2 * MB)
        file(root, "ev/s-000000.evt", 400 * KB)
        file(root, "ev/s-000001.evt", 400 * KB)
        file(root, "ev/p-000000.evt", 100 * KB)
        for (i in 0 until 4) file(root, "crash/c$i.txt", 50 * KB, 1_000_000L + i) // c3 is newest
        for (d in 1..3) file(root, "m/2026-10-0$d.segz", 1 * MB)
        file(root, "h/2026-08.segz", 500 * KB)
        file(root, "h/2026-09.segz", 500 * KB)
        file(root, "d/2026.segz", 300 * KB)
    }

    @Test
    fun quotaTrimsOldFramesInsideCurrentHourAndKeepsDayTotalsAndSubsequentAppends() {
        val root = tempDir()
        val store =
            app.luma.core.telemetry.store.SegmentStore(root, utc, freeSpace = { Long.MAX_VALUE })
        val start = LocalDate.of(2026, 10, 11).atStartOfDay(utc).toEpochSecond() / 60
        val random = java.util.Random(19)
        fun block(minute: Long) =
            app.luma.core.telemetry.codec.Block(
                minute,
                3600,
                Level.BASIC,
                IntArray(256) { it + 1 },
                LongArray(256) { random.nextLong().ushr(1) },
                intArrayOf(),
                longArrayOf(),
                longArrayOf(),
                intArrayOf(),
                emptyArray(),
                emptyArray(),
                longArrayOf(),
            )
        val day = block(start)
        store.append(Tier.Day, day)
        // Prior-day hours already have a durable day rollup; the latest day is still in progress.
        val hours = (0 until 12).map { block(start + if (it == 11) 1440 else it * 60L) }
        hours.forEach { store.append(Tier.Hour, it) }
        store.persist(true)
        val evictions = ArrayList<StoreTier>()
        val maintenance =
            Maintenance(root, utc, Policy(capBytes = 9 * KB, targetBytes = 8 * KB), evictions::add)
        maintenance.enforceQuota()
        assertTrue(maintenance.totalBytes() <= 9 * KB, "current hour must respect quota")
        val retained = store.readBlocks(Tier.Hour)
        assertTrue(
            retained.isNotEmpty() && retained.size < hours.size,
            "drop oldest complete frames",
        )
        assertTrue(retained.last().contentEquals(hours.last()), "newest complete hour survives")
        retained.forEach { actual ->
            assertTrue(hours.any { it.contentEquals(actual) }, "retained frame is unchanged")
        }
        assertTrue(
            store.readBlocks(Tier.Day).single().contentEquals(day),
            "higher tier totals survive",
        )
        assertTrue(StoreTier.Hour in evictions, "frame eviction is counted")
        val next = block(start + 1440 + 60)
        store.append(Tier.Hour, next)
        store.persist(true)
        maintenance.enforceQuota()
        val afterAppend = store.readBlocks(Tier.Hour)
        assertTrue(afterAppend.last().contentEquals(next), "append remains valid after rewrite")
        assertEquals(afterAppend.size, afterAppend.map { it.windowStartMin }.distinct().size)
        assertTrue(maintenance.totalBytes() <= 9 * KB, "append remains under quota")
        assertTrue(store.readBlocks(Tier.Day).single().contentEquals(day), "day total is unchanged")
    }

    @Test
    fun quotaEvictsInValueOrderAndStopsAtTheTarget() {
        val root = tempDir()
        layout(root)
        val log = ArrayList<StoreTier>()
        val m =
            Maintenance(root, utc, Policy(capBytes = 6 * MB, targetBytes = 5 * MB + 600 * KB)) {
                log.add(it)
            }
        assertTrue(m.totalBytes() > 6 * MB)
        m.enforceQuota()
        assertEquals(listOf(StoreTier.Debug), log, "debug ring goes first and is enough")
        assertFalse(exists(root, "dbg/ring.bin"))
        assertTrue(exists(root, "ev/s-000000.evt") && exists(root, "m/2026-10-01.segz"))

        log.clear()
        val tight =
            Maintenance(root, utc, Policy(capBytes = 4 * MB, targetBytes = 3 * MB)) { log.add(it) }
        tight.enforceQuota()
        assertEquals(
            listOf(
                StoreTier.Events,
                StoreTier.Events,
                StoreTier.Events,
                StoreTier.Minute,
                StoreTier.Minute,
            ),
            log,
            "sampled events, then crash artifacts beyond the last 3, then oldest minute days",
        )
        assertFalse(exists(root, "ev/s-000000.evt") || exists(root, "ev/s-000001.evt"))
        assertFalse(exists(root, "crash/c0.txt"))
        assertTrue(
            exists(root, "crash/c1.txt") && exists(root, "crash/c3.txt"),
            "last 3 crash artifacts are shielded",
        )
        assertTrue(exists(root, "ev/p-000000.evt"), "protected events survive")
        assertFalse(exists(root, "m/2026-10-01.segz") || exists(root, "m/2026-10-02.segz"))
        assertTrue(
            exists(root, "m/2026-10-03.segz"),
            "newest minute file is never evicted by the minute stage",
        )
        assertTrue(
            exists(root, "h/2026-08.segz") && exists(root, "d/2026.segz"),
            "hour and day tiers untouched",
        )
        assertTrue(tight.totalBytes() < 3 * MB)
    }

    @Test
    fun hourThenDayTiersGoOnlyAfterMinuteIsExhausted() {
        val root = tempDir()
        layout(root)
        val log = ArrayList<StoreTier>()
        val m =
            Maintenance(root, utc, Policy(capBytes = 1 * MB, targetBytes = 800 * KB)) {
                log.add(it)
            }
        m.enforceQuota()
        val firstHour = log.indexOf(StoreTier.Hour)
        val firstDay = log.indexOf(StoreTier.Day)
        assertTrue(
            firstHour >= 0 && log.lastIndexOf(StoreTier.Minute) < firstHour,
            "minute before hour: $log",
        )
        assertTrue(
            log.lastIndexOf(StoreTier.Hour) < firstDay || firstDay < 0,
            "hour before day: $log",
        )
        assertTrue(log.indexOf(StoreTier.Debug) == 0)
    }

    @Test
    fun protectedEventsBeyondTheirShieldAreEvictableBeforeMinuteData() {
        val root = tempDir()
        file(root, "ev/p-000000.evt", 700 * KB)
        file(root, "ev/p-000001.evt", 100 * KB)
        for (d in 1..3) file(root, "m/2026-10-0$d.segz", 1 * MB)
        val m =
            Maintenance(
                root,
                utc,
                Policy(capBytes = 3 * MB + 512 * KB, targetBytes = 3 * MB + 200 * KB),
            )
        m.enforceQuota()
        assertFalse(
            exists(root, "ev/p-000000.evt"),
            "the oldest protected file over the 512 KB shield goes first",
        )
        assertTrue(exists(root, "m/2026-10-01.segz"))
    }

    @Test
    fun evictionCountsFeedTheTelemetryCounter() {
        val root = tempDir()
        layout(root)
        Telemetry.start(emptyList())
        val reg = Cells.registry!!
        val m =
            Maintenance(root, utc, Policy(capBytes = 6 * MB, targetBytes = 5 * MB)) {
                TelemetryStats.quotaEvict.inc(it)
            }
        m.enforceQuota()
        val s = LongArray(reg.stripedSlots).also { Cells.snapshotStriped(it) }
        assertEquals(1L, s[reg.series.first { it.key == "tel.quota_evict{Debug}" }.slot])
    }

    @Test
    fun retentionDeletesWholeFilesPastTheirAge() {
        val root = tempDir()
        val now =
            LocalDate.of(2026, 10, 9).atStartOfDay(utc).toInstant().toEpochMilli() + 3_600_000L
        file(root, "m/2026-09-30.segz", 1 * KB) // ended Oct 1: older than 7 days
        file(root, "m/2026-10-02.segz", 1 * KB) // ended Oct 3: kept
        file(root, "m/2026-10-09.seg", 1 * KB)
        file(root, "h/2026-06.segz", 1 * KB) // ended Jul 1: > 90 days
        file(root, "h/2026-08.segz", 1 * KB) // ended Sep 1: 38 days
        file(root, "d/2024.segz", 1 * KB) // ended Jan 2025: > 400 days
        file(root, "d/2025.segz", 1 * KB) // ended Jan 2026: 281 days
        file(root, "ev/s-000000.evt", 1 * KB, now - 31 * DAY_MS)
        file(root, "ev/p-000000.evt", 1 * KB, now - 5 * DAY_MS)
        Maintenance(root, utc).applyRetention(now)
        assertFalse(exists(root, "m/2026-09-30.segz"))
        assertTrue(exists(root, "m/2026-10-02.segz") && exists(root, "m/2026-10-09.seg"))
        assertFalse(exists(root, "h/2026-06.segz"))
        assertTrue(exists(root, "h/2026-08.segz"))
        assertFalse(exists(root, "d/2024.segz"))
        assertTrue(exists(root, "d/2025.segz"))
        assertFalse(exists(root, "ev/s-000000.evt"), "events older than 30 days")
        assertTrue(exists(root, "ev/p-000000.evt"))
    }

    @Test
    fun eventsAreCappedAtOneMegabyte() {
        val root = tempDir()
        for (i in 0 until 5) file(root, "ev/s-00000$i.evt", 300 * KB)
        Maintenance(root, utc).applyRetention(System.currentTimeMillis())
        assertTrue(File(root, "ev").listFiles()!!.sumOf { it.length() } <= 1 * MB)
    }

    // ---- synthetic days -------------------------------------------------------------------------

    private class Day(val fgMin: Int, val bgMin: Int, val fgEvents: Int = 20, val bgEvents: Int = 5)

    private fun runDays(
        root: File,
        clock: FakeClock,
        flusher: Flusher,
        sim: Sim,
        day: Day,
        days: Int,
        afterDay: (Int) -> Unit = {},
    ) {
        for (d in 0 until days) {
            clock.wall = clock.wall - clock.wall % DAY_MS + 8 * 3_600_000L // wake at 08:00
            flusher.tick() // first flush of the new process closes the previous day
            for (m in 0 until day.fgMin + day.bgMin) {
                val fg = m < day.fgMin
                if (fg) sim.window(130, 40, 30, samplesPerHist = 12)
                else sim.window(40, 10, 10, samplesPerHist = 12)
                repeat(if (fg) day.fgEvents else day.bgEvents) {
                    MlTelemetry.quantum.emit(3, 500L + it, 12_000L + it)
                }
                clock.advance(60_000)
                flusher.tick()
                if (m % 5 == 4) flusher.persist(false)
            }
            flusher.persist(true)
            afterDay(d)
            clock.wall += DAY_MS - 8 * 3_600_000L - (day.fgMin + day.bgMin) * 60_000L
        }
    }

    private fun measure(label: String, day: Day, days: Int, report: StringBuilder) {
        val root = tempDir()
        val clock =
            FakeClock(wall = LocalDate.of(2026, 3, 1).atStartOfDay(utc).toInstant().toEpochMilli())
        val reg = Telemetry.start(allCatalogGroups)
        val sim = Sim(5)
        val flusher = Flusher.open(reg, root, clock, utc, freeSpace = { Long.MAX_VALUE })
        flusher.recover()
        var rawDay = 0L
        runDays(root, clock, flusher, sim, day, days) { d ->
            if (d == days - 2) {
                rawDay =
                    File(root, "m")
                        .listFiles()!!
                        .filter { it.name.endsWith(".seg") }
                        .sumOf { it.length() }
            }
        }
        flusher.tick()
        flusher.persist(true)
        val closedMinute = File(root, "m").listFiles()!!.filter { it.name.endsWith(".segz") }
        val minuteZ = closedMinute.sumOf { it.length() } / maxOf(1, closedMinute.size)
        val evBytes = File(root, "ev").listFiles()?.sumOf { it.length() }?.div(days) ?: 0L
        val hourBytes = File(root, "h").listFiles()!!.sumOf { it.length() }
        val dictBytes = File(root, "dict.bin").length()
        val minuteOnDisk = minuteZ
        report.append(
            String.format(
                "%s: catalog counters=%d hists=%d gauges=%d | raw minute day=%d B (%d windows, %.0f B/window) | " +
                    "deflated minute day=%d B (ratio %.2f) | events/day=%d B | hour+day tiers after %d days=%d B | dict=%d B | total on disk=%d B%n",
                label,
                sim.counterSeries,
                sim.histSeries,
                sim.gaugeSeries,
                rawDay,
                day.fgMin + day.bgMin,
                rawDay.toDouble() / (day.fgMin + day.bgMin),
                minuteOnDisk,
                rawDay.toDouble() / minuteOnDisk,
                evBytes,
                days,
                hourBytes + File(root, "d").listFiles().orEmpty().sumOf { it.length() },
                dictBytes,
                root.dirSize(),
            )
        )
        Telemetry.stop()
    }

    @Test
    fun measureStorageOnSyntheticTypicalAndHeavyDays() {
        val report = StringBuilder()
        measure("typical (45 min fg + 60 min bg)", Day(45, 60), 4, report)
        measure("heavy (180 min fg + 360 min bg)", Day(180, 360, 15, 4), 4, report)
        println(report)
        File("build").mkdirs()
        File("build/telemetry-storage.txt").writeText(report.toString())
    }

    @Test
    fun fourHundredHeavyDaysStayUnderEightMebibytes() {
        val root = tempDir()
        val clock =
            FakeClock(wall = LocalDate.of(2025, 9, 1).atStartOfDay(utc).toInstant().toEpochMilli())
        val reg = Telemetry.start(allCatalogGroups)
        val sim = Sim(9)
        val flusher = Flusher.open(reg, root, clock, utc, freeSpace = { Long.MAX_VALUE })
        flusher.recover()
        var peak = 0L
        val t0 = System.nanoTime()
        runDays(root, clock, flusher, sim, Day(180, 360, 15, 4), 400) { d ->
            peak = maxOf(peak, root.dirSize())
            if (d % 100 == 99) println("day ${d + 1}: ${root.dirSize()} B on disk")
        }
        flusher.tick()
        flusher.persist(true)
        println(
            "400-day run took ${(System.nanoTime() - t0) / 1_000_000} ms, peak=$peak B, final=${root.dirSize()} B"
        )
        assertTrue(peak <= 8 * MB, "peak $peak over 8 MiB")
        // Retention shaped the tiers: at most 8 minute files (7 days plus today), a monthly hour
        // tier, a yearly day tier.
        assertTrue(
            File(root, "m").list()!!.size <= 9,
            "minute files: ${File(root, "m").list()!!.toList()}",
        )
        val r = TelemetryReader(listOf(DirSource(root)))
        assertTrue(
            r.blockCount(Tier.Day) >= 300,
            "day tier keeps ~400 days: ${r.blockCount(Tier.Day)}",
        )
        assertTrue(r.blockCount(Tier.Hour) > 0)
    }

    @Test
    fun quotaPressureEndToEndEvictsMinuteTierBeforeHourAndDay() {
        val root = tempDir()
        val clock =
            FakeClock(wall = LocalDate.of(2026, 1, 1).atStartOfDay(utc).toInstant().toEpochMilli())
        val reg = Telemetry.start(allCatalogGroups)
        val flusher =
            Flusher.open(
                reg,
                root,
                clock,
                utc,
                policy = Policy(capBytes = 400 * KB, targetBytes = 300 * KB),
                freeSpace = { Long.MAX_VALUE },
            )
        flusher.recover()
        runDays(root, clock, flusher, Sim(2), Day(90, 120), 30)
        flusher.tick()
        flusher.persist(true)
        assertTrue(root.dirSize() <= 400 * KB, "size ${root.dirSize()}")
        val r = TelemetryReader(listOf(DirSource(root)))
        assertTrue(
            r.counterTotal("tel.quota_evict{Minute}", Tier.Minute) +
                r.counterTotal("tel.quota_evict{Events}", Tier.Minute) > 0
        )
        assertTrue(
            r.blockCount(Tier.Day) >= 28,
            "day tier survives pressure: ${r.blockCount(Tier.Day)}",
        )
    }

    @Test
    fun quotaRecoveryPreservesCurrentHourAndDayTotalsAfterRestart() {
        val root = tempDir()
        val start = LocalDate.of(2026, 10, 11).atStartOfDay(utc).toInstant().toEpochMilli()
        val clock = FakeClock(wall = start + 8 * 3_600_000L)
        val groups = allCatalogGroups + FlushProbe
        val policy = Policy(capBytes = 64 * KB, targetBytes = 48 * KB)
        val first =
            Flusher.open(
                Telemetry.start(groups),
                root,
                clock,
                utc,
                policy,
                freeSpace = { Long.MAX_VALUE },
            )
        first.recover()
        val sim = Sim(29)
        repeat(150) { minute ->
            sim.window(130, 40, 30, samplesPerHist = 12)
            FlushProbe.hits.inc()
            clock.advance(60_000)
            first.tick()
            if (minute % 5 == 4) first.persist(true)
        }
        first.persist(true)
        val before = TelemetryReader(listOf(DirSource(root)))
        assertTrue(
            before.counterTotal("fp.hits", Tier.Minute) < 150,
            "quota discarded lower-resolution history",
        )
        Telemetry.stop()
        val resumed =
            Flusher.open(
                Telemetry.start(groups),
                root,
                clock,
                utc,
                policy,
                freeSpace = { Long.MAX_VALUE },
            )
        resumed.recover()
        clock.advance(start + DAY_MS - clock.wall)
        resumed.tick()
        resumed.persist(true)
        val reader = TelemetryReader(listOf(DirSource(root)))
        assertEquals(
            150L,
            reader.counterTotal("fp.hits", Tier.Day),
            "day totals survive quota and process restart",
        )
        assertEquals(
            150L,
            reader.counterTotal("fp.hits", Tier.Hour),
            "current-hour totals survive restart",
        )
    }
}
