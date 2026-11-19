package app.luma.core.ml.notice

import app.luma.core.ml.api.BulkPhase
import app.luma.core.model.IndexPauseReason
import app.luma.core.model.IndexPhase
import app.luma.core.model.IndexProgress
import app.luma.core.model.IndexingPhase
import app.luma.core.model.WaitReason
import app.luma.core.model.indexProgress

/**
 * What the photo-understanding notification says, derived from the same [IndexProgress] the app's
 * own surfaces render plus the user's power policy. Pure JVM so the whole state table is
 * unit-tested without Android.
 *
 * The number is **cumulative vectors in the active space**, never work done in a run: a ledger
 * re-seed cannot make it go backwards. "First pass" is internal jargon and no longer appears.
 */
public enum class IndexNoticeKind {
    /** Consent is off. Nothing will run until it is turned back on. */
    Off,
    /** The search pack is absent; the runtime cannot embed anything. */
    ModelMissing,
    /** Disconnected or not seeded yet: no honest phase is known. */
    Preparing,
    /** Nothing is left to schedule. No notification is left behind. */
    Idle,
    /** Work is moving. */
    Running,
    /** Waiting for a charger (first index, or "Only while charging"). */
    WaitingCharger,
    /** Below the user's battery floor. */
    WaitingBattery,
    /** Battery Saver is on. */
    WaitingSaver,
    /** Thermal headroom is gone. */
    WaitingThermal,
    /** Free storage is low. */
    WaitingStorage,
    /** Gallery is being used. Surfaces suppress this rather than nag. */
    WaitingInUse,
    /** The user paused understanding. */
    Paused,
    /** Every photo that can be read is searchable; nothing more will happen. */
    Complete,
    /** "Finish now" hit its foreground-service time budget. */
    Stopped,
}

public enum class IndexNoticeTitle {
    PhotoUnderstanding,
    FinishingNow,
    WaitingCharger,
    WaitingBattery,
    CoolingDown,
    WaitingSaver,
    WaitingSpace,
    WaitingInUse,
    Paused,
    Stopped,
    Finished,
    Off,
    ModelMissing,
    Preparing,
}

/**
 * One body, with the arguments needed to format it. [args] are raw whole numbers (counts,
 * percentages); the Android layer formats them with the user's locale. Tests assert keys and
 * arguments instead of English strings, so copy edits stay in `res/values`.
 */
public enum class IndexNoticeBody {
    /** `searchable, total` */
    RunningChargingOnly,
    /** `searchable, total` */
    RunningIndexing,
    /** `searchable, total` — the active-space count fell and is being rebuilt. */
    Rechecking,
    /** `searchable, total, processing` */
    RunningChargingOnlyProcessing,
    /** `searchable, total, processing` */
    RunningProcessing,
    /** No trustworthy counts yet. */
    Working,
    /** `searchable, total` */
    WaitingCharger,
    WaitingChargerNoCount,
    /** `searchable, total, floor, percent` */
    WaitingBattery,
    /** `searchable, total, floor` */
    WaitingBatteryUnknown,
    /** `floor` */
    WaitingBatteryNoCount,
    /** `searchable, total` */
    WaitingSaver,
    WaitingSaverNoCount,
    /** `searchable, total` */
    WaitingThermal,
    WaitingThermalNoCount,
    /** `searchable, total` */
    WaitingStorage,
    WaitingStorageNoCount,
    /** `searchable, total` */
    WaitingInUse,
    WaitingInUseNoCount,
    /** `searchable, total` */
    Paused,
    PausedNoCount,
    /** `searchable, total` when known, otherwise no args. */
    Stopped,
    Complete,
    Idle,
    Off,
    ModelMissing,
    Preparing,
}

/** Lock-screen text. Never counts or names. */
public enum class IndexNoticePublic {
    InProgress,
    Waiting,
    Paused,
    Finished,
    Off,
}

/** Progress is present only when it is a real searchable-of-total fraction. */
public sealed interface IndexNoticeProgress {
    /** No bar at all (off, model missing, nothing to do). */
    public data object None : IndexNoticeProgress

