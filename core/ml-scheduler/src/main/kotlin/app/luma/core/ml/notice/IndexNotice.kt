package app.luma.core.ml.notice

import app.luma.core.ml.api.BulkPhase
import app.luma.core.model.WaitReason

/**
 * What the photo-understanding notification says, derived only from the runtime snapshot and the
 * user's power policy. Pure JVM so the whole state table is unit-tested without Android.
 *
 * The notification is the one surface that runs while the user cannot see Settings. It therefore
 * never repeats a fixed "continues while charging" promise: every body names what the worker will
 * actually do next (first pass on a charger, only-while-charging, the battery floor, a thermal or
 * saver wait, a paused run, or completion).
 */
public enum class IndexNoticeKind {
    /** Consent is off. Nothing will run until it is turned back on. */
    Off,
    /** The search pack is absent; the runtime cannot embed anything. */
    ModelMissing,
    /** Disconnected or not seeded yet: no honest phase is known. */
    Preparing,
    /** Nothing is left to schedule. */
    Idle,
    /** The first full index is running on a charger. */
    RunningFirstPass,
    /** "Only while charging" is on and the phone is plugged in. */
    RunningChargingOnly,
    /** Battery work is allowed and the phone is currently charging. */
    RunningCharging,
    /** Battery work is allowed and the phone is on battery above the floor. */
    RunningOnBattery,
    /** Power policy is unknown; never claim which rule is in force. */
    RunningUnknown,
    /** First full index, unplugged; it runs only on a charger. */
    WaitingFirstPassCharger,
    /** "Only while charging" and unplugged. */
    WaitingChargerOnly,
    /** The runtime says charger, but neither the first pass nor the setting explains it. */
    WaitingCharger,
    /** Below the user's battery floor. */
    WaitingBattery,
    /** Thermal headroom is gone. */
    WaitingThermal,
    /** Battery saver is on. */
    WaitingPowerSaver,
    /** Free storage is low. */
    WaitingStorage,
    /** Gallery is being used, so bulk work waits for idle. */
    WaitingDeviceInUse,
    /** The user paused understanding. */
    Paused,
    /** Every photo has a committed result. */
    Complete,
    /** The runtime scheduled everything, but some photos had no result (skip or failure). */
    Resolved,
    /** "Finish now" hit its foreground-service time budget. */
    Stopped,
}

public enum class IndexNoticeTitle {
    Understanding,
    FinishingNow,
    WaitingCharger,
    WaitingBattery,
    CoolingDown,
    WaitingSaver,
    WaitingSpace,
    WaitingInUse,
    Paused,
    Stopped,
    Complete,
    UpToDate,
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
    RunningFirstPass,
    RunningChargingOnly,
    RunningCharging,
    RunningOnBattery,
    RunningUnknown,
    Working,
    WaitingFirstPassCharger,
    WaitingFirstPassChargerNoCount,
    WaitingChargerOnly,
    WaitingChargerOnlyNoCount,
    WaitingCharger,
    WaitingChargerNoCount,
    WaitingBattery,
    WaitingBatteryUnknown,
    WaitingBatteryNoCount,
    WaitingThermal,
    WaitingThermalNoCount,
    WaitingPowerSaver,
    WaitingPowerSaverNoCount,
    WaitingStorage,
    WaitingStorageNoCount,
    WaitingDeviceInUse,
    WaitingDeviceInUseNoCount,
    Paused,
    PausedNoCount,
    Complete,
    Resolved,
    Off,
    ModelMissing,
    Preparing,
    Idle,
    Stopped,
}

/** Lock-screen text. Never counts or names. */
public enum class IndexNoticePublic {
    InProgress,
    Waiting,
    Paused,
    Finished,
    Off,
}

/** Progress is present only when it is a real ledger fraction. */
public sealed interface IndexNoticeProgress {
    /** No bar at all (off, model missing, nothing to do). */
    public data object None : IndexNoticeProgress

    /** Running with no trustworthy denominator yet. */
    public data object Indeterminate : IndexNoticeProgress

    /** A real `done/total` from the Visual ledger. */
    public data class Determinate(val done: Int, val total: Int) : IndexNoticeProgress
}

public data class IndexNoticeText(val body: IndexNoticeBody, val args: List<Int> = emptyList())

