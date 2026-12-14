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
    val pending: Int? = null,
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

/** What a surface can say about indexing right now, after the counts are facts. */
public enum class IndexPhase {
    /** Nothing to do. No notification. */
    Idle,
    /** Work is moving. */
    Running,
    /** Work will not move until [IndexProgress.pauseReason] clears. */
    Paused,
    /** Nothing left to schedule. No notification. */
    Complete,
}

/**
 * Why work is not moving. Each value is a condition the runtime really holds, so copy can name it
 * instead of repeating a fixed "continues while charging" promise. `Saver` is separate from
 * [Battery]: "waiting for 50 % battery" would be a false sentence while Battery Saver is the cause.
 */
public enum class IndexPauseReason {
    Charging,
    Thermal,
    InUse,
    Battery,
    Saver,
    Storage,
    Consent,
    Model,
}

/**
 * The one user-facing progress model, computed once and rendered by every surface (notification,
 * search footer, Settings, onboarding, folders, debug).
 *
 * Progress is **cumulative vectors, not work done in a run**: [searchable] is the number of assets
 * with a committed vector in the *active* space. A ledger re-seed cannot make it go backwards,
 * because the vectors are the durable artefact. [total] is the visible-photo count the grid itself
 * shows, so no two surfaces can print different totals.
 *
 * [processing] is live in-flight work when a surface can prove it; null means "not reported", never
 * zero. No surface may substitute the ledger's per-run counter for either number.
 */
public data class IndexProgress(
    val searchable: Int,
    val total: Int,
    val processing: Int? = null,
    val phase: IndexPhase = IndexPhase.Idle,
    val pauseReason: IndexPauseReason? = null,
    /**
     * The active-space count fell since the last observation while the visible-photo total did not.
     * That is a real event (space rollback/undo, a cleared vector store), so the drop is shown —
     * but named as a re-check instead of a silent backwards jump. A photo deletion changes [total]
     * too and is therefore not a re-check.
     */
    val rechecking: Boolean = false,
) {
    /** False until the catalog has reported a photo count: copy must then omit numbers. */
    val hasCounts: Boolean
        get() = total > 0

    /** The only honest fraction: vectors over visible photos. */
    val fraction: Float
        get() = if (total <= 0) 0f else (searchable.toFloat() / total).coerceIn(0f, 1f)

    val allSearchable: Boolean
        get() = total > 0 && searchable >= total

    public companion object {
        /** Nothing reported yet: no counts, no phase claim. */
        public val Unknown: IndexProgress = IndexProgress(0, 0)
    }
}

/**
 * The single mapping from runtime facts to [IndexProgress]. Both the UI (`MlIndexingStatusSource`)
 * and the notification resolve through this function, so their phase and reason cannot drift.
 *
 * A `Running` phase that the power policy cannot sustain is a pause, not a lie: before the first
 * index finishes, and under "Only while charging", an unplugged phone is waiting for a charger even
 * if the runtime reported a cold-start quantum.
 */
public fun indexProgress(
    searchable: Int,
    total: Int,
    processing: Int?,
    phase: IndexingPhase,
    waitingFor: WaitReason?,
    charging: Boolean?,
    onlyWhileCharging: Boolean,
    firstIndexDone: Boolean,
    consent: Boolean,
    modelPresent: Boolean?,
    rechecking: Boolean = false,
): IndexProgress {
    val t = total.coerceAtLeast(0)
    val s = if (t > 0) searchable.coerceIn(0, t) else searchable.coerceAtLeast(0)
    val (indexPhase, reason) =
        when {
            !consent -> IndexPhase.Paused to IndexPauseReason.Consent
            modelPresent == false || waitingFor == WaitReason.Model ->
                IndexPhase.Paused to IndexPauseReason.Model
            phase == IndexingPhase.Paused -> IndexPhase.Paused to null
            phase == IndexingPhase.Waiting -> IndexPhase.Paused to waitingFor.toPauseReason()
            phase == IndexingPhase.Complete -> IndexPhase.Complete to null
            phase == IndexingPhase.Idle -> IndexPhase.Idle to null
            !firstIndexDone && charging == false -> IndexPhase.Paused to IndexPauseReason.Charging
            onlyWhileCharging && charging == false -> IndexPhase.Paused to IndexPauseReason.Charging
            else -> IndexPhase.Running to null
        }
    return IndexProgress(s, t, processing, indexPhase, reason, rechecking)
}

public fun WaitReason?.toPauseReason(): IndexPauseReason? =
    when (this) {
        WaitReason.Charger -> IndexPauseReason.Charging
        WaitReason.BatteryLow -> IndexPauseReason.Battery
        WaitReason.PowerSaver -> IndexPauseReason.Saver
        WaitReason.Thermal -> IndexPauseReason.Thermal
        WaitReason.Storage -> IndexPauseReason.Storage
        WaitReason.DeviceInUse -> IndexPauseReason.InUse
        WaitReason.Consent -> IndexPauseReason.Consent
        WaitReason.Model -> IndexPauseReason.Model
        null -> null
    }

/**
 * Coarse indexing status for Settings, Coverage and the onboarding "AI awakening". Producers emit
 * only on coarse steps (each whole percent or phase change) and at most ~4 Hz.
 *
 * [searchable] and [total] are the same numbers as [progress]; [progress] is the model every
 * user-facing surface renders. [spaces] stays for the per-space Coverage sheet.
 */
public data class IndexingStatus(
    val phase: IndexingPhase,
    /** Photos with a committed result in the space being counted (visual search: vectors). */
    val searchable: Int,
    val total: Int,
    val spaces: List<SpaceCoverage>,
    val waitingFor: WaitReason?,
    /** Whole-percent progress from [searchable] over [total], 0..100. */
    val percent: Int,
    /** Rough remaining time in minutes, null when unknown. */
    val etaMinutes: Int?,
    /**
     * The one user-facing model. Producers pass it explicitly; the default keeps tests and fakes
     * honest by deriving it from the fields above (unknown charger state never claims a wait).
     */
    val progress: IndexProgress =
        indexProgress(
            searchable = searchable,
            total = total,
            processing = null,
            phase = phase,
            waitingFor = waitingFor,
            charging = null,
            onlyWhileCharging = false,
            firstIndexDone = true,
            consent = true,
            modelPresent = null,
        ),
) {
    public companion object {
        public val Idle: IndexingStatus =
            IndexingStatus(IndexingPhase.Idle, 0, 0, emptyList(), null, 0, null)
    }
}