    /** Running with no trustworthy denominator yet. */
    public data object Indeterminate : IndexNoticeProgress

    /** The real fraction: active-space vectors over visible photos. */
    public data class Determinate(val searchable: Int, val total: Int) : IndexNoticeProgress
}

public data class IndexNoticeText(val body: IndexNoticeBody, val args: List<Int> = emptyList())

public data class IndexNotice(
    val kind: IndexNoticeKind,
    val title: IndexNoticeTitle,
    val text: IndexNoticeText,
    val progress: IndexNoticeProgress,
    val public: IndexNoticePublic,
) {
    /**
     * False for states that must not post a new line: nothing to do, complete, off, or a pause the
     * user caused themselves (in use, or their own Pause). Services suppress or cancel instead of
     * nagging, and no surface may park a paused line in the shade that the next resume would have
     * to overwrite — the quiet contract is "removed on return, pause or completion".
     */
    val visible: Boolean
        get() =
            kind != IndexNoticeKind.Idle &&
                kind != IndexNoticeKind.Complete &&
                kind != IndexNoticeKind.Off &&
                kind != IndexNoticeKind.WaitingInUse &&
                kind != IndexNoticeKind.Paused

    public companion object {
        /** Initial notification before the runtime has reported anything. Never a promise. */
        public val Preparing: IndexNotice =
            IndexNotice(
                IndexNoticeKind.Preparing,
                IndexNoticeTitle.Preparing,
                IndexNoticeText(IndexNoticeBody.Preparing),
                IndexNoticeProgress.Indeterminate,
                IndexNoticePublic.InProgress,
            )
    }
}

/**
 * Everything the mapper needs. [phase] null means "not connected / not reported yet", which is
 * distinct from [BulkPhase.Idle]. [modelPresent] null means the runtime has not proven either way.
 *
 * [searchable] is the active-space vector count and [total] the visible-photo count; both come from
 * the same [IndexProgress] the UI renders. [searchable] null means no surface has reported yet, so
 * the body omits numbers rather than printing a per-run count. [processing] is live in-flight work,
 * null when the surface cannot prove it.
 */
public data class IndexNoticeInput(
    val phase: BulkPhase?,
    val waitingFor: WaitReason?,
    val charging: Boolean?,
    val batteryPercent: Int?,
    val firstIndexDone: Boolean,
    val onlyWhileCharging: Boolean,
    val batteryFloor: Int,
    val understandingEnabled: Boolean,
    val modelPresent: Boolean?,
    val searchable: Int?,
    val total: Int,
    val processing: Int? = null,
    /** The active-space count fell and is being rebuilt; the drop is named, not hidden. */
    val rechecking: Boolean = false,
    /** True only while the user-started "Finish now" service owns the notification. */
    val finishNow: Boolean = false,
    /** Finish now hit its foreground-service budget; it is not going to restart by itself. */
    val stopped: Boolean = false,
)

/**
 * The state table. Precedence matters: a real completion or a stop outranks a phase; consent and a
 * missing model are facts that outrank every phase; a user pause outranks a power wait because it
 * is the reason nothing will move.
 */
