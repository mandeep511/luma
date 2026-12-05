package app.luma.core.ml.work

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.BulkPhase
import app.luma.core.ml.api.IndexPolicy
import app.luma.core.ml.api.UiSignal
import app.luma.core.ml.client.AssetRefResolver
import app.luma.core.ml.client.MlClient
import app.luma.core.ml.models.DownloadResult
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPack
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.notice.IndexNotice
import app.luma.core.ml.service.IndexingForegroundService
import app.luma.core.ml.service.MlNotifications
import app.luma.core.ml.service.runtimeNotice
import app.luma.core.model.IndexSpace
import app.luma.core.model.WaitReason
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Quiet background indexing (D2, amended 11 November 2026): WorkManager in allowed windows. While
 * the user is in Gallery the app's own surfaces carry progress; as soon as the app is not visible
 * the worker posts a quiet, determinate progress notification so analysis never looks stalled.
 * - First full index: only while charging.
 * - Afterwards (unless "Only while charging"): also on battery with battery-not-low and device
 *   idle; the runtime enforces the user's percentage threshold, saver and thermal itself. The
 *   worker only *hosts* the Conductor's bulk window (section 4.4); there is no second scheduler.
 */
object IndexScheduler {
    fun schedule(context: Context, firstIndexDone: Boolean, policy: IndexPolicy) {
        if (!policy.backgroundEnabled && !IndexResultAccess.visible) {
            stop(context)
            IndexingForegroundService.stop(context)
            return
        }
        val wm = WorkManager.getInstance(context)
        // One unique name per kind (IndexWindowKind). KEEP is what makes a repeated trigger — app
        // start, a policy change, the gateway's own collector — idempotent: a pending or running
        // window, including a successor this code appended, is left alone.
        wm.enqueueUniqueWork(
            IndexWindowKind.Charging.uniqueName,
            ExistingWorkPolicy.KEEP,
            windowRequest(IndexWindowKind.Charging),
        )
        if (firstIndexDone && !policy.onlyWhileCharging) {
            wm.enqueueUniqueWork(
                IndexWindowKind.Battery.uniqueName,
                ExistingWorkPolicy.KEEP,
                windowRequest(IndexWindowKind.Battery),
            )
        } else {
            wm.cancelUniqueWork(IndexWindowKind.Battery.uniqueName)
        }
        IndexWatchdog.schedule(context, firstIndexDone && !policy.onlyWhileCharging)
    }

    /**
     * Consent off (or the user turning understanding off): cancel every window chain and the
     * watchdog. A delayed successor would otherwise still wake `:ml`, open a window and close it as
     * `Stopped` — harmless but noisy, and the watchdog must never re-arm work the user switched
     * off.
     */
    fun stop(context: Context) {
        val wm = WorkManager.getInstance(context)
        IndexWindowKind.entries.forEach { wm.cancelUniqueWork(it.uniqueName) }
        IndexWatchdog.cancel(context)
    }

    /**
     * A fresh capture while the app is closing (section 10.7): expedited on API 31+ only, because
     * expedited work on older releases runs as a foreground service with a notification (D2).
     */
    fun indexFreshCapture(context: Context) {
        val b =
            OneTimeWorkRequestBuilder<IndexWorker>()
                .setInputData(
                    workDataOf(
                        KEY_EXPEDITED to true,
                        KEY_WINDOW to IndexWindowKind.Fresh.key,
                    )
                )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            b.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        WorkManager.getInstance(context)
            .enqueueUniqueWork(
                IndexWindowKind.Fresh.uniqueName,
                ExistingWorkPolicy.REPLACE,
                b.build(),
            )
    }

