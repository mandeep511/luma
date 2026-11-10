package app.luma.core.telemetry.catalog

import app.luma.core.telemetry.Level
import app.luma.core.telemetry.MetricGroup
import app.luma.core.telemetry.MetricUnit
import app.luma.core.telemetry.Writer
import app.luma.core.telemetry.dim

/**
 * The platform-level slice of the section 1 catalog: frames, startup, exits, process and errors.
 * These groups are owned by `:core:telemetry` (not by a feature) because several modules and the
 * Diagnostics screen share their dimension enums. `:core:telemetry-android` always registers
 * [standardGroups] in addition to the Metro `Set<MetricGroup>` multibinding.
 *
 * Package note: deliberately not `app.luma.core.telemetry`, so the unit tests' synthetic catalog
 * (which declares its own `Screen`, `Mode`, `FrameTelemetry`) never collides with these.
 */

/** About twelve screens (section 1). The ordinal is the dimension index and is stored on disk. */
enum class UiScreen {
    All,
    DateScrub,
    Folders,
    Explore,
    Search,
    People,
    Viewer,
    Editor,
    Wardrobe,
    Sources,
    Diagnostics,
    Other,
}

/** Interaction mode shared with the ML governor (section 1). */
enum class UiMode {
    Idle,
    Scroll,
    Fling,
    Scrub,
    Pinch,
    Drag,
    Animating,
}

/** Janky-frame phase split (Full level). */
enum class FramePhase {
    Input,
    Anim,
    Layout,
    Draw,
    Sync,
    Swap,
}

enum class StartType {
    Cold,
    Warm,
    Hot,
}

/** Which OS process a series or exit belongs to (section 8.2). */
enum class ProcessKind {
    Ui,
    Ml,
}

enum class ExitReason {
    Lmk,
    Anr,
    Crash,
    NativeCrash,
    Freezer,
    Resource,
    UserRequested,
    Signalled,
    DependencyDied,
    Other,
}

enum class StrictKind {
    DiskRead,
    DiskWrite,
    Network,
    SlowCall,
    UnbufferedIo,
    Other,
}

enum class TrimKind {
    UiHidden,
    RunningModerate,
    RunningLow,
    RunningCritical,
    Background,
    Moderate,
    Complete,
}

enum class ErrDomain {
    Library,
    Media,
    Thumbs,
    Db,
    Sync,
    Viewer,
    Editor,
    Export,
    Ml,
    Search,
    People,
    Wardrobe,
    Network,
    Storage,
    Other,
}

/** Closed set of error codes: telemetry never records a message (principle T4). */
enum class ErrCode {
    Unknown,
    Io,
    NoSpace,
    Timeout,
    Oom,
    Decode,
    Corrupt,
    Denied,
    Cancelled,
    Unsupported,
    Unavailable,
    Other,
}

enum class Strategy {
    Retry,
    Fallback,
    Degrade,
    Skip,
}

/**
 * Frames (section 1, section 7). Every metric is [Writer.Affine]: frame metrics arrive on the one
 * `luma-signals` handler thread. The `[screen x mode]` dimensions select the series from
 * `UiContext`.
 *
 * Bucket ranges follow diagnostics.md section 4.2: `total_us` is 2 to 64 ms at 8 per octave (40
 * bars); overrun is coarser (4 per octave).
 */
object FrameTelemetry : MetricGroup("frame") {
    val total = counter("total", dim<UiScreen>(), dim<UiMode>(), writer = Writer.Affine)
    val missed = counter("missed", dim<UiScreen>(), dim<UiMode>(), writer = Writer.Affine)
    val frozen = counter("frozen", dim<UiScreen>(), dim<UiMode>(), writer = Writer.Affine)
    val metricsDropped =
        counter("metrics_dropped", dim<UiScreen>(), dim<UiMode>(), writer = Writer.Affine)
    val overrunUs =
        histogram(
            "overrun_us",
            MetricUnit.Micros,
            250L..64_000L,
            dim<UiScreen>(),
            dim<UiMode>(),
            subBits = 2,
            writer = Writer.Affine,
        )
    val totalUs =
        histogram(
            "total_us",
            MetricUnit.Micros,
            2_000L..64_000L,
            dim<UiScreen>(),
            dim<UiMode>(),
            writer = Writer.Affine,
        )

    /** Janky frames only, Full level. One histogram per phase through a dimension. */
    val phaseUs =
        histogram(
            "phase_us",
            MetricUnit.Micros,
            100L..64_000L,
            dim<FramePhase>(),
            subBits = 2,
            minLevel = Level.FULL,
            writer = Writer.Affine,
        )
    val refreshHz = gauge("refresh_hz", MetricUnit.Count)

    /** `a` = overrun us, `b` = `screen shl 8 or mode`. Rate limited by the collector to 1 per s. */
    val jank = event("jank", minLevel = Level.FULL)
}