public data class IndexNotice(
    val kind: IndexNoticeKind,
    val title: IndexNoticeTitle,
    val text: IndexNoticeText,
    val progress: IndexNoticeProgress,
    val public: IndexNoticePublic,
) {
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
 * [done]/[total] are the Visual ledger's committed counts.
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
    val done: Int,
    val total: Int,
    /** True only while the user-started "Finish now" service owns the notification. */
    val finishNow: Boolean = false,
    /** Finish now hit its foreground-service budget; it is not going to restart by itself. */
    val stopped: Boolean = false,
)

/**
 * The state table. Precedence matters: consent and a missing model are facts that outrank every
 * phase; a user pause outranks a power wait because it is the reason nothing will move; a real
 * completion is only claimed when the ledger proves it.
 */
public fun indexNotice(input: IndexNoticeInput): IndexNotice {
    val total = input.total.coerceAtLeast(0)
    val done = if (total > 0) input.done.coerceIn(0, total) else 0
    val countsKnown = total > 0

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
            progress = progressOf(kind, done, total),
            public = public,
        )

    fun waitingBody(kind: IndexNoticeKind): IndexNoticeText =
        when (kind) {
            IndexNoticeKind.WaitingFirstPassCharger ->
                if (countsKnown)
                    IndexNoticeText(
                        IndexNoticeBody.WaitingFirstPassCharger,
                        listOf(done, total),
                    )
                else IndexNoticeText(IndexNoticeBody.WaitingFirstPassChargerNoCount)
            IndexNoticeKind.WaitingChargerOnly ->
                if (countsKnown)
                    IndexNoticeText(IndexNoticeBody.WaitingChargerOnly, listOf(done, total))
                else IndexNoticeText(IndexNoticeBody.WaitingChargerOnlyNoCount)
            IndexNoticeKind.WaitingCharger ->
                if (countsKnown)
                    IndexNoticeText(IndexNoticeBody.WaitingCharger, listOf(done, total))
                else IndexNoticeText(IndexNoticeBody.WaitingChargerNoCount)
            IndexNoticeKind.WaitingBattery ->
                when {
                    !countsKnown ->
                        IndexNoticeText(
                            IndexNoticeBody.WaitingBatteryNoCount,
                            listOf(input.batteryFloor),
                        )
                    input.batteryPercent == null ->
                        IndexNoticeText(
                            IndexNoticeBody.WaitingBatteryUnknown,
                            listOf(done, total, input.batteryFloor),
                        )
                    else ->
                        IndexNoticeText(
                            IndexNoticeBody.WaitingBattery,
                            listOf(done, total, input.batteryFloor, input.batteryPercent),
                        )
                }
            IndexNoticeKind.WaitingThermal ->
                if (countsKnown)
                    IndexNoticeText(IndexNoticeBody.WaitingThermal, listOf(done, total))
                else IndexNoticeText(IndexNoticeBody.WaitingThermalNoCount)
            IndexNoticeKind.WaitingPowerSaver ->
                if (countsKnown)
                    IndexNoticeText(IndexNoticeBody.WaitingPowerSaver, listOf(done, total))
                else IndexNoticeText(IndexNoticeBody.WaitingPowerSaverNoCount)
            IndexNoticeKind.WaitingStorage ->
                if (countsKnown)
                    IndexNoticeText(IndexNoticeBody.WaitingStorage, listOf(done, total))
                else IndexNoticeText(IndexNoticeBody.WaitingStorageNoCount)
            IndexNoticeKind.WaitingDeviceInUse ->
                if (countsKnown)
                    IndexNoticeText(IndexNoticeBody.WaitingDeviceInUse, listOf(done, total))
                else IndexNoticeText(IndexNoticeBody.WaitingDeviceInUseNoCount)
            else -> IndexNoticeText(IndexNoticeBody.Preparing)
        }

    fun waiting(kind: IndexNoticeKind): IndexNotice =
        notice(
            kind,
            when (kind) {
                IndexNoticeKind.WaitingBattery -> IndexNoticeTitle.WaitingBattery
                IndexNoticeKind.WaitingThermal -> IndexNoticeTitle.CoolingDown
                IndexNoticeKind.WaitingPowerSaver -> IndexNoticeTitle.WaitingSaver
                IndexNoticeKind.WaitingStorage -> IndexNoticeTitle.WaitingSpace
                IndexNoticeKind.WaitingDeviceInUse -> IndexNoticeTitle.WaitingInUse
                else -> IndexNoticeTitle.WaitingCharger
            },
            waitingBody(kind),
            IndexNoticePublic.Waiting,
        )

    if (input.stopped) {
        return notice(
            IndexNoticeKind.Stopped,
            IndexNoticeTitle.Stopped,
            IndexNoticeText(
                IndexNoticeBody.Stopped,
                if (countsKnown) listOf(done, total) else emptyList(),
            ),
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
    val phase =
        input.phase
            ?: return notice(
                IndexNoticeKind.Preparing,
                IndexNoticeTitle.Preparing,
                IndexNoticeText(IndexNoticeBody.Preparing),
                IndexNoticePublic.InProgress,
            )

    when (phase) {
        BulkPhase.Paused ->
            return notice(
                IndexNoticeKind.Paused,
                IndexNoticeTitle.Paused,
                if (countsKnown) IndexNoticeText(IndexNoticeBody.Paused, listOf(done, total))
                else IndexNoticeText(IndexNoticeBody.PausedNoCount),
                IndexNoticePublic.Paused,
            )
        BulkPhase.Complete -> {
            // The phase alone is not proof: the ledger must show every photo has a real result.
            // A resolved-but-partial index (skips, failures) says so instead of claiming success.
            if (countsKnown && done < total)
                return notice(
                    IndexNoticeKind.Resolved,
                    IndexNoticeTitle.UpToDate,
                    IndexNoticeText(IndexNoticeBody.Resolved, listOf(done, total)),
                    IndexNoticePublic.Finished,
                )
            return notice(
                IndexNoticeKind.Complete,
                IndexNoticeTitle.Complete,
                if (countsKnown) IndexNoticeText(IndexNoticeBody.Complete, listOf(total))
                else IndexNoticeText(IndexNoticeBody.Idle),
                IndexNoticePublic.Finished,
            )
        }
        BulkPhase.Idle ->
            return notice(
                IndexNoticeKind.Idle,
                IndexNoticeTitle.UpToDate,
                IndexNoticeText(IndexNoticeBody.Idle),
                IndexNoticePublic.Finished,
            )
        BulkPhase.Waiting -> {
            val reason = input.waitingFor
            val kind =
                when (reason) {
                    WaitReason.Charger ->
                        when {
                            !input.firstIndexDone -> IndexNoticeKind.WaitingFirstPassCharger
                            input.onlyWhileCharging -> IndexNoticeKind.WaitingChargerOnly
                            else -> IndexNoticeKind.WaitingCharger
                        }
                    WaitReason.BatteryLow -> IndexNoticeKind.WaitingBattery
                    WaitReason.PowerSaver -> IndexNoticeKind.WaitingPowerSaver
                    WaitReason.Thermal -> IndexNoticeKind.WaitingThermal
                    WaitReason.Storage -> IndexNoticeKind.WaitingStorage
                    WaitReason.DeviceInUse -> IndexNoticeKind.WaitingDeviceInUse
                    WaitReason.Model ->
                        return notice(
                            IndexNoticeKind.ModelMissing,
                            IndexNoticeTitle.ModelMissing,
                            IndexNoticeText(IndexNoticeBody.ModelMissing),
                            IndexNoticePublic.Waiting,
                        )
                    WaitReason.Consent ->
                        return notice(
                            IndexNoticeKind.Off,
                            IndexNoticeTitle.Off,
                            IndexNoticeText(IndexNoticeBody.Off),
                            IndexNoticePublic.Off,
                        )
                    null ->
                        return notice(
                            IndexNoticeKind.Preparing,
                            IndexNoticeTitle.Preparing,
                            IndexNoticeText(IndexNoticeBody.Preparing),
                            IndexNoticePublic.InProgress,
                        )
                }
            return waiting(kind)
        }
        BulkPhase.Running -> return running(input, done, total, countsKnown, ::notice)
    }
}

private fun running(
    input: IndexNoticeInput,
    done: Int,
    total: Int,
    countsKnown: Boolean,
    notice: (IndexNoticeKind, IndexNoticeTitle, IndexNoticeText, IndexNoticePublic) -> IndexNotice,
): IndexNotice {
    fun body(key: IndexNoticeBody, vararg args: Int): IndexNoticeText =
        IndexNoticeText(key, if (countsKnown) args.toList() else emptyList())
    val title =
        if (input.finishNow) IndexNoticeTitle.FinishingNow else IndexNoticeTitle.Understanding

    if (!input.firstIndexDone) {
        // The first full pass is charging-only. A Running phase with no charger is a cold-start
        // race; never promise work that the governor will stop at the next quantum.
        return if (input.charging == false)
            notice(
                IndexNoticeKind.WaitingFirstPassCharger,
                IndexNoticeTitle.WaitingCharger,
                if (countsKnown)
                    IndexNoticeText(IndexNoticeBody.WaitingFirstPassCharger, listOf(done, total))
                else IndexNoticeText(IndexNoticeBody.WaitingFirstPassChargerNoCount),
                IndexNoticePublic.Waiting,
            )
        else
            notice(
                IndexNoticeKind.RunningFirstPass,
                title,
                if (countsKnown) body(IndexNoticeBody.RunningFirstPass, done, total)
                else IndexNoticeText(IndexNoticeBody.Working),
                IndexNoticePublic.InProgress,
            )
    }
    if (input.onlyWhileCharging) {
        return if (input.charging == false)
            notice(
                IndexNoticeKind.WaitingChargerOnly,
                IndexNoticeTitle.WaitingCharger,
                if (countsKnown)
                    IndexNoticeText(IndexNoticeBody.WaitingChargerOnly, listOf(done, total))
                else IndexNoticeText(IndexNoticeBody.WaitingChargerOnlyNoCount),
                IndexNoticePublic.Waiting,
            )
        else
            notice(
                IndexNoticeKind.RunningChargingOnly,
                title,
                if (countsKnown) body(IndexNoticeBody.RunningChargingOnly, done, total)
                else IndexNoticeText(IndexNoticeBody.Working),
                IndexNoticePublic.InProgress,
            )
    }
    return when {
        input.charging == null ->
            notice(
                IndexNoticeKind.RunningUnknown,
                title,
                if (countsKnown) body(IndexNoticeBody.RunningUnknown, done, total)
                else IndexNoticeText(IndexNoticeBody.Working),
                IndexNoticePublic.InProgress,
            )
        input.charging ->
            notice(
                IndexNoticeKind.RunningCharging,
                title,
                if (countsKnown)
                    body(IndexNoticeBody.RunningCharging, done, total, input.batteryFloor)
                else IndexNoticeText(IndexNoticeBody.Working),
                IndexNoticePublic.InProgress,
            )
        input.batteryPercent != null && input.batteryPercent < input.batteryFloor ->
            notice(
                IndexNoticeKind.WaitingBattery,
                IndexNoticeTitle.WaitingBattery,
                if (countsKnown)
                    IndexNoticeText(
                        IndexNoticeBody.WaitingBattery,
                        listOf(done, total, input.batteryFloor, input.batteryPercent),
                    )
                else
                    IndexNoticeText(
                        IndexNoticeBody.WaitingBatteryNoCount,
                        listOf(input.batteryFloor),
                    ),
                IndexNoticePublic.Waiting,
            )
        else ->
            notice(
                IndexNoticeKind.RunningOnBattery,
                title,
                if (countsKnown)
                    body(IndexNoticeBody.RunningOnBattery, done, total, input.batteryFloor)
                else IndexNoticeText(IndexNoticeBody.Working),
                IndexNoticePublic.InProgress,
            )
    }
}

private fun progressOf(
    kind: IndexNoticeKind,
    done: Int,
    total: Int,
): IndexNoticeProgress =
    when {
        kind == IndexNoticeKind.Off || kind == IndexNoticeKind.ModelMissing ->
            IndexNoticeProgress.None
        // A disconnected runtime may still hold the last coverage value; a stale fraction would
        // look like live progress. Stay indeterminate until the next real snapshot arrives.
        kind == IndexNoticeKind.Preparing -> IndexNoticeProgress.Indeterminate
        total > 0 -> IndexNoticeProgress.Determinate(done, total)
        kind == IndexNoticeKind.Complete ||
            kind == IndexNoticeKind.Idle ||
            kind == IndexNoticeKind.Stopped -> IndexNoticeProgress.None
        else -> IndexNoticeProgress.Indeterminate
    }