    /**
     * The next window for one that just closed for a gate or a window limit: a *fresh* request on
     * the plan's target chain, appended as its successor. A fresh request starts at run attempt 0,
     * so a thermal pause can never inherit (and multiply) WorkManager's linear retry backoff; and
     * `APPEND` means cancelling a window cancels everything it would have scheduled after it.
     *
     * The commit is **awaited and then read back**, because a successor that is only logged is not
     * a successor. `enqueueUniqueWork` returns an [Operation] that acknowledges the WorkManager
     * database commit, not the call; the previous version dropped that handle, so the close line
     * could claim a successor while the row never existed (and, for `Fresh`, the call was skipped
     * entirely). [Successor] is the row this exact request created, so the worker can refuse to
     * report success when the chain it claimed does not exist.
     */
    internal fun follow(context: Context, plan: WindowPlan.Follow): Successor {
        val request =
            windowRequest(
                window = plan.target,
                delayMillis = plan.delayMillis,
                gateStreak = plan.streak,
            )
        val wm = WorkManager.getInstance(context)
        val operation =
            wm.enqueueUniqueWork(
                plan.target.uniqueName,
                ExistingWorkPolicy.APPEND,
                request,
            )
        if (!await(operation)) return Successor(request.id, plan.target, state = null)
        // APPEND puts the new work BLOCKED behind the running window, or ENQUEUED when the chain
        // had already ended; a CANCELLED/FAILED leaf silently cancels or fails it. Reading the row
        // back is what tells those apart, and it is one indexed query.
        val state = runCatching {
            wm.getWorkInfoById(request.id).get(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }
            .getOrNull()
            ?.state
        return Successor(request.id, plan.target, state)
    }

    /**
     * Commit a closed window's plan. This is the whole close, in one place, so the worker's
     * `Result` and the WorkManager row cannot disagree: [CloseOutcome.Followed] carries the row the
     * commit actually created, and [Successor.committed] is false when the chain refused it.
     */
    internal fun close(context: Context, plan: WindowPlan): CloseOutcome =
        when (plan) {
            WindowPlan.Finish -> CloseOutcome.Finish
            WindowPlan.Retry -> CloseOutcome.Retry
            is WindowPlan.Follow -> CloseOutcome.Followed(follow(context, plan), plan)
        }

    /**
     * Arm the drain the way [schedule] does, with no delay: the watchdog's only action. Charging is
     * always armed; the battery chain only when the policy allows it, so the watchdog never invents
     * a window the user's settings exclude. `KEEP` plus the caller's pre-check means two triggers
     * can never produce two windows.
     */
    internal fun armDrain(
        context: Context,
        firstIndexDone: Boolean,
        onlyWhileCharging: Boolean,
    ): List<Pair<String, WorkInfo.State?>> {
        val wm = WorkManager.getInstance(context)
        val kinds = buildList {
            add(IndexWindowKind.Charging)
            if (firstIndexDone && !onlyWhileCharging) add(IndexWindowKind.Battery)
        }
        return kinds.map { kind ->
            val request = windowRequest(kind)
            val operation = wm.enqueueUniqueWork(kind.uniqueName, ExistingWorkPolicy.KEEP, request)
            await(operation)
            val state = runCatching {
                wm.getWorkInfoById(request.id).get(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }
                .getOrNull()
                ?.state
            kind.uniqueName to state
        }
    }

    /** One builder for both the first window and its successors, so constraints cannot drift. */
    private fun windowRequest(
        window: IndexWindowKind,
        delayMillis: Long = 0L,
        gateStreak: Int = 0,
    ): OneTimeWorkRequest {
        val constraints =
            when (window) {
                // NOTE: expedited work is NOT allowed here. WorkManager rejects any constraint
                // other than network/storage on an expedited request ("Expedited jobs only support
                // network and storage constraints"), and this window must require charging. The
                // worker still tries setForeground() and falls back to the quiet notification when
                // the platform refuses; keeping `:ml` unfrozen needs the app-started foreground
                // service, not this flag.
                IndexWindowKind.Charging ->
                    Constraints.Builder()
                        .setRequiresCharging(true)
                        .setRequiresStorageNotLow(true)
                        .build()
                IndexWindowKind.Battery ->
                    Constraints.Builder()
                        .setRequiresBatteryNotLow(true)
                        .setRequiresStorageNotLow(true)
                        .setRequiresDeviceIdle(true)
                        .build()
                IndexWindowKind.Fresh ->
                    Constraints.Builder().setRequiresStorageNotLow(true).build()
            }
        val builder =
            OneTimeWorkRequestBuilder<IndexWorker>()
                .setConstraints(constraints)
                .setInputData(workDataOf(KEY_WINDOW to window.key, KEY_GATE_STREAK to gateStreak))
        // Genuine failures only (a dead `:ml` binder). Gate pauses never reach this path: they
        // close with success and append a fresh request instead.
        //
        // WorkManager rejects a custom backoff on a device-idle job ("Cannot set backoff criteria
        // on an idle mode job"), and that check runs in the builder. The battery window has
        // required
        // device idle since it was introduced, so building it with backoff criteria threw
        // IllegalArgumentException *before* any enqueue — the battery chain was never created, and
        // the throw escaped schedule() inside the gateway's policy collector. The battery chain
        // keeps WorkManager's default backoff; it only ever reaches it on a dead binder.
        if (window != IndexWindowKind.Battery) {
            builder.setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
        }
        if (delayMillis > 0) builder.setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
        return builder.build()
    }

    /** The WorkManager commit acknowledged, not merely the enqueue call returning. */
    private fun await(operation: Operation): Boolean = runCatching {
        operation.result.get(COMMIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    }
        .isSuccess

    internal const val KEY_EXPEDITED = "expedited"

    /** Which [IndexWindowKind] this work is, so a close can append to its own unique name. */
    internal const val KEY_WINDOW = "window"

    /** Consecutive gate closes in this chain; bounds the successor delay to 2-5 minutes. */
    internal const val KEY_GATE_STREAK = "gate_streak"

    /** Notification deep link into Settings → AI & search's live readiness/progress header. */
    const val EXTRA_DESTINATION = "luma.destination"
    const val DESTINATION_INDEXING = "indexing"

    private const val COMMIT_TIMEOUT_SECONDS = 10L
    private const val READ_TIMEOUT_SECONDS = 5L
}

/**
 * The successor row a close actually created. [state] is null when the commit itself failed; any
 * value other than ENQUEUED/BLOCKED/RUNNING means WorkManager accepted the request but the chain it
 * was appended to was cancelled or failed, so nothing will run.
 */
internal data class Successor(
    val id: UUID,
    val window: IndexWindowKind,
    val state: WorkInfo.State?,
) {
    val committed: Boolean
        get() =
            state == WorkInfo.State.ENQUEUED ||
                state == WorkInfo.State.BLOCKED ||
                state == WorkInfo.State.RUNNING
}

/** What a closed window asks the worker to return, and what it actually scheduled. */
internal sealed interface CloseOutcome {
    /** Drained or stopped: no successor. */
    data object Finish : CloseOutcome

    /** A genuine failure: WorkManager's own backoff on *this* work. */
    data object Retry : CloseOutcome

    /** A successor was attempted; [successor] is the row it created (or failed to). */
    data class Followed(val successor: Successor, val plan: WindowPlan.Follow) : CloseOutcome
}

/**
 * Opens a bulk window on the `:ml` runtime and waits until [BulkWindowWatch] has an answer:
 *
 * - **Complete**: the durable pending count is zero across three samples at least 5 s apart (with
 *   the enabled space still reporting a total). `Result.success()` — the only path that claims the
 *   drain is finished, and the only one that releases the app-process foreground service.
 * - **Gate** (thermal, charger, battery floor, saver, storage, a missing pack): `Result.success()`
 *   and a fresh successor request on the same unique work after 2-5 minutes. A pause for heat is
 *   not a failed attempt, so it must not inherit WorkManager's linear backoff.
 * - **Continue** (the ~9 min limit with work left): a fresh successor at once.
 * - **Stopped** (consent off, user pause, space undo): `Result.success()` and no successor.
 * - **Unreachable** (dead `:ml` binder) or an open that threw: `Result.retry()`, the one place
 *   where WorkManager's backoff is the right answer.
 *
 * Stopping (onStopped) cancels the coroutine, which closes the window; leases in the ledger make
 * any interrupted batch resumable. `APPEND` successors mean a cancelled window cancels its
 * successors too.
 *
 * While the window is open, a monitor posts the `understanding` progress notification only when
 * Gallery is not visible. It is a normal ongoing notification, not a foreground service: background
 * workers cannot promote themselves to an FGS on Android 12+ without expedited quota, and the work
 * itself already runs under WorkManager. In-app surfaces own progress while the app is open.
 */
class IndexWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val window = IndexWindowKind.of(inputData.getString(IndexScheduler.KEY_WINDOW))
        val client = MlClient(applicationContext, AssetRefResolver.None)
        client.connect()
        val ctx =
            if (inputData.getBoolean(IndexScheduler.KEY_EXPEDITED, false)) BulkContext.Expedited
            else BulkContext.Worker
        val token =
            try {
                client.openBulkWindow(ctx)
            } catch (t: Throwable) {
                // A window that cannot even open is a genuine failure: keep WorkManager's backoff
                // instead of appending a successor that would fail the same way in two minutes.
                if (t is CancellationException) throw t
                Log.w(
                    "LumaIndex",
                    "bulk window open failed window=${window.key}: " +
                        "${t.javaClass.simpleName}: ${t.message}",
                )
                client.disconnect()
                return Result.retry()
            }
        if (token < 0) {
            // `:ml` never accepted the window. Nothing was observed, so nothing may be claimed:
            // retry with WorkManager's backoff rather than reading the stale local snapshot.
            Log.w("LumaIndex", "bulk window not opened window=${window.key}: :ml unreachable")
            client.disconnect()
            return Result.retry()
        }
        val startedAt = SystemClock.elapsedRealtime()
        val resultWindow = IndexResultAccess.openIndexResultWindow()
        try {
            return coroutineScope {
                val progress = launch { postProgressWhileAway(client) }
                try {
                    val watch = BulkWindowWatch()
                    var end: WindowEnd? = null
                    withTimeoutOrNull(MAX_RUN_MS) {
                        while (end == null) {
                            end =
                                watch.observe(
                                    SystemClock.elapsedRealtime() - startedAt,
                                    client.state.value,
                                )
                            if (end == null) delay(SAMPLE_MILLIS)
                        }
                    }
                    // The ~9 min window ended with work left: come straight back, unless the phone
                    // was in the user's hands for all of it.
                    val last = client.state.value
                    val decided =
                        end
                            ?: WindowEnd.Continue(
                                last.bulkRemaining,
                                if (last.waitingFor == WaitReason.DeviceInUse) {
                                    GATE_FIRST_DELAY_MILLIS
                                } else {
                                    0L
                                },
                            )
                    val plan =
                        planWindow(
                            decided,
                            window,
                            inputData.getInt(IndexScheduler.KEY_GATE_STREAK, 0),
                        )
                    Log.i(
                        "LumaIndex",
                        decided.describe(
                            window,
                            plan,
                            SystemClock.elapsedRealtime() - startedAt,
                        ),
                    )
                    when (val outcome = IndexScheduler.close(applicationContext, plan)) {
                        CloseOutcome.Finish -> {
                            // Only a durable completion releases the keeper; a stop (pause,
                            // consent off) leaves it to the app that owns the user's gesture.
                            if (decided is WindowEnd.Complete) {
                                IndexingForegroundService.stop(applicationContext)
                            }
                            Result.success()
                        }
                        CloseOutcome.Retry -> Result.retry()
                        is CloseOutcome.Followed -> {
                            val successor = outcome.successor
                            val follow = outcome.plan
                            if (successor.committed) {
                                // The row exists, so the log and the database agree. This is the
                                // line that was missing on 16 November: the close line promised a
                                // successor and nothing named the row that would carry it.
                                Log.i(
                                    "LumaIndex",
                                    "bulk window successor window=${window.key} " +
                                        "name=${successor.window.uniqueName} id=${successor.id} " +
                                        "state=${successor.state} delayMs=${follow.delayMillis} " +
                                        "streak=${follow.streak}",
                                )
                                Result.success()
                            } else {
                                // The chain did not take the successor (commit failed, or the leaf
                                // was cancelled/failed). Succeeding here would end the drain with
                                // work queued — the exact failure this class exists to prevent — so
                                // keep *this* work ENQUEUED instead and let WorkManager retry it.
                                Log.e(
                                    "LumaIndex",
                                    "bulk window successor NOT committed window=${window.key} " +
                                        "name=${successor.window.uniqueName} " +
                                        "id=${successor.id} state=${successor.state} " +
                                        "delayMs=${follow.delayMillis} -> retry",
                                )
                                Result.retry()
                            }
                        }
                    }
                } finally {
                    progress.cancelAndJoin()
                }
            }
        } finally {
            resultWindow.close()
            // Leaving the drain must close the window even when WorkManager cancelled us
            // (constraints lost, unique work replaced); a stranded open window would keep letting
            // bulk run outside its policy.
            withContext(NonCancellable) { runCatching { client.closeBulkWindow(token) } }
            // Leave the last notice visible (and self-expiring) rather than deleting the honest
            // state the user is reading. The monitor removes it as soon as Gallery is visible;
            // the service removes its own copy on resume.
            client.disconnect()
        }
    }

    /**
     * The runtime state changes at most a few times per second; sample it at 1 Hz to keep the
     * notification honest and cheap. The first sample after the app leaves the foreground posts
     * immediately (even while a model is loading), then only when the visible notice changes.
     *
     * Every phase is shown, not just Running: "waiting for a charger", the battery floor, thermal,
     * saver and pause are the whole point of an away-from-app surface. The mapping is pure and
     * shared with Finish now, so both can never disagree.
     */
    private suspend fun postProgressWhileAway(client: MlClient) {
        val lifecycle = ProcessLifecycleOwner.get().lifecycle
        val power = applicationContext.getSystemService(PowerManager::class.java)
        var lastAway: Boolean? = null
        var lastScreen: Boolean? = null
        var shown = false
        var lastPost = 0L
        var lastNotice: IndexNotice? = null
        while (currentCoroutineContext().isActive) {
            val state = client.state.value
            val coverage = client.coverage(IndexSpace.Visual).value
            val away = !lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
            val screenOn = power?.isInteractive ?: true
            // The scheduler needs both signals to leave Still; otherwise its 30 ms cap vetoes
            // every bulk quantum and analysis looks stalled while the notification says "Running".
            if (away != lastAway) {
                client.signal(UiSignal.AppVisible(!away))
                lastAway = away
            }
            if (screenOn != lastScreen) {
                client.signal(UiSignal.ScreenOn(screenOn))
                lastScreen = screenOn
            }
            val notice = runtimeNotice(state, coverage)
            // While the app-process foreground service is alive it owns this ID and updates it
            // more often; two writers would only race. When no service is alive (process restart,
            // reboot), the worker is the only surface and must post.
            if (IndexingForegroundService.active) {
                shown = false
                lastNotice = null
            }
            val shouldShow =
                away &&
                    !state.finishingNow &&
                    // One policy owner: IndexNotice.visible names every state that must not post
                    // a new line — off, idle, complete, in-use, and the user's own pause (the
                    // quiet contract removes on pause, it never parks a stale line).
                    notice.visible &&
                    !IndexingForegroundService.active
            if (shouldShow) {
                val now = SystemClock.elapsedRealtime()
                if (!shown || (notice != lastNotice && now - lastPost >= 900)) {
                    val notification = MlNotifications.notice(applicationContext, notice)
                    // Promote the same notification to a foreground service while hidden. Without
                    // it the platform freezes `:ml` and the invoke never returns; if the work was
                    // not admitted as expedited this throws and we fall back to a plain post.
                    runCatching {
                        setForeground(
                            ForegroundInfo(
                                MlNotifications.BACKGROUND_ID,
                                notification,
                                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                            )
                        )
                    }
                        .onFailure {
                            Log.w("LumaIndex", "worker foreground promotion refused window=$id", it)
                        }
                    MlNotifications.post(
                        applicationContext,
                        MlNotifications.BACKGROUND_ID,
                        notification,
                    )
                    shown = true
                    lastPost = now
                    lastNotice = notice
                }
            } else if (shown && !IndexingForegroundService.active) {
                MlNotifications.cancel(applicationContext, MlNotifications.BACKGROUND_ID)
                shown = false
                lastNotice = null
            }
            delay(1_000)
        }
        if (shown && !IndexingForegroundService.active) {
            MlNotifications.cancel(applicationContext, MlNotifications.BACKGROUND_ID)
        }
    }

    private companion object {

        const val MAX_RUN_MS = 9L * 60 * 1000

        /** Sample the published state at 1 Hz; reading a StateFlow value costs no DB work. */
        const val SAMPLE_MILLIS = 1_000L
    }
}

/**
 * The backstop for the drain (16 November 2026, third stall).
 *
 * A window can only schedule its own successor, so every bug in that one path stops the corpus
 * silently and for good: the ledger keeps its rows, WorkManager keeps a terminal row, and nothing
 * ever asks again. This periodic worker asks one question — *is there durable work left, and is no
 * window enqueued or running?* — and, if so, arms one window.
 *
 * Contract:
 * - **One count.** It binds `:ml` (which starts the process but loads no model), waits for one
 *   published [app.luma.core.ml.api.RuntimeState] and reads its durable `bulkRemaining`. No bulk
 *   window, no inference, no second scheduler.
 * - **Idempotent.** It does nothing when any window chain has an ENQUEUED, RUNNING or BLOCKED row,
 *   and `KEEP` on the arm means a race between two triggers still yields one window.
 * - **Silent when nothing should run.** App visible (the app's own surfaces own progress), consent
 *   off, user pause, no pending rows, or a `:ml` that will not answer: one idle line, no work.
 * - **Policy-faithful.** It arms exactly what [IndexScheduler.schedule] would: the charging chain
 *   always, the battery chain only when the policy allows it. It never invents a window.
 * - **Cancellable.** [IndexScheduler.stop] cancels it with the rest of the drain.
 * - **One line.** Every run logs its decision and reason, so a corpus that stops is visible in
 *   logcat even when nothing else fires.
 *
 * It deliberately does not second-guess thermal or battery gates. Those are the runtime's, and a
 * gated window is cheap: it opens, reads the gate on its first sample, closes and appends its 2-5
 * minute successor. The watchdog only guarantees that such a window exists to do that.
 */
internal object IndexWatchdog {
    const val NAME = "luma-index-watchdog"

