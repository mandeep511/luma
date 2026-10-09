package app.luma.core.common

/**
 * Telemetry hook for named trace sections. Pure Kotlin so every module (including JVM-only ones)
 * can mark its load and bind paths; `:app` installs a Perfetto-backed [Tracer] at startup, and the
 * telemetry module (docs/architecture/telemetry.md, `traced {}`) will later replace it without
 * touching call sites.
 *
 * Labels must be static strings: never media paths, file names or user data.
 */
public interface Tracer {
    public val isEnabled: Boolean

    public fun begin(label: String)

    public fun end()
}

public object LumaTrace {
    /** Volatile so a tracer installed on the main thread is visible to IO/decoder threads. */
    @Volatile
    public var tracer: Tracer = NoOpTracer
        private set

    public fun install(tracer: Tracer) {
        this.tracer = tracer
    }

    private object NoOpTracer : Tracer {
        override val isEnabled: Boolean
            get() = false

        override fun begin(label: String) = Unit

        override fun end() = Unit
    }
}

/**
 * Synchronous trace section. Costs one volatile read and a branch when tracing is off. Never wrap a
 * suspension point: a section must begin and end on the same thread.
 */
public inline fun <T> traceSection(label: String, block: () -> T): T {
    val tracer = LumaTrace.tracer
    if (!tracer.isEnabled) return block()
    tracer.begin(label)
    try {
        return block()
    } finally {
        tracer.end()
    }
}
