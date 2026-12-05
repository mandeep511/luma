package app.luma.core.ml.api

/**
 * Runtime controls that are not inference requests: governor signals from the UI process, privacy
 * tombstones, pause/resume, execution windows for WorkManager / the Finish-now service. Implemented
 * by the same objects as [Ml]. Used by :core:data (IndexingControl, visibility), :core:ml workers
 * and the app root (interaction signals); features never call it.
 */
public interface MlControl {
    /**
     * Feed-forward and feedback signals for the governor (section 4.1). Fire-and-forget, never
     * blocks; the client coalesces frame activity so this costs at most a few binder calls per
     * second while frames are produced.
     */
    public fun signal(signal: UiSignal)

    /** Bounded ID-only ledger page. Null means this runtime cannot reconcile membership. */
    public suspend fun assetIdsAfter(after: Long, limit: Int): List<AssetId>? = null

    /** Tombstones every vector and cancels queued work for [assets] (deleted, revoked). */
    public suspend fun forget(assets: List<AssetId>)

    /** Locked/excluded: hidden from every scan immediately; vectors kept for when they return. */
    public suspend fun setHidden(assets: List<AssetId>, hidden: Boolean)

    /** User pause from Settings or the notification. Interactive work is unaffected. */
    public suspend fun setBulkPaused(paused: Boolean)

    public suspend fun setIndexPolicy(policy: IndexPolicy)

    /**
     * The catalog's face tables are empty (a purge ran); the runtime forgets its durable face
     * results when its ledger still claims them, so a re-consent genuinely re-detects instead of
     * adopting stale `Done` rows. Idempotent; false when nothing needed forgetting or the runtime
     * could not be reached.
     */
    public suspend fun reconcileFaceEvidence(catalogFaceEvidenceEmpty: Boolean): Boolean = false

    /**
     * Opens an execution window in which C3/C4 may run while the app is not visible (WorkManager
     * worker or Finish-now foreground service, section 4.4). Returns a token for [closeBulkWindow].
     */
    public suspend fun openBulkWindow(context: BulkContext): Long

    public suspend fun closeBulkWindow(token: Long)
}

public enum class BulkContext {
    /** Quiet WorkManager IndexWorker (no notification). */
    Worker,
    /** Explicit "Finish now" mediaProcessing foreground service. */
    FinishNow,
    /** Expedited work for a fresh capture (a few assets). */
    Expedited,
}

/** User-set indexing policy (Settings > Photo understanding; spec D2, D5). */
public data class IndexPolicy(
    /** After the first full index, bulk may run on battery at or above this level. */
    val batteryThresholdPercent: Int = 50,
    /** "Only while charging" (also forced during the first full index). */
    val onlyWhileCharging: Boolean = false,
    /** "Anticipate actions" (D5): speculative C2 work and preloading. */
    val speculationEnabled: Boolean = true,
    /** Consent gates apply to durable work as well as new requests. */
    val understandingEnabled: Boolean = true,
    val facesEnabled: Boolean = true,
    /** "Keep going after you leave Gallery"; explicit Finish now remains an override. */
    val backgroundEnabled: Boolean = true,
)

/**
 * Signals only the UI process can see (section 4.1). Timestamps are `System.nanoTime()`
 * (CLOCK_MONOTONIC), which is consistent across the UI and `:ml` processes.
 */
public sealed interface UiSignal {
    /** Finger down anywhere (root pointer observer, no consumption): feed-forward Gesture. */
    public data class TouchDown(val atNanos: Long) : UiSignal

    public data class TouchUp(val atNanos: Long) : UiSignal

    /** A list/rail/pinch began moving (counts as Gesture until it rests, including fling). */
    public data class ScrollStarted(val atNanos: Long) : UiSignal

    public data class ScrollSettled(val atNanos: Long) : UiSignal

    /** Coalesced: the latest frame produced (sent at most every ~100 ms while animating). */
    public data class FrameActivity(val lastFrameNanos: Long) : UiSignal

    /** A frame missed its deadline; [startNanos]..[endNanos] is the frame's window. */
    public data class FrameOverrun(val startNanos: Long, val endNanos: Long) : UiSignal

    /** GPU frame-gap inputs for C0 GPU slotting (FrameMetrics GPU_DURATION, vsync period). */
    public data class FrameGpu(val vsyncPeriodNanos: Long, val lastGpuNanos: Long) : UiSignal

    public data class AppVisible(val visible: Boolean) : UiSignal

    public data class ScreenOn(val on: Boolean) : UiSignal

    /** Screen entered (route name, static string): feeds the residency Markov predictor. */
    public data class ScreenEntered(val screen: String) : UiSignal
}