    /** The platform floor for periodic work. */
    const val INTERVAL_MINUTES = 15L

    fun schedule(context: Context, batteryAllowed: Boolean) {
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(
                NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                PeriodicWorkRequestBuilder<IndexWatchdogWorker>(
                        INTERVAL_MINUTES,
                        TimeUnit.MINUTES,
                    )
                    // Recovery must be eligible wherever the drain is eligible. A charging-only
                    // watchdog cannot repair a lost battery chain on an unplugged phone.
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiresCharging(!batteryAllowed)
                            .setRequiresBatteryNotLow(batteryAllowed)
                            .setRequiresStorageNotLow(true)
                            .build()
                    )
                    .build(),
            )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }
}

/** What the watchdog knows, gathered so the decision itself stays pure and testable. */
internal data class WatchdogView(
    /** The durable ledger count; null when `:ml` did not answer. */
    val pending: Int?,
    val consent: Boolean,
    val paused: Boolean,
    val appVisible: Boolean,
    /** Minimum live row count across the drain chains the current policy requires. */
    val scheduled: Int,
)

internal sealed interface WatchdogDecision {
    /** Durable work is left and nothing will run it: arm one window. */
    data object Enqueue : WatchdogDecision

    /** Nothing to do; [reason] is the single word that explains why. */
    data class Idle(val reason: String) : WatchdogDecision
}

