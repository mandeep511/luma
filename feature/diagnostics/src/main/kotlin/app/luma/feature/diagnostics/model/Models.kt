package app.luma.feature.diagnostics.model

import androidx.compose.runtime.Immutable
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf

/** The six tabs of the screen (docs/design/diagnostics.md section 3). */
enum class DiagTab(val label: String) {
    Overview("Overview"),
    Frames("Frames"),
    Media("Media"),
    Ml("ML"),
    Errors("Errors"),
    Storage("Storage"),
}

/**
 * Range chips. [minutes] is 0 for Live (the in-memory window). The reader picks the tier by span:
 * minute up to 7 d, hour up to 90 d, day beyond (telemetry.md section 12).
 */
enum class RangeId(val label: String, val minutes: Long) {
    Live("Live", 0L),
    Hour("1 h", 60L),
    Day("24 h", 24L * 60),
    Week("7 d", 7L * 24 * 60),
    Month("30 d", 30L * 24 * 60),
    Year("1 y", 365L * 24 * 60),
}

/** Status is always shown with a shape and a word, never colour alone (section 8). */
enum class Status(val word: String) {
    None(""),
    Ok("on target"),
    Near("near target"),
    Over("over target"),
}

/** Immutable float series with content equality, so an unchanged chart is never redrawn. */
@Immutable
class Series(val values: FloatArray) {
    val size: Int
        get() = values.size

    val isEmpty: Boolean
        get() = values.isEmpty()

    override fun equals(other: Any?): Boolean =
        other is Series && values.contentEquals(other.values)

    override fun hashCode(): Int = values.contentHashCode()

    companion object {
        val Empty = Series(FloatArray(0))
    }
}

/** Every text is pre-formatted to its displayed precision, so equal text means no recomposition. */
@Immutable
data class TileData(val label: String, val value: String, val status: Status = Status.None)

@Immutable
data class MeterData(
    val label: String,
    val valueText: String,
    /** 0..1 fill. */
    val ratio: Float,
    /** 0..1 target tick, or -1 for none. */
    val tick: Float = -1f,
    val status: Status = Status.None,
    val note: String = "",
)

/** Bullet bar: bar = p95, tick = p50, target line (section 4.1 Startup, 4.3 Decode time). */
@Immutable
data class RangeBarData(
    val label: String,
    val valueText: String,
    val p95: Float,
    val p50: Float,
    val target: Float = -1f,
    val status: Status = Status.None,
)

@Immutable
data class Seg(
    val label: String,
    val valueText: String,
    val fraction: Float,
    val emphasis: Boolean = false,
)

@Immutable
data class TableData(
    val headers: ImmutableList<String>,
    val rows: ImmutableList<ImmutableList<String>>,
    val rowStatus: ImmutableList<Status> = persistentListOf(),
    val emptyText: String = "No data yet",
) {
    val isEmpty: Boolean
        get() = rows.isEmpty()
}

/** Marks a slot whose data cannot be shown, with the reason (section 8 "Whole screen"). */
enum class Gate {
    Open,
    NoData,
    LevelOff,
    NeedsFull,
}

// ---- Overview ----------------------------------------------------------------------------------

@Immutable
data class HeroData(
    val gate: Gate = Gate.NoData,
    val valueText: String = "",
    val caption: String = "",
    val status: Status = Status.None,
    /** Fill of the 0..2 % meter. */
    val meterRatio: Float = 0f,
    val spark: Series = Series.Empty,
    val tiles: ImmutableList<TileData> = persistentListOf(),
    val partial: Boolean = false,
)

@Immutable
data class StartupData(
    val gate: Gate = Gate.NoData,
    val bars: ImmutableList<RangeBarData> = persistentListOf(),
    val tiles: ImmutableList<TileData> = persistentListOf(),
)

@Immutable
data class MemoryData(
    val gate: Gate = Gate.NoData,
    val stack: ImmutableList<Seg> = persistentListOf(),
    val pss: MeterData? = null,
    val ml: MeterData? = null,
    val lmk: String = "",
)

@Immutable
data class ThermalData(
    val gate: Gate = Gate.NoData,
    val valueText: String = "",
    val zoneText: String = "",
    val series: Series = Series.Empty,
    /** Duty-cycle start (0.5) and bulk-off (0.85) as 0..1 fractions of the chart height. */
    val zones: Series = Series.Empty,
    val tiles: ImmutableList<TileData> = persistentListOf(),
)

@Immutable
data class IndexingData(
    val gate: Gate = Gate.NoData,
    val meters: ImmutableList<MeterData> = persistentListOf(),
    val statusLine: String = "",
)