object StartupTelemetry : MetricGroup("startup") {
    val count = counter("count", dim<StartType>())
    val appCreateUs =
        histogram(
            "app_create_us",
            MetricUnit.Micros,
            1_000L..30_000_000L,
            dim<StartType>(),
            subBits = 2,
        )
    val firstFrameUs =
        histogram(
            "first_frame_us",
            MetricUnit.Micros,
            1_000L..30_000_000L,
            dim<StartType>(),
            subBits = 2,
        )
    val fullyDrawnUs =
        histogram(
            "fully_drawn_us",
            MetricUnit.Micros,
            1_000L..30_000_000L,
            dim<StartType>(),
            subBits = 2,
        )
    val graphUs =
        histogram("graph_us", MetricUnit.Micros, 1_000L..30_000_000L, dim<StartType>(), subBits = 2)
    val dbOpenUs =
        histogram(
            "db_open_us",
            MetricUnit.Micros,
            1_000L..30_000_000L,
            dim<StartType>(),
            subBits = 2,
        )

    /** `ProfileVerifier` compilation status code. */
    val profileStatus = gauge("profile_status", MetricUnit.Count)

    /** `a` = `ApplicationStartInfo` reason, `b` = start type ordinal. */
    val start = event("start", minLevel = Level.BASIC)
}

object ExitTelemetry : MetricGroup("exit") {
    val reason = counter("reason", dim<ExitReason>(), dim<ProcessKind>())
    val pssAtDeathKib =
        histogram(
            "pss_at_death_kib",
            MetricUnit.Kib,
            1_024L..8_388_608L,
            dim<ExitReason>(),
            subBits = 2,
        )

    /** Protected events: `packed` = process ordinal, `a` = timestamp ms, `b` = pss kib. */
    val crash = event("crash", minLevel = Level.BASIC, protected = true)
    val anr = event("anr", minLevel = Level.BASIC, protected = true)
    val nativeCrash = event("native_crash", minLevel = Level.BASIC, protected = true)
}

object ProcTelemetry : MetricGroup("proc") {
    val trim = counter("trim", dim<TrimKind>())
    val strictmode = counter("strictmode", dim<StrictKind>(), minLevel = Level.FULL)
    val session = counter("session")
    val sessionS = histogram("session_s", MetricUnit.Seconds, 1L..86_400L, subBits = 2)
    val screenDwellS =
        histogram("screen_dwell_s", MetricUnit.Seconds, 1L..7_200L, dim<UiScreen>(), subBits = 2)
    val rssKib = gauge("rss_kib", MetricUnit.Kib)
    val javaKib = gauge("java_kib", MetricUnit.Kib)
    val nativeKib = gauge("native_kib", MetricUnit.Kib)
    val pssKib = gauge("pss_kib", MetricUnit.Kib)
    val storageFreeBucket = gauge("storage_free_bucket", MetricUnit.Count)
}

/**
 * Errors and recoveries (section 6.6 rule 4). There is no message parameter anywhere: a Throwable
 * contributes only hashes of its class-name chain and top frames.
 */
object ErrorTelemetry : MetricGroup("error") {
    val raised = counter("raised", dim<ErrDomain>(), dim<ErrCode>())
    val recovered = counter("recovered", dim<ErrDomain>(), dim<Strategy>())
    val recoveryUs =
        histogram(
            "recovery_us",
            MetricUnit.Micros,
            100L..60_000_000L,
            dim<ErrDomain>(),
            subBits = 2,
        )

    /**
     * Always kept, rate capped. `packed` = domain shl 8 or code, `a` = class hash, `b` = frames
     * hash.
     */
    val raisedEvent = event("raised_event", minLevel = Level.BASIC, protected = true)

    fun raise(domain: ErrDomain, code: ErrCode) {
        raised.inc(domain, code)
        raisedEvent.emit((domain.ordinal.toLong() shl 8) or code.ordinal.toLong(), 0L, 0L)
    }

    fun raise(domain: ErrDomain, t: Throwable) {
        val code = codeOf(t)
        raised.inc(domain, code)
        if (!raisedEvent.enabled) return
        var classHash = 17L
        var cause: Throwable? = t
        var depth = 0
        while (cause != null && depth < 8) {
            classHash = classHash * 31 + cause.javaClass.name.hashCode()
            cause = cause.cause
            depth++
        }
        var frames = 7L
        val st = t.stackTrace
        for (i in 0 until minOf(8, st.size)) {
            frames = frames * 31 + st[i].className.hashCode()
            frames = frames * 31 + st[i].methodName.hashCode()
        }
        raisedEvent.emit(
            (domain.ordinal.toLong() shl 8) or code.ordinal.toLong(),
            classHash,
            frames,
        )
    }

    fun recovered(domain: ErrDomain, strategy: Strategy) = recovered.inc(domain, strategy)

    fun codeOf(t: Throwable): ErrCode =
        when (t) {
            is OutOfMemoryError -> ErrCode.Oom
            is java.io.FileNotFoundException -> ErrCode.Unavailable
            is java.util.concurrent.TimeoutException,
            is java.net.SocketTimeoutException -> ErrCode.Timeout
            is java.util.concurrent.CancellationException -> ErrCode.Cancelled
            is SecurityException -> ErrCode.Denied
            is UnsupportedOperationException -> ErrCode.Unsupported
            is java.io.IOException ->
                if (t.message?.contains("ENOSPC") == true) ErrCode.NoSpace else ErrCode.Io
            else -> ErrCode.Unknown
        }
}

/** Groups registered unconditionally by `:core:telemetry-android`. */
val standardGroups: List<MetricGroup> =
    listOf(FrameTelemetry, StartupTelemetry, ExitTelemetry, ProcTelemetry, ErrorTelemetry)