internal fun watchdogDecision(view: WatchdogView): WatchdogDecision =
    when {
        view.appVisible -> WatchdogDecision.Idle("app-visible")
        !view.consent -> WatchdogDecision.Idle("consent-off")
        view.paused -> WatchdogDecision.Idle("paused")
        view.pending == null -> WatchdogDecision.Idle("runtime-unreachable")
        view.pending <= 0 -> WatchdogDecision.Idle("no-pending")
        view.scheduled > 0 -> WatchdogDecision.Idle("window-scheduled")
        else -> WatchdogDecision.Enqueue
    }

/** The one line a run emits, in the same vocabulary as the window-close line. */
internal fun watchdogLine(
    view: WatchdogView,
    decision: WatchdogDecision,
    armed: List<Pair<String, WorkInfo.State?>> = emptyList(),
): String {
    val head =
        when (decision) {
            WatchdogDecision.Enqueue -> "index watchdog decision=enqueue reason=pending"
            is WatchdogDecision.Idle -> "index watchdog decision=idle reason=${decision.reason}"
        }
    val tail =
        " pending=${view.pending ?: -1} scheduled=${view.scheduled}" +
            if (armed.isEmpty()) ""
            else " armed=" + armed.joinToString(",") { "${it.first}:${it.second}" }
    return head + tail
}

