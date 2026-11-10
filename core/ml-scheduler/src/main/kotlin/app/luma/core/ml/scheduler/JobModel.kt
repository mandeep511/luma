package app.luma.core.ml.scheduler

import app.luma.core.ml.api.Priority
import kotlinx.coroutines.CoroutineDispatcher

/** Monotonic clock in nanoseconds. Tests inject virtual time. */
public fun interface MonoClock {
    public fun nanos(): Long

    public companion object {
        public val System: MonoClock = MonoClock { java.lang.System.nanoTime() }
    }
}

/** Wall clock in epoch millis, for durable leases that outlive the process. */
public fun interface WallClock {
    public fun millis(): Long

    public companion object {
        public val System: WallClock = WallClock { java.lang.System.currentTimeMillis() }
    }
}

/** Priority classes (section 1.2). Ordinal order is strict priority. */
public enum class JobClass {
    C0,
    C1,
    C2,
    C3,
    C4;

    public companion object {
        public fun of(priority: Priority): JobClass =
            when (priority) {
                Priority.Interactive -> C0
                Priority.Visible -> C1
                Priority.Speculative -> C2
                Priority.Bulk -> C3
                Priority.Opportunistic -> C4
            }

        public fun min(a: JobClass, b: JobClass): JobClass = if (a.ordinal <= b.ordinal) a else b
    }
}

/** Execution lanes (section 2.4). Each lane has exactly one quantum in flight. */
public enum class Lane(public val trackName: String) {
    Gpu("ml/gpu"),
    Npu("ml/npu"),
    CpuBig("ml/cpu-big"),
    CpuLittle("ml/cpu-little"),
    Decode("ml/decode"),
    Net("ml/net"),
}

/** Quantum kinds (section 1.4); used for tracing and cost-model keys. */
public enum class QuantumKind {
    Decode,
    Preprocess,
    Invoke,
    InvokeSegment,
    Post,
    Commit,
    Load,
    Io,
}

/** Stable slot id (`embedder.semantic`, `detector.object`, ...). */
@JvmInline public value class ModelId(public val value: String)

/** A bulk stream (one DAG node per stream: `embed.image`, `detect.face`, ...). */
@JvmInline public value class StreamId(public val value: String)

/** Coalescing key: `(contentFingerprint, node, modelVersion)` or a task-specific key. */
@JvmInline public value class ResultKey(public val value: String)

/** One candidate lane for a quantum with its predicted p95 duration there. */
public class LaneCost(public val lane: Lane, public val predictedNanos: Long)

/**
 * A bounded, non-interruptible step. [lanes] lists the acceptable lanes in preference order with
 * their predicted p95. [label] must be a static string (`class:node:model@b{batch}` is built by the
 * tracer, never from user data). [costKey] identifies the cost-model entry to update with the
 * measured duration (null = do not learn).
 */
public class QuantumSpec(
    public val kind: QuantumKind,
    public val lanes: List<LaneCost>,
    public val label: String,
    public val costKey: String? = null,
    public val model: ModelId? = null,
    public val batch: Int = 1,
    /** For C0 GPU frame-gap slotting: predicted GPU time (defaults to the GPU lane prediction). */
    public val gpuNanos: Long = lanes.firstOrNull { it.lane == Lane.Gpu }?.predictedNanos ?: 0L,
) {
    init {
        require(lanes.isNotEmpty()) { "quantum needs at least one lane" }
    }

    public fun predictedOn(lane: Lane): Long {
        for (i in lanes.indices) if (lanes[i].lane == lane) return lanes[i].predictedNanos
        return Long.MAX_VALUE
    }

    public fun allows(lane: Lane): Boolean {
        for (i in lanes.indices) if (lanes[i].lane == lane) return true
        return false
    }

    public companion object {
        public fun single(
            kind: QuantumKind,
            lane: Lane,
            predictedNanos: Long,
            label: String,
            costKey: String? = null,
            model: ModelId? = null,
            batch: Int = 1,
        ): QuantumSpec =
            QuantumSpec(kind, listOf(LaneCost(lane, predictedNanos)), label, costKey, model, batch)
    }
}

/**
 * Lane threads. Implementations create one dedicated thread per lane with the right nice value
 * (C0/CPU-big at THREAD_PRIORITY_FOREGROUND, bulk lanes at +10) so backend thread pools created on
 * that thread inherit it. Tests return a single virtual-time dispatcher for every lane.
 */
public fun interface LaneDispatchers {
    public fun dispatcherFor(lane: Lane): CoroutineDispatcher
}

/**
 * Perfetto hook (section 7). Async sections per lane track and counters. Labels are static strings.
 * The Android implementation uses androidx.tracing; the default is a no-op.
 */
public interface MlTracer {
    public fun beginQuantum(lane: Lane, cls: JobClass, label: String, cookie: Int)

    public fun endQuantum(lane: Lane, cls: JobClass, label: String, cookie: Int)

    public fun counter(name: String, value: Long)

    public object None : MlTracer {
        override fun beginQuantum(lane: Lane, cls: JobClass, label: String, cookie: Int): Unit =
            Unit

        override fun endQuantum(lane: Lane, cls: JobClass, label: String, cookie: Int): Unit = Unit

        override fun counter(name: String, value: Long): Unit = Unit
    }
}

internal const val MS: Long = 1_000_000L
internal const val SEC: Long = 1_000_000_000L
