package app.luma.feature.diagnostics.state

import app.luma.core.telemetry.DiagnosticsHost
import app.luma.core.telemetry.ProcessFilter
import app.luma.core.telemetry.live.FrameRing
import app.luma.core.telemetry.live.LiveWindow
import app.luma.core.telemetry.reader.TelemetryReader
import app.luma.core.telemetry.store.CrashArtifact
import app.luma.feature.diagnostics.data.BuildCtx
import app.luma.feature.diagnostics.data.ErrorsBuilder
import app.luma.feature.diagnostics.data.FramesBuilder
import app.luma.feature.diagnostics.data.HistorySource
import app.luma.feature.diagnostics.data.LiveBuffers
import app.luma.feature.diagnostics.data.LiveSource
import app.luma.feature.diagnostics.data.M
import app.luma.feature.diagnostics.data.MediaBuilder
import app.luma.feature.diagnostics.data.MetricSource
import app.luma.feature.diagnostics.data.MlBuilder
import app.luma.feature.diagnostics.data.OverviewBuilder
import app.luma.feature.diagnostics.data.StorageBuilder
import app.luma.feature.diagnostics.model.CaptureUi
import app.luma.feature.diagnostics.model.DiagTab
import app.luma.feature.diagnostics.model.ExportUi
import app.luma.feature.diagnostics.model.RangeId
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * The screen's single 4 Hz ticker (diagnostics.md section 7).
 *
 * - One loop owned by the screen's resumed lifecycle: [onResume] starts it, [onPause] cancels it.
 *   Backgrounded app: zero updates. No per-widget timers, no `Choreographer` callbacks.
 * - Slots subscribe at an integer divisor of the tick; only the selected tab's slots run.
 * - While the list scrolls ([scrolling]) ticks coalesce and one catch-up runs on settle.
 * - While a finger is on a chart ([hold]) that chart skips updates, and for 1.5 s after release.
 * - Everything runs on [io]; state is written as immutable values (equal values are no-ops).
 * - It reads, it never records into a series it displays: the live window only subtracts snapshots
 *   of cumulative cells.
 */