/**
 * Gather, decide, act — the whole watchdog, with the runtime read left to the caller so this is
 * testable against a real WorkManager without a `:ml` process.
 */
internal fun runWatchdog(
    context: Context,
    pending: Int?,
    consent: Boolean,
    paused: Boolean,
    appVisible: Boolean,
    firstIndexDone: Boolean,
    onlyWhileCharging: Boolean,
): WatchdogDecision {
    val view =
        WatchdogView(
            pending = pending,
            consent = consent,
            paused = paused,
            appVisible = appVisible,
            scheduled = scheduledWindows(context, firstIndexDone && !onlyWhileCharging),
        )
    val decision = watchdogDecision(view)
    val armed =
        if (decision == WatchdogDecision.Enqueue) {
            IndexScheduler.armDrain(context, firstIndexDone, onlyWhileCharging)
        } else {
            emptyList()
        }
    Log.i("LumaIndex", watchdogLine(view, decision, armed))
    return decision
}

/** Every required drain chain must have a live row; terminal rows cannot carry the corpus. */
internal fun scheduledWindows(context: Context, batteryAllowed: Boolean): Int {
    val wm = WorkManager.getInstance(context)
    // Every policy-permitted drain chain must exist. Counting all rows let a charging request
    // parked on its constraint mask a missing battery request forever. Fresh captures cannot own
    // the drain, so they must not silence its recovery either.
    val required = buildList {
        add(IndexWindowKind.Charging)
        if (batteryAllowed) add(IndexWindowKind.Battery)
    }
    return required.minOf { kind ->
        runCatching {
                wm.getWorkInfosForUniqueWork(kind.uniqueName)
                    .get(WATCHDOG_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                    .count { it.state in SCHEDULED_STATES }
            }
            .getOrDefault(0)
    }
}

private val SCHEDULED_STATES =
    setOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED)

