package app.luma.core.telemetry

/**
 * Telemetry levels (docs/architecture/telemetry.md section 10). Plain ints so a check is one
 * compare.
 */
object Level {
    const val OFF = 0
    const val BASIC = 1
    const val FULL = 2
    const val DEBUG = 3

    fun name(level: Int): String =
        when (level) {
            OFF -> "Off"
            BASIC -> "Basic"
            FULL -> "Full"
            DEBUG -> "Debug"
            else -> "Level($level)"
        }
}

/**
 * Compile-time ceiling. Deliberately `static final` but NOT `const`, so the Kotlin compiler does
 * not inline it and R8 can substitute it with `-assumevalues` (see `r8/telemetry-release.pro`):
 * `MAX_LEVEL == 0` folds every record method to an empty body, and `MAX_LEVEL < DEBUG` removes
 * [debugOnly] blocks.
 */
object TelemetryBuild {
    @JvmField val MAX_LEVEL: Int = Level.DEBUG
}

/** Runs [block] only in builds that keep Debug-level code (R8 strips it from release). */
inline fun debugOnly(block: () -> Unit) {
    if (TelemetryBuild.MAX_LEVEL >= Level.DEBUG && Cells.level >= Level.DEBUG) block()
}

/** Hook for Perfetto sections; installed once by `:core:telemetry-android`. */
interface Tracer {
    fun begin(label: String)

    fun end()
}

object NoopTracer : Tracer {
    override fun begin(label: String) = Unit

    override fun end() = Unit
}

/** The narrow control surface the Diagnostics feature depends on. */
interface TelemetryControl {
    var level: Int

    /** Snapshots, encodes and persists everything recorded so far. */
    fun flushNow(sync: Boolean = false)
}

/** Wall and monotonic clocks, injectable so windows and rollovers are testable. */
interface TelemetryClock {
    fun wallMs(): Long

    /** Monotonic nanoseconds. Must share a base with [System.nanoTime] (event timestamps). */
    fun nanos(): Long

    object System : TelemetryClock {
        override fun wallMs(): Long = java.lang.System.currentTimeMillis()

        override fun nanos(): Long = java.lang.System.nanoTime()
    }
}

class TelemetryConfig(
    /** The thread that owns the single-writer main stripe. Defaults to the starting thread. */
    val mainThread: Thread = Thread.currentThread(),
    val level: Int = Level.FULL,
    /** Debug builds: throw on a registry violation. Release: drop the metric and count it. */
    val strict: Boolean = false,
    val ringCapacity: Int = EventRing.DEFAULT_CAPACITY,
)

object Telemetry {
    /** Perfetto hook. One implementation at runtime, so call sites stay monomorphic. */
    @JvmField var tracer: Tracer = NoopTracer

    /** Current runtime level (eventually visible; changes are rare). */
    var level: Int
        get() = Cells.level
        set(value) {
            Cells.level = value.coerceIn(Level.OFF, TelemetryBuild.MAX_LEVEL)
        }

    /**
     * Freezes the registry: assigns slot offsets, sizes the recorder arrays once and validates
     * names. Call as the first line of `Application.onCreate` on the main thread. [groups] is the
     * Metro `Set<MetricGroup>` multibinding, so `:app` never lists groups by hand.
     */
    fun start(
        groups: Collection<MetricGroup>,
        config: TelemetryConfig = TelemetryConfig(),
    ): Registry {
        val registry = Registry.freeze(groups, config)
        Cells.install(registry, config)
        return registry
    }

    /** Test hook: records nothing until [start] is called again. */
    fun stop() = Cells.uninstall()
}

/** Interaction context: `screen shl 8 or mode` in one volatile int (section 6.5). */
object UiContext {
    @Volatile @JvmField var packed: Int = 0

    fun set(screen: Int, mode: Int) {
        packed = (screen shl 8) or (mode and 0xFF)
    }

    val screen: Int
        get() = packed ushr 8

    val mode: Int
        get() = packed and 0xFF
}
