package app.luma.core.telemetry

import app.luma.core.telemetry.live.LaneSource
import app.luma.core.telemetry.live.LiveStats
import app.luma.core.telemetry.reader.TelemetryReader
import java.io.OutputStream

/** Which process's segments a read covers (section 8.2). */
enum class ProcessFilter {
    Both,
    UiOnly,
    MlOnly,
}

/** State of the optional ProfilingManager capture (API 35, telemetry.md section 7, decision U5). */
enum class CaptureState {
    /** API below 35 or the platform refused. */
    Unsupported,
    Idle,
    Busy,
    Done,
    Failed,

    /** Two captures already exist (the `captures/` area keeps at most two). */
    LimitReached,
}

/** A row under Storage, "Everything else". */
class StorageEntry(val label: String, val bytes: Long)

/**
 * What the Diagnostics feature needs from the platform layer, so `:feature:diagnostics` depends
 * only on `:core:telemetry` (section 12, 13). `:core:telemetry-android` provides the one
 * implementation; `:app` binds it in the Metro graph.
 *
 * Every method except the cheap getters blocks on I/O: call from `Dispatchers.IO`.
 */
interface DiagnosticsHost : TelemetryControl {
    val isAvailable: Boolean

    /** In-memory aggregates for the Live range; null while telemetry has not started. */
    fun live(): LiveStats?

    /** Opens a fresh reader over the persisted segments, after flushing the open window. */
    fun openReader(filter: ProcessFilter = ProcessFilter.Both): TelemetryReader

    /** Lane records of the `:ml` process (or the local ring). */
    val lanes: LaneSource

    /** Per-tier bytes from the quota manager; no file listing on a tick. */
    fun usage(): Map<StoreTier, Long>

    val capBytes: Long

    /**
     * Thumbnail cache, vector index, models, trace captures, free storage (from registered probes).
     */
    fun otherStorage(): List<StorageEntry>

    /** Free device storage in bytes; telemetry pauses minute blocks below 200 MiB. */
    fun freeBytes(): Long

    /** Milliseconds until Debug reverts to Full, or -1. */
    fun debugRemainingMs(): Long

    /** Writes the `.lumatel` bundle. [out] is closed by the caller. */
    fun exportBundle(out: OutputStream)

    /** Deletes every persisted segment, event and artifact, and resets the in-memory deltas. */
    fun deleteAll()

    val captureState: CaptureState

    /** Starts a system trace (API 35). Completion is observed through [captureState]. */
    fun requestCapture()

    /** Number of capture files kept. */
    val captureCount: Int

    /** Display refresh rate in Hz, or 0 before the first frame; sets the deadline line. */
    val refreshHz: Float
}
