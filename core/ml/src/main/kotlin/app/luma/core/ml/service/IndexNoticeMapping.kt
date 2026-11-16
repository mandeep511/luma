package app.luma.core.ml.service

import app.luma.core.ml.api.Coverage
import app.luma.core.ml.api.ModelPresence
import app.luma.core.ml.api.RuntimeState
import app.luma.core.ml.notice.IndexNotice
import app.luma.core.ml.notice.IndexNoticeInput
import app.luma.core.ml.notice.indexNotice
import app.luma.core.model.IndexProgress

/**
 * The one progress snapshot the app process publishes for its notifications.
 *
 * The background surfaces run where the runtime state lives but the catalog does not, so they
 * cannot count active-space vectors themselves. The app process owns that count (it is the same
 * [IndexProgress] Settings and Search render) and publishes it here while the UI is not visible —
 * exactly when a notification may be posted. Nothing is invented when it is absent: the copy then
 * omits numbers instead of falling back to the ledger's per-run counter.
 */
public object IndexProgressFeed {
    @Volatile
    public var current: IndexProgress? = null
        private set

    public fun publish(progress: IndexProgress) {
        current = progress
    }

    /** Drop the snapshot when the app is visible again; a stale number must never outlive it. */
    public fun clear() {
        current = null
    }
}

/**
 * One bridge from the two real snapshots (runtime state and Visual coverage) plus the app's
 * published [IndexProgress] to the pure copy table. The worker, the app-process keeper service and
 * Finish now all call this, so no surface can drift from another.
 *
 * [IndexProgressFeed] is empty in the `:ml` process (Finish now), so its notice says what is
 * happening without a number rather than printing the ledger's pass count.
 */
internal fun runtimeNotice(
    state: RuntimeState,
    coverage: Coverage,
    finishNow: Boolean = false,
    stopped: Boolean = false,
): IndexNotice {
    val progress = IndexProgressFeed.current
    return indexNotice(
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
            searchable = progress?.searchable,
            total = progress?.total ?: 0,
            processing = progress?.processing,
            rechecking = progress?.rechecking == true,
            finishNow = finishNow,
            stopped = stopped,
        )
    )
}