public fun indexNotice(input: IndexNoticeInput): IndexNotice {
    val progress =
        indexProgress(
            searchable = input.searchable ?: 0,
            total = input.total,
            processing = input.processing,
            phase = input.phase.toIndexingPhase() ?: IndexingPhase.Idle,
            waitingFor = input.waitingFor,
            charging = input.charging,
            onlyWhileCharging = input.onlyWhileCharging,
            firstIndexDone = input.firstIndexDone,
            consent = input.understandingEnabled,
            modelPresent = input.modelPresent,
            rechecking = input.rechecking,
        )
    val counts = input.searchable != null && progress.hasCounts
    val title =
        if (input.finishNow) IndexNoticeTitle.FinishingNow else IndexNoticeTitle.PhotoUnderstanding

    fun notice(
        kind: IndexNoticeKind,
        title: IndexNoticeTitle,
        body: IndexNoticeText,
        public: IndexNoticePublic,
    ): IndexNotice =
        IndexNotice(
            kind = kind,
            title = title,
            text = body,
            progress = progressOf(kind, counts, progress),
            public = public,
        )

    if (input.phase == null) {
        return notice(
            IndexNoticeKind.Preparing,
            IndexNoticeTitle.Preparing,
            IndexNoticeText(IndexNoticeBody.Preparing),
            IndexNoticePublic.InProgress,
        )
    }
    if (input.stopped) {
        return notice(
            IndexNoticeKind.Stopped,
            IndexNoticeTitle.Stopped,
            if (counts)
                IndexNoticeText(
                    IndexNoticeBody.Stopped,
                    listOf(progress.searchable, progress.total),
                )
            else IndexNoticeText(IndexNoticeBody.Stopped),
            IndexNoticePublic.Waiting,
        )
    }
    if (!input.understandingEnabled) {
        return notice(
            IndexNoticeKind.Off,
            IndexNoticeTitle.Off,
            IndexNoticeText(IndexNoticeBody.Off),
            IndexNoticePublic.Off,
        )
    }
    if (input.modelPresent == false) {
        return notice(
            IndexNoticeKind.ModelMissing,
            IndexNoticeTitle.ModelMissing,
            IndexNoticeText(IndexNoticeBody.ModelMissing),
            IndexNoticePublic.Waiting,
        )
    }

    return when (progress.phase) {
        IndexPhase.Complete ->
            notice(
                IndexNoticeKind.Complete,
                IndexNoticeTitle.Finished,
                IndexNoticeText(IndexNoticeBody.Complete),
                IndexNoticePublic.Finished,
            )
        IndexPhase.Idle ->
            notice(
                IndexNoticeKind.Idle,
                IndexNoticeTitle.Finished,
                IndexNoticeText(IndexNoticeBody.Idle),
                IndexNoticePublic.Finished,
            )
        IndexPhase.Running -> running(input, progress, counts, title, ::notice)
        IndexPhase.Paused -> paused(input, progress, counts, ::notice)
    }
}

private fun running(
    input: IndexNoticeInput,
    progress: IndexProgress,
    counts: Boolean,
    title: IndexNoticeTitle,
    notice: (IndexNoticeKind, IndexNoticeTitle, IndexNoticeText, IndexNoticePublic) -> IndexNotice,
): IndexNotice {
    val processing = input.processing?.takeIf { it > 0 }
    val args = listOfNotNull(progress.searchable, progress.total, processing)
    val body =
        when {
            !counts -> IndexNoticeText(IndexNoticeBody.Working)
            progress.rechecking ->
                IndexNoticeText(
                    IndexNoticeBody.Rechecking,
                    listOf(progress.searchable, progress.total),
                )
            processing != null && input.onlyWhileCharging ->
                IndexNoticeText(IndexNoticeBody.RunningChargingOnlyProcessing, args)
            processing != null -> IndexNoticeText(IndexNoticeBody.RunningProcessing, args)
            input.onlyWhileCharging -> IndexNoticeText(IndexNoticeBody.RunningChargingOnly, args)
            else -> IndexNoticeText(IndexNoticeBody.RunningIndexing, args)
        }
    return notice(IndexNoticeKind.Running, title, body, IndexNoticePublic.InProgress)
}

