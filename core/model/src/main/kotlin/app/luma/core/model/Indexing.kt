package app.luma.core.model

/** Analysis spaces with separate readiness (Coverage opens one row per space). */
public enum class IndexSpace {
    /** Visual embeddings (semantic search). */
    Visual,
    /** OCR text. */
    Text,
    /** Face detection and grouping. */
    Faces,
    /** Object detection (things, point-to-find). */
    Objects,
    /** Provenance metadata pass. */
    Provenance,
    /** Garment observations (wardrobe scope only). */
    Garments,
}

public data class SpaceCoverage(
    val space: IndexSpace,
    val done: Int,
    val total: Int,
    /**
     * The space's model is verifiably absent (not downloaded/verified). `null` when the runtime has
     * not answered yet or cannot prove either way.
     */
    val modelMissing: Boolean? = null,
) {
    public val complete: Boolean
        get() = done >= total
}

public enum class IndexingPhase {
    /** Nothing to do. */
    Idle,
    /** Quiet background indexing (no notification). */
    Running,
    /** Waiting for a condition (see [IndexingStatus.waitingFor]). */
    Waiting,
    /** "Finish now" foreground service is running. */
    FinishingNow,
    /** Paused by the user. */
    Paused,
    /** All enabled spaces are complete. */
    Complete,
}

public enum class WaitReason {
    /** The first full index waits for a charger. */
    Charger,
    BatteryLow,
    PowerSaver,
    Thermal,
    /** Device in use (interactive work has priority). */
    DeviceInUse,
    /** Model pack missing or downloading. */
    Model,
    /** Face grouping or another space needs consent. */
    Consent,
    Storage,
}

/**
 * Coarse indexing status for Settings, Coverage and the onboarding "AI awakening". Producers emit
 * only on coarse steps (each whole percent or phase change) and at most ~4 Hz.
 */
public data class IndexingStatus(
    val phase: IndexingPhase,
    /** Overall items understood across enabled spaces. */
    val understood: Int,
    val total: Int,
    val spaces: List<SpaceCoverage>,
    val waitingFor: WaitReason?,
    /** Whole-percent overall progress, 0..100. */
    val percent: Int,
    /** Rough remaining time in minutes, null when unknown. */
    val etaMinutes: Int?,
) {
    public companion object {
        public val Idle: IndexingStatus =
            IndexingStatus(IndexingPhase.Idle, 0, 0, emptyList(), null, 0, null)
    }
}
