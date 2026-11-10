package app.luma.feature.diagnostics.state

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.core.telemetry.live.FrameRing
import app.luma.feature.diagnostics.model.BarListData
import app.luma.feature.diagnostics.model.CaptureUi
import app.luma.feature.diagnostics.model.CrashDetail
import app.luma.feature.diagnostics.model.CrashesView
import app.luma.feature.diagnostics.model.DiagTab
import app.luma.feature.diagnostics.model.ExitsView
import app.luma.feature.diagnostics.model.ExportUi
import app.luma.feature.diagnostics.model.FooterData
import app.luma.feature.diagnostics.model.HeroData
import app.luma.feature.diagnostics.model.HistogramView
import app.luma.feature.diagnostics.model.IndexingData
import app.luma.feature.diagnostics.model.MemoryData
import app.luma.feature.diagnostics.model.MeterListData
import app.luma.feature.diagnostics.model.MultipleData
import app.luma.feature.diagnostics.model.PhasesData
import app.luma.feature.diagnostics.model.QueueData
import app.luma.feature.diagnostics.model.RangeId
import app.luma.feature.diagnostics.model.ResidencyData
import app.luma.feature.diagnostics.model.StartupData
import app.luma.feature.diagnostics.model.StorageView
import app.luma.feature.diagnostics.model.TableData
import app.luma.feature.diagnostics.model.TableSlot
import app.luma.feature.diagnostics.model.ThermalData
import app.luma.feature.diagnostics.model.TiersData
import app.luma.feature.diagnostics.model.TileData
import app.luma.feature.diagnostics.model.TileGridData
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/**
 * The 600-frame ribbon and the Live frame strip. Data lives in a plain double-buffered array, and
 * [version] is read only in draw lambdas, so a 4 Hz update invalidates draw and never recomposes
 * (diagnostics.md section 7 rules 7 and 8). The writer is the single controller thread.
 */
@Stable
class RibbonState {
    private var front = LongArray(FrameRing.CAPACITY)
    private var back = LongArray(FrameRing.CAPACITY)

    @Volatile
    var count: Int = 0
        private set

    /** Total frames ever written when this copy was taken; lets the controller skip no-op ticks. */
    @Volatile
    var written: Long = -1L
        private set

    var version by mutableIntStateOf(0)
        private set

    /** The array to draw from; valid for [count] entries, oldest first. */
    val frames: LongArray
        get() = front

    /** Copies the ring. Returns false (and does nothing) when no frame arrived since last time. */
    fun update(ring: FrameRing): Boolean {
        val w = ring.written
        if (w == written) return false
        val n = ring.copyLatest(back)
        val old = front
        front = back
        back = old
        count = n
        written = w
        version++
        return true
    }

    fun clear() {
        count = 0
        written = -1L
        version++
    }
}

/** The ML lane timeline snapshot, same double-buffer and draw-only versioning as [RibbonState]. */
@Stable
class LaneState {
    /** Triples `(startNanos, w1, jobId)` of the records inside the window, oldest first. */
    @Volatile
    var words: LongArray = LongArray(0)
        private set

    @Volatile
    var count: Int = 0
        private set

    /** `System.nanoTime()` at the right edge of the chart. */
    @Volatile
    var nowNanos: Long = 0L
        private set

    /** False when `:ml` is unreachable: the timeline greys (section 8). */
    @Volatile
    var alive: Boolean = true
        private set

    var version by mutableIntStateOf(0)
        private set

    fun publish(words: LongArray, count: Int, nowNanos: Long, alive: Boolean) {
        this.words = words
        this.count = count
        this.nowNanos = nowNanos
        this.alive = alive
        version++
    }
}

/**
 * Everything the screen shows, one observable value per slot. Slots hold immutable, pre-formatted
 * data, so assigning an equal value is a no-op and only a slot whose displayed content changed
 * recomposes (and then only that slot's composable). Writers run on an IO thread: snapshot state
 * may be written from any thread.
 */
@Stable
class DiagnosticsState {
    // ---- navigation state (UI owned, mirrored into the controller) ---------------------------
    var tab by mutableStateOf(DiagTab.Overview)
    var range by mutableStateOf(RangeId.Live)
    var frameScreen by mutableStateOf<String?>(null)
    var frameMode by mutableStateOf<String?>(null)
    var histogramLog by mutableStateOf(true)
    var histogramAsTable by mutableStateOf(false)

    /** 0 both processes, 1 app only, 2 `:ml` only. */
    var errorProcess by mutableIntStateOf(0)

    // ---- chrome -----------------------------------------------------------------------------
    val ribbon = RibbonState()
    val lanes = LaneState()
    var ribbonCaption by mutableStateOf("")

    /** Frame deadline in microseconds, from the display refresh rate (16.7 ms until known). */
    var deadlineUs by mutableFloatStateOf(16_667f)
    var level by mutableIntStateOf(0)
    var partialNotice by mutableStateOf("")
    var laneFrozen by mutableStateOf(false)
    var laneWindowMs by mutableIntStateOf(10_000)
    var laneCaption by mutableStateOf("")

    // ---- overview ---------------------------------------------------------------------------
    var hero by mutableStateOf(HeroData())
    var screens by mutableStateOf(TableData(persistentListOf(), persistentListOf()))
    var startup by mutableStateOf(StartupData())
    var memory by mutableStateOf(MemoryData())
    var thermal by mutableStateOf(ThermalData())
    var indexing by mutableStateOf(IndexingData())
    var exitTiles by mutableStateOf<ImmutableList<TileData>>(persistentListOf())
    var footer by mutableStateOf(FooterData())

    // ---- frames -----------------------------------------------------------------------------
    var distribution by mutableStateOf(HistogramView())
    var multiples by mutableStateOf<ImmutableList<MultipleData>>(persistentListOf())
    var phases by mutableStateOf(PhasesData())

    // ---- media ------------------------------------------------------------------------------
    var tiers by mutableStateOf(TiersData())
    var decode by mutableStateOf(BarListData())
    var queue by mutableStateOf(TableSlot())
    var caches by mutableStateOf(MeterListData())
    var dbBars by mutableStateOf(BarListData())
    var dbTiles by mutableStateOf(TileGridData())
    var syncTiles by mutableStateOf(TileGridData())
    var syncWalk by mutableStateOf(TableSlot())

    // ---- ml ---------------------------------------------------------------------------------
    var governorTiles by mutableStateOf(TileGridData())
    var governorMeters by mutableStateOf(MeterListData())
    var queueDepth by mutableStateOf(QueueData())
    var residency by mutableStateOf(ResidencyData())
    var specMeters by mutableStateOf(MeterListData())
    var specTiles by mutableStateOf(TileGridData())
    var speed by mutableStateOf(TableSlot())
    var jobs by mutableStateOf(TableSlot())

    // ---- errors -----------------------------------------------------------------------------
    var exits by mutableStateOf(ExitsView())
    var crashes by mutableStateOf(CrashesView())
    var errors by mutableStateOf(TableSlot())
    var crashDetail by mutableStateOf<CrashDetail?>(null)

    // ---- storage ----------------------------------------------------------------------------
    var storage by mutableStateOf(StorageView())
    var capture by mutableStateOf(CaptureUi.Idle)
    var captureCount by mutableIntStateOf(0)
    var export by mutableStateOf(ExportUi.Idle)
    var exportMessage by mutableStateOf("")
    var deleted by mutableStateOf(false)
}