private const val WATCHDOG_READ_TIMEOUT_SECONDS = 5L

/** How long the watchdog waits for one published runtime state after binding. */
private const val WATCHDOG_STATE_TIMEOUT_MS = 5_000L

class IndexWatchdogWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        // Cheap first: while Gallery is open its own surfaces run indexing and own progress.
        val visible =
            ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        if (visible) {
            runWatchdog(
                applicationContext,
                pending = null,
                consent = true,
                paused = false,
                appVisible = true,
                firstIndexDone = true,
                onlyWhileCharging = false,
            )
            return Result.success()
        }
        // One durable count: binding starts `:ml` but loads no model, and the service publishes a
        // fresh snapshot (whose bulkRemaining is a ledger count) when a listener attaches.
        val client = MlClient(applicationContext, AssetRefResolver.None)
        client.connect()
        val state =
            try {
                withTimeoutOrNull(WATCHDOG_STATE_TIMEOUT_MS) {
                    client.state.first { it.connected }
                }
            } finally {
                client.disconnect()
            }
        runWatchdog(
            applicationContext,
            pending = state?.bulkRemaining,
            consent = state?.understandingEnabled ?: true,
            paused = state?.bulkPhase == BulkPhase.Paused,
            appVisible = false,
            firstIndexDone = state?.firstIndexDone ?: true,
            onlyWhileCharging = state?.onlyWhileCharging ?: false,
        )
        return Result.success()
    }
}