class DiagnosticsController(
    private val host: DiagnosticsHost,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher,
    private val wallMs: () -> Long = System::currentTimeMillis,
    private val nanos: () -> Long = System::nanoTime,
) {
    val state = DiagnosticsState()

    @Volatile
    var scrolling: Boolean = false
        set(value) {
            val settled = field && !value
            field = value
            if (settled) catchUp = true
        }

    @Volatile private var catchUp = false
    @Volatile private var forceAll = true
    private var job: Job? = null
    private var tick = 0L
    private var stillTicks = 0

    private class Slot(
        val id: String,
        val tab: DiagTab?,
        val every: Int,
        val run: (BuildCtx) -> Unit,
    )

    private val holds = ConcurrentHashMap<String, Long>()

    // ---- sources ----------------------------------------------------------------------------
    private val liveBuffers = LiveBuffers()
    private var liveWindow: LiveWindow? = null
    private var reader: TelemetryReader? = null
    private var readerAt = 0L
    private var readerRange: RangeId? = null
    private var artifacts: List<CrashArtifact> = emptyList()
    private val laneAcc by lazy { LaneAccumulator(host.lanes) }
    private val laneOut = LongArray(app.luma.core.telemetry.live.LaneRing.CAPACITY * 3)
    private val ringScratch = LongArray(FrameRing.CAPACITY)

    private val slots: List<Slot> =
        listOf(
            // Overview: 1 Hz for the live numbers, slower for window aggregates.
            Slot("ov.hero", DiagTab.Overview, 4) {
                val n = app.luma.core.telemetry.live.LiveRings.frames.copyLatest(ringScratch)
                state.hero = OverviewBuilder.hero(it, ringScratch, n)
            },
            Slot("ov.screens", DiagTab.Overview, 4) { state.screens = OverviewBuilder.screens(it) },
            Slot("ov.startup", DiagTab.Overview, 8) { state.startup = OverviewBuilder.startup(it) },
            Slot("ov.memory", DiagTab.Overview, 4) { state.memory = OverviewBuilder.memory(it) },
            Slot("ov.thermal", DiagTab.Overview, 4) { state.thermal = OverviewBuilder.thermal(it) },
            Slot("ov.indexing", DiagTab.Overview, 4) {
                state.indexing = OverviewBuilder.indexing(it)
            },
            Slot("ov.exits", DiagTab.Overview, 16) {
                state.exitTiles = OverviewBuilder.exits(weekSource(it)).toImmutableList()
            },
            Slot("ov.footer", DiagTab.Overview, 8) {
                state.footer = OverviewBuilder.footer(host.level, host.usage().values.sum())
            },
            // Frames
            Slot("fr.dist", DiagTab.Frames, 4) {
                state.distribution =
                    FramesBuilder.distribution(it, state.frameScreen, state.frameMode)
            },
            Slot("fr.multiples", DiagTab.Frames, 8) {
                state.multiples = FramesBuilder.multiples(it).toImmutableList()
            },
            Slot("fr.phases", DiagTab.Frames, 8) {
                state.phases = FramesBuilder.phases(it, wallMs())
            },
            // Media
            Slot("md.tiers", DiagTab.Media, 8) { state.tiers = MediaBuilder.tiers(it) },
            Slot("md.decode", DiagTab.Media, 16) { state.decode = MediaBuilder.decode(it) },
            Slot("md.queue", DiagTab.Media, 8) { state.queue = MediaBuilder.queue(it) },
            Slot("md.caches", DiagTab.Media, 16) { state.caches = MediaBuilder.caches(it) },
            Slot("md.db", DiagTab.Media, 16) {
                val (bars, tiles) = MediaBuilder.database(it)
                state.dbBars = bars
                state.dbTiles = tiles
            },
            Slot("md.sync", DiagTab.Media, 16) {
                val (tiles, walk) = MediaBuilder.sync(it)
                state.syncTiles = tiles
                state.syncWalk = walk
            },
            // ML
            Slot("ml.governor", DiagTab.Ml, 4) {
                val (tiles, meters) = MlBuilder.governor(it)
                state.governorTiles = tiles
                state.governorMeters = meters
            },
            Slot("ml.lanes", DiagTab.Ml, 1) { pullLanes() },
            Slot("ml.queue", DiagTab.Ml, 4) { state.queueDepth = MlBuilder.queueDepth(it) },
            Slot("ml.residency", DiagTab.Ml, 4) { state.residency = MlBuilder.residency(it) },
            Slot("ml.spec", DiagTab.Ml, 4) {
                val (meters, tiles) = MlBuilder.speculation(it)
                state.specMeters = meters
                state.specTiles = tiles
            },
            Slot("ml.speed", DiagTab.Ml, 16) { state.speed = MlBuilder.speed(it) },
            Slot("ml.jobs", DiagTab.Ml, 6) { state.jobs = MlBuilder.recentJobs(it) },
            // Errors: always history, even in Live.
            Slot("er.exits", DiagTab.Errors, 16) {
                state.exits =
                    ErrorsBuilder.exits(
                        errorSource(it),
                        it.src.isLive || state.range == RangeId.Hour,
                        processName(),
                    )
            },
            Slot("er.crashes", DiagTab.Errors, 16) { loadCrashes() },
            Slot("er.table", DiagTab.Errors, 16) {
                state.errors = ErrorsBuilder.errors(errorSource(it))
            },
            // Storage
            Slot("st.view", DiagTab.Storage, 8) {
                state.storage = StorageBuilder.view(host)
                state.level = host.level
                state.captureCount = host.captureCount
            },
        )

    // ---- lifecycle --------------------------------------------------------------------------

    /** Starts the ticker (call on `ON_RESUME`). Idempotent. */
    fun onResume() {
        if (job?.isActive == true) return
        forceAll = true
        job =
            scope.launch(io) {
                while (isActive) {
                    val t0 = nanos()
                    runCatching { runTick() }
                    val spent = (nanos() - t0) / 1_000_000L
                    delay((TICK_MS - spent).coerceAtLeast(20L))
                }
            }
    }

    /** Cancels the ticker (call on `ON_PAUSE`). */
    fun onPause() {
        job?.cancel()
        job = null
    }

    fun selectTab(tab: DiagTab) {
        if (state.tab == tab) return
        state.tab = tab
        forceAll = true
    }

    fun selectRange(range: RangeId) {
        if (state.range == range) return
        state.range = range
        reader = null
        forceAll = true
    }

    fun setFrameFilter(screen: String?, mode: String?) {
        state.frameScreen = screen
        state.frameMode = mode
        forceAll = true
    }

    fun setErrorProcess(p: Int) {
        state.errorProcess = p
        reader = null
        forceAll = true
    }

    /** A finger is on [slotId]'s chart: it stops updating until released plus 1.5 s. */
    fun hold(slotId: String) {
        holds[slotId] = Long.MAX_VALUE
    }

    fun release(slotId: String) {
        holds[slotId] = nanos() + HOLD_AFTER_NS
    }

    fun freezeLanes(frozen: Boolean) {
        state.laneFrozen = frozen
    }

    fun setLaneWindow(ms: Int) {
        state.laneWindowMs = ms
    }

    // ---- the tick ---------------------------------------------------------------------------

    private fun runTick() {
        val n = tick++
        // The ribbon is a chrome slot: every tick, every tab, no divisor.
        if (state.ribbon.update(app.luma.core.telemetry.live.LiveRings.frames)) {
            stillTicks = 0
            state.ribbonCaption = ribbonCaption()
            state.deadlineUs = deadlineUs().toFloat()
        } else if (++stillTicks == STILL_AFTER_TICKS) {
            // Nothing drawn, so nothing measured: say so instead of showing a stale mode.
            state.ribbonCaption = "Still, no frames"
        }
        if (scrolling) return // coalesce: one catch-up on settle
        val all = forceAll || catchUp
        forceAll = false
        catchUp = false

        if (n % 4L == 0L || all) {
            if (liveWindow == null) startLive() else liveWindow?.tick()
            // 1 Hz thermal sample for the Live sparkline (Live has no windows to read back).
            host.live()?.gauge(M.ML_THERMAL)?.let { liveBuffers.pushThermal(it.toFloat()) }
        }
        val level = host.level
        state.level = level
        val now = nanos()
        val ctx by lazy { buildCtx(level) }
        for (s in slots) {
            if (s.tab != null && s.tab != state.tab) continue
            if (!all && n % s.every != 0L) continue
            if ((holds[s.id] ?: 0L) > now) continue
            s.run(ctx)
        }
        if (state.tab == DiagTab.Storage) pollCapture(n)
    }

    private fun startLive() {
        val stats = host.live() ?: return
        liveWindow = LiveWindow(stats).also { it.tick() }
    }

    private fun deadlineUs(): Double {
        val hz = host.refreshHz
        return if (hz > 1f) 1_000_000.0 / hz else 16_667.0
    }

    private fun buildCtx(level: Int): BuildCtx {
        return BuildCtx(sourceFor(state.range), level, wallMs(), deadlineUs(), liveBuffers)
    }

    private fun sourceFor(range: RangeId): MetricSource {
        if (range == RangeId.Live) {
            val w = liveWindow
            val stats = host.live()
            if (w != null && stats != null) return LiveSource(stats, w.now, w.baseline)
        }
        return historySource(if (range == RangeId.Live) RangeId.Hour else range)
    }

    private fun historySource(range: RangeId): MetricSource {
        val r = readerFor(range)
        val nowMin = wallMs() / 60_000L
        val tier = TelemetryReader.tierFor(range.minutes * 60_000L)
        return HistorySource(r, tier, nowMin - range.minutes, nowMin)
    }

    /** Segment decode is cached per range and refreshed at most every 15 s (rule 9). */
    private fun readerFor(range: RangeId): TelemetryReader {
        val now = nanos()
        val cached = reader
        if (cached != null && readerRange == range && now - readerAt < READER_TTL_NS) return cached
        val filter =
            when (state.errorProcess) {
                1 -> ProcessFilter.UiOnly
                2 -> ProcessFilter.MlOnly
                else -> ProcessFilter.Both
            }
        return host
            .openReader(if (state.tab == DiagTab.Errors) filter else ProcessFilter.Both)
            .also {
                reader = it
                readerAt = now
                readerRange = range
            }
    }

    /** 7 day exits regardless of the chip, a separate decode kept for the slow slot. */
    private fun weekSource(c: BuildCtx): MetricSource = historySource(RangeId.Week)

    /** The Errors tab reads history even in Live (nothing persists below a minute anyway). */
    private fun errorSource(c: BuildCtx): MetricSource =
        if (c.src.isLive) historySource(RangeId.Hour) else c.src

    private fun processName(): String? =
        when (state.errorProcess) {
            1 -> "Ui"
            2 -> "Ml"
            else -> null
        }

    private fun loadCrashes() {
        val r = readerFor(if (state.range == RangeId.Live) RangeId.Hour else state.range)
        artifacts = r.crashArtifacts()
        val p =
            when (state.errorProcess) {
                1 -> "ui"
                2 -> "ml"
                else -> null
            }
        state.crashes = ErrorsBuilder.crashes(artifacts, wallMs(), p)
    }

    fun openCrash(id: String) {
        val a = artifacts.firstOrNull { it.name == id } ?: return
        state.crashDetail = ErrorsBuilder.crashDetail(a, wallMs())
    }

    fun closeCrash() {
        state.crashDetail = null
    }

    private fun ribbonCaption(): String {
        val hz = host.refreshHz
        val ctx = app.luma.core.telemetry.UiContext.mode
        val mode =
            listOf("Idle", "Scroll", "Fling", "Scrub", "Pinch", "Drag", "Animating").getOrElse(
                ctx
            ) {
                "Idle"
            }
        return if (hz > 1f) "$mode, ${Math.round(hz)} Hz" else mode
    }

    // ---- lane timeline ----------------------------------------------------------------------

    private fun pullLanes() {
        val acc = laneAcc
        val before = nanos()
        if (!state.laneFrozen) {
            acc.pull()
            val n = acc.window(before, state.laneWindowMs * 1_000_000L, laneOut)
            // Hand the UI its own copy so the next window() cannot tear what is being drawn.
            state.lanes.publish(laneOut.copyOf(n * 3), n, before, acc.alive)
        } else if (!acc.alive) {
            state.lanes.publish(LongArray(0), 0, before, false)
        }
        state.laneCaption =
            if (!acc.alive) "ML process restarting"
            else if (state.laneFrozen) "Frozen" else "Live, last ${state.laneWindowMs / 1000.0} s"
    }

    // ---- storage actions --------------------------------------------------------------------

    fun setLevel(level: Int) {
        scope.launch(io) {
            host.level = level
            state.level = level
            forceAll = true
        }
    }

    /** Writes the `.lumatel` bundle to [open]'s stream (from `ACTION_CREATE_DOCUMENT`). */
    fun export(name: String, open: () -> OutputStream?) {
        state.export = ExportUi.Busy
        scope.launch(io) {
            val ok = runCatching {
                open()?.use { host.exportBundle(it) } ?: error("no stream")
            }
                .isSuccess
            state.export = if (ok) ExportUi.Done else ExportUi.Failed
            state.exportMessage =
                if (ok) "Saved $name" else "Could not save the file. Try another location."
        }
    }

    fun deleteTelemetry() {
        scope.launch(io) {
            host.deleteAll()
            state.deleted = true
            reader = null
            forceAll = true
        }
    }

    fun requestCapture() {
        scope.launch(io) {
            host.requestCapture()
            state.capture = StorageBuilder.captureUi(host.captureState)
            state.captureCount = host.captureCount
        }
    }

    private fun pollCapture(n: Long) {
        // 2 Hz while a capture runs, otherwise only on the storage divisor.
        if (state.capture == CaptureUi.Busy || n % 8L == 0L) {
            state.capture = StorageBuilder.captureUi(host.captureState)
            state.captureCount = host.captureCount
        }
    }

    private companion object {
        const val TICK_MS = 250L
        const val STILL_AFTER_TICKS = 4
        const val HOLD_AFTER_NS = 1_500_000_000L
        const val READER_TTL_NS = 15_000_000_000L
    }
}