private fun paused(
    input: IndexNoticeInput,
    progress: IndexProgress,
    counts: Boolean,
    notice: (IndexNoticeKind, IndexNoticeTitle, IndexNoticeText, IndexNoticePublic) -> IndexNotice,
): IndexNotice {
    val countsArgs = listOf(progress.searchable, progress.total)
    fun of(
        kind: IndexNoticeKind,
        title: IndexNoticeTitle,
        withCounts: IndexNoticeBody,
        noCounts: IndexNoticeBody,
        public: IndexNoticePublic = IndexNoticePublic.Waiting,
    ): IndexNotice =
        notice(
            kind,
            title,
            if (counts) IndexNoticeText(withCounts, countsArgs) else IndexNoticeText(noCounts),
            public,
        )
    return when (progress.pauseReason) {
        IndexPauseReason.Charging ->
            of(
                IndexNoticeKind.WaitingCharger,
                IndexNoticeTitle.WaitingCharger,
                IndexNoticeBody.WaitingCharger,
                IndexNoticeBody.WaitingChargerNoCount,
            )
        IndexPauseReason.Thermal ->
            of(
                IndexNoticeKind.WaitingThermal,
                IndexNoticeTitle.CoolingDown,
                IndexNoticeBody.WaitingThermal,
                IndexNoticeBody.WaitingThermalNoCount,
            )
        IndexPauseReason.Saver ->
            of(
                IndexNoticeKind.WaitingSaver,
                IndexNoticeTitle.WaitingSaver,
                IndexNoticeBody.WaitingSaver,
                IndexNoticeBody.WaitingSaverNoCount,
            )
        IndexPauseReason.Storage ->
            of(
                IndexNoticeKind.WaitingStorage,
                IndexNoticeTitle.WaitingSpace,
                IndexNoticeBody.WaitingStorage,
                IndexNoticeBody.WaitingStorageNoCount,
            )
        IndexPauseReason.InUse ->
            of(
                IndexNoticeKind.WaitingInUse,
                IndexNoticeTitle.WaitingInUse,
                IndexNoticeBody.WaitingInUse,
                IndexNoticeBody.WaitingInUseNoCount,
            )
        IndexPauseReason.Battery -> {
            val floor = input.batteryFloor
            val body =
                when {
                    !counts -> IndexNoticeText(IndexNoticeBody.WaitingBatteryNoCount, listOf(floor))
                    input.batteryPercent == null ->
                        IndexNoticeText(
                            IndexNoticeBody.WaitingBatteryUnknown,
                            countsArgs + floor,
                        )
                    else ->
                        IndexNoticeText(
                            IndexNoticeBody.WaitingBattery,
                            countsArgs + listOf(floor, input.batteryPercent),
                        )
                }
            notice(
                IndexNoticeKind.WaitingBattery,
                IndexNoticeTitle.WaitingBattery,
                body,
                IndexNoticePublic.Waiting,
            )
        }
        // Consent and Model are decided before the phase, so a paused phase here is the user's own.
        IndexPauseReason.Consent,
        IndexPauseReason.Model,
        null ->
            of(
                IndexNoticeKind.Paused,
                IndexNoticeTitle.Paused,
                IndexNoticeBody.Paused,
                IndexNoticeBody.PausedNoCount,
                IndexNoticePublic.Paused,
            )
    }
}

private fun BulkPhase?.toIndexingPhase(): IndexingPhase? =
    when (this) {
        null -> null
        BulkPhase.Idle -> IndexingPhase.Idle
        BulkPhase.Running -> IndexingPhase.Running
        BulkPhase.Waiting -> IndexingPhase.Waiting
        BulkPhase.Paused -> IndexingPhase.Paused
        BulkPhase.Complete -> IndexingPhase.Complete
    }

private fun progressOf(
    kind: IndexNoticeKind,
    counts: Boolean,
    progress: IndexProgress,
): IndexNoticeProgress =
    when {
        !counts -> IndexNoticeProgress.Indeterminate
        kind == IndexNoticeKind.Off ||
            kind == IndexNoticeKind.ModelMissing ||
            kind == IndexNoticeKind.Complete ||
            kind == IndexNoticeKind.Idle -> IndexNoticeProgress.None
        // A disconnected runtime may still hold the last coverage value; a stale fraction would
        // look like live progress. Stay indeterminate until the next real snapshot arrives.
        kind == IndexNoticeKind.Preparing -> IndexNoticeProgress.Indeterminate
        else -> IndexNoticeProgress.Determinate(progress.searchable, progress.total)
    }