/**
 * Model pack download (section 9): unmetered by default, resumable, SHA-256 verified, atomic.
 *
 * Updates (`KEY_SHADOW`) download into a shadow directory and only replace the live pack after
 * every pinned file verifies, so a working model is never lost mid-update.
 *
 * Failure honesty (16 Nov ormbg incident): a download that cannot fit is a **condition**, not a
 * failure. `NoSpace` returns `Result.retry()`, so the unique work stays alive and re-measures with
 * bounded exponential backoff, and the periodic pack-health pass resets the backoff as soon as
 * space appears. A retry attempt whose pre-flight refuses opens no connection and writes no file.
 * The OS "storage low" flag is deliberately *not* a constraint here: at 100% storage it parked the
 * work forever in a queue that could not name its condition. The real gate is the pre-flight's own
 * numbers.
 *
 * TODO(notifications.md 5.2): run as a user-initiated data transfer job with the download
 *   notification; plain WorkManager has no UIDT support yet.
 */
class ModelDownloadWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val packId = inputData.getString(KEY_PACK) ?: return Result.failure()
        val pack = ModelCatalog.packs.firstOrNull { it.id == packId } ?: return Result.failure()
        val shadow = inputData.getBoolean(KEY_SHADOW, false)
        val liveRoot = File(applicationContext.filesDir, MODELS_DIR)
        val root = if (shadow) File(applicationContext.filesDir, SHADOW_DIR) else liveRoot
        val manager = ModelPackManager(root)
        var r: DownloadResult =
            manager.download(pack) { done, total ->
                setProgressAsync(workDataOf(KEY_DONE to done, KEY_TOTAL to total))
            }
        if (r == DownloadResult.Done && shadow) {
            // The shadow pack verified; publish it over the live copy. Until this line the old
            // model stays loadable, and a failed download never touches it.
            val live = ModelPackManager(liveRoot)
            if (promoteVerifiedPack(manager, live, pack)) {
                manager.delete(pack)
            } else {
                r = DownloadResult.Network(0, "update could not replace the old files")
            }
        }
        val client = MlClient(applicationContext, AssetRefResolver.None)
        client.connect()
        try {
            client.refreshModels()
        } finally {
            client.disconnect()
        }
        return resultFor(r, runAttemptCount)
    }

    companion object {
        const val KEY_PACK = "pack"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_NEEDED = "needed"
        const val KEY_AVAILABLE = "available"
        const val KEY_SHADOW = "shadow"

        /**
         * After this many hash mismatches the attempt stops retrying and lands as an honest
         * terminal failure the user can act on. Each mismatch already discarded the bad bytes, so a
         * further retry would re-download the whole file from scratch.
         */
        const val MAX_CORRUPT_ATTEMPTS = 4

        /** Tag on shadow-update work so a network-policy change keeps the update semantics. */
        const val TAG_SHADOW = "model-shadow"

        /** Live packs. `models-next` is the update shadow, never read by the runtime. */
        const val MODELS_DIR = "models"
        const val SHADOW_DIR = "models-next"

        /** One unique work name per pack: progress and cancellation cannot cross packs. */
        fun uniqueWork(packId: String): String = "luma-model-$packId"

        /**
         * The one honest mapping from a download outcome to a WorkManager result. Space and
         * transient network errors keep the work alive (`retry`); a repeatedly unverifiable file
         * and an unpublished artifact are terminal and say so.
         */
        fun resultFor(r: DownloadResult, attempt: Int): Result =
            when (r) {
                DownloadResult.Done -> Result.success()
                is DownloadResult.Network -> Result.retry()
                is DownloadResult.NoSpace -> Result.retry()
                is DownloadResult.Corrupt ->
                    if (attempt >= MAX_CORRUPT_ATTEMPTS) Result.failure() else Result.retry()
                DownloadResult.Unpinned -> Result.failure()
            }

        fun request(
            packId: String,
            allowMetered: Boolean = false,
            shadow: Boolean = false,
        ): OneTimeWorkRequest {
            val builder =
                OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                    .setInputData(
                        Data.Builder()
                            .putString(KEY_PACK, packId)
                            .putBoolean(KEY_SHADOW, shadow)
                            .build()
                    )
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(
                                if (allowMetered) NetworkType.CONNECTED else NetworkType.UNMETERED
                            )
                            // No storage-not-low constraint: the pre-flight's own numbers are the
                            // gate, and an OS-flagged queue cannot state its condition.
                            .build()
                    )
                    // Exponential so a persistent condition backs off instead of hammering every
                    // 30 s; WorkManager caps the growth, and the health pass resets the clock the
                    // moment the condition clears.
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            if (shadow) builder.addTag(TAG_SHADOW)
            return builder.build()
        }

        /** The Operation acknowledges the WorkManager database commit, not a coroutine launch. */
        fun enqueue(context: Context, packId: String, allowMetered: Boolean = false): Operation =
            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    uniqueWork(packId),
                    ExistingWorkPolicy.KEEP,
                    request(packId, allowMetered),
                )
    }
}

