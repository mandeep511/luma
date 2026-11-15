package app.luma.core.ml.service

import app.luma.core.ml.api.Coverage
import app.luma.core.ml.api.ModelPresence
import app.luma.core.ml.api.RuntimeState
import app.luma.core.ml.notice.IndexNotice
import app.luma.core.ml.notice.IndexNoticeInput
import app.luma.core.ml.notice.indexNotice

/**
 * One bridge from the two real snapshots (runtime state and Visual coverage) to the pure copy
 * table. The worker, the app-process keeper service and Finish now all call this, so no surface can
 * drift from another.
 */
internal fun runtimeNotice(
    state: RuntimeState,
    coverage: Coverage,
    finishNow: Boolean = false,
    stopped: Boolean = false,
): IndexNotice =
    indexNotice(
        IndexNoticeInput(
            phase = if (state.connected) state.bulkPhase else null,
            waitingFor = state.waitingFor,
            charging = if (state.connected) state.charging else null,
            batteryPercent = if (state.connected) state.batteryPercent else null,
            firstIndexDone = state.firstIndexDone,
            onlyWhileCharging = state.onlyWhileCharging,
            batteryFloor = state.batteryThresholdPercent,
            understandingEnabled = state.understandingEnabled,
            modelPresent =
                when (coverage.model) {
                    ModelPresence.Missing -> false
                    ModelPresence.OnDisk -> true
                    ModelPresence.Unknown -> null
                },
            done = coverage.done,
            total = coverage.total,
            finishNow = finishNow,
            stopped = stopped,
        )
    )