@Immutable
data class FooterData(
    val levelText: String = "",
    val bytesText: String = "",
    val levelOff: Boolean = false,
)

// ---- Frames ------------------------------------------------------------------------------------

@Immutable
data class HistogramView(
    val gate: Gate = Gate.NoData,
    /** Frame counts per bar, in order (40 bars at 8 per octave, 2 to 64 ms). */
    val counts: Series = Series.Empty,
    /** Bar index (fractional) of the deadline, and of p50 / p95 / p99. -1 = absent. */
    val deadlineAt: Float = -1f,
    val p50At: Float = -1f,
    val p95At: Float = -1f,
    val p99At: Float = -1f,
    val loLabel: String = "",
    val hiLabel: String = "",
    val bucketLabels: ImmutableList<String> = persistentListOf(),
    val summary: String = "",
    val total: Long = 0L,
    val sampleCaveat: String = "",
)

@Immutable
data class MultipleData(
    val label: String,
    val series: Series,
    val valueText: String,
    val deadline: Float,
)

@Immutable
data class PhasesData(
    val gate: Gate = Gate.NoData,
    val segs: ImmutableList<Seg> = persistentListOf(),
    val jank: TableData = TableData(persistentListOf(), persistentListOf()),
)

// ---- Media -------------------------------------------------------------------------------------

@Immutable
data class TiersData(
    val gate: Gate = Gate.NoData,
    val heroText: String = "",
    val heroCaption: String = "",
    val spark: Series = Series.Empty,
    /** memory, disk, provider, decode shares (decode is the accent). */
    val segs: ImmutableList<Seg> = persistentListOf(),
)

@Immutable
data class MeterListData(
    val gate: Gate = Gate.NoData,
    val meters: ImmutableList<MeterData> = persistentListOf(),
)

@Immutable
data class BarListData(
    val gate: Gate = Gate.NoData,
    val bars: ImmutableList<RangeBarData> = persistentListOf(),
)

@Immutable
data class TileGridData(
    val gate: Gate = Gate.NoData,
    val tiles: ImmutableList<TileData> = persistentListOf(),
)

@Immutable
data class TableSlot(
    val gate: Gate = Gate.NoData,
    val table: TableData = TableData(persistentListOf(), persistentListOf()),
)

// ---- ML ----------------------------------------------------------------------------------------

@Immutable
data class ResidencyRow(val name: String, val notches: Int, val state: String, val mib: String)

@Immutable
data class ResidencyData(
    val gate: Gate = Gate.NoData,
    val rows: ImmutableList<ResidencyRow> = persistentListOf(),
)

@Immutable
data class QueueRow(
    val cls: Int,
    val name: String,
    val count: String,
    val fraction: Float,
    val note: String,
)

@Immutable
data class QueueData(
    val gate: Gate = Gate.NoData,
    val rows: ImmutableList<QueueRow> = persistentListOf(),
)

// ---- Errors ------------------------------------------------------------------------------------

@Immutable
data class ExitRow(
    val label: String,
    val total: String,
    val series: Series,
    /** Never-expected exits (crash, ANR, killed for memory) draw in the error colour. */
    val unexpected: Boolean,
)

@Immutable
data class ExitsView(
    val gate: Gate = Gate.NoData,
    val rows: ImmutableList<ExitRow> = persistentListOf(),
    val emptyText: String = "",
)

@Immutable
data class CrashRowData(
    val id: String,
    val kind: String,
    val process: String,
    val title: String,
    val whenText: String,
)

@Immutable
data class CrashesView(
    val gate: Gate = Gate.NoData,
    val rows: ImmutableList<CrashRowData> = persistentListOf(),
)

@Immutable data class CrashDetail(val title: String, val meta: String, val text: String)

// ---- Storage -----------------------------------------------------------------------------------

@Immutable
data class StorageView(
    val usedText: String = "",
    val capText: String = "",
    /** Used / cap, and the 7 MiB cleanup tick. */
    val ratio: Float = 0f,
    val tick: Float = 0f,
    val tiers: TableData = TableData(persistentListOf(), persistentListOf()),
    val others: TableData = TableData(persistentListOf(), persistentListOf()),
    val level: Int = 0,
    val debugCountdown: String = "",
    val freeText: String = "",
    val pausedNotice: String = "",
)

enum class CaptureUi {
    Unsupported,
    Idle,
    Busy,
    Done,
    Failed,
    LimitReached,
}

enum class ExportUi {
    Idle,
    Busy,
    Done,
    Failed,
}