/**
 * Moves every pinned file from a verified shadow pack into the live pack. Called only after
 * `shadow.isVerified(pack)`, so the previous working model is untouched while bytes download.
 * Marker writes are repaired from the already-verified hash. Returns whether the live pack
 * verifies.
 */
internal fun promoteVerifiedPack(
    shadow: ModelPackManager,
    live: ModelPackManager,
    pack: ModelPack,
): Boolean {
    val pinned = pack.files.filter { it.pinned }
    if (pinned.isEmpty() || !shadow.isVerified(pack)) return false
    for (artifact in pinned) {
        val src = shadow.fileFor(artifact)
        val dst = live.fileFor(artifact)
        val srcMarker = File(src.parentFile, src.name + ".ok")
        val dstMarker = File(dst.parentFile, dst.name + ".ok")
        dst.parentFile?.mkdirs()
        if (dst.exists() && !dst.delete()) return false
        if (!src.renameTo(dst)) return false
        if (dstMarker.exists()) dstMarker.delete()
        if (!srcMarker.renameTo(dstMarker)) {
            // A rename can fail across a stale marker; the hash was just verified, so rewrite it.
            if (dstMarker.parentFile?.let { !it.exists() && !it.mkdirs() } == true) return false
            if (runCatching { dstMarker.writeText(artifact.sha256) }.isFailure) return false
            srcMarker.delete()
        }
    }
    // Remove old artifacts and resumable parts from the previous revision.
    val dir = live.fileFor(pinned.first()).parentFile
    val expected = pinned.flatMap { listOf(it.name, it.name + ".ok") }.toSet()
    dir?.listFiles()?.forEach { stale ->
        if (stale.name !in expected) stale.delete()
    }
    return live.isVerified(pack)
}
