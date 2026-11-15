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
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Operation
import androidx.work.OutOfQuotaPolicy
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
import app.luma.core.ml.notice.IndexNoticeKind
import app.luma.core.ml.service.IndexingForegroundService
import app.luma.core.ml.service.MlNotifications
import app.luma.core.ml.service.runtimeNotice
import app.luma.core.model.IndexSpace
import app.luma.core.model.WaitReason
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
    private const val CHARGING = "luma-index-charging"
    private const val BATTERY = "luma-index-battery"
    private const val FRESH = "luma-index-fresh"

    fun schedule(context: Context, firstIndexDone: Boolean, policy: IndexPolicy) {
        val wm = WorkManager.getInstance(context)
        val charging =
            OneTimeWorkRequestBuilder<IndexWorker>()
                .setConstraints(
                    Constraints.Builder()
                        .setRequiresCharging(true)
                        .setRequiresStorageNotLow(true)
                        .build()
                )
                // A transient charger/thermal wait must not grow into a 40-minute indexing stall.
                .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                // NOTE: expedited work is NOT allowed here. WorkManager rejects any constraint
                // other than network/storage on an expedited request ("Expedited jobs only
                // support network and storage constraints"), and this window must require
                // charging. The worker still tries setForeground() and falls back to the quiet
                // notification when the platform refuses; keeping `:ml` unfrozen needs the
                // app-started foreground service, not this flag.
                .build()
        wm.enqueueUniqueWork(CHARGING, ExistingWorkPolicy.KEEP, charging)
        if (firstIndexDone && !policy.onlyWhileCharging) {
            val battery =
                OneTimeWorkRequestBuilder<IndexWorker>()
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiresBatteryNotLow(true)
                            .setRequiresStorageNotLow(true)
                            .setRequiresDeviceIdle(true)
                            .build()
                    )
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
                    .build()
            wm.enqueueUniqueWork(BATTERY, ExistingWorkPolicy.KEEP, battery)
        } else {
            wm.cancelUniqueWork(BATTERY)
        }
    }

    /**
     * A fresh capture while the app is closing (section 10.7): expedited on API 31+ only, because
     * expedited work on older releases runs as a foreground service with a notification (D2).
     */
    fun indexFreshCapture(context: Context) {
        val b =
            OneTimeWorkRequestBuilder<IndexWorker>().setInputData(workDataOf(KEY_EXPEDITED to true))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            b.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        WorkManager.getInstance(context)
            .enqueueUniqueWork(FRESH, ExistingWorkPolicy.REPLACE, b.build())
    }

    internal const val KEY_EXPEDITED = "expedited"

    /** Notification deep link into Settings → AI & search's live readiness/progress header. */
    const val EXTRA_DESTINATION = "luma.destination"
    const val DESTINATION_INDEXING = "indexing"
}

/**
 * Opens a bulk window on the `:ml` runtime and waits until the work is done, the runtime reports a
 * wait reason (charger, battery, thermal, saver), or the ~10 min execution limit approaches.
 * Stopping (onStopped) cancels the coroutine, which closes the window; leases in the ledger make
 * any interrupted batch resumable.
 *
 * While the window is open, a monitor posts the `understanding` progress notification only when
 * Gallery is not visible. It is a normal ongoing notification, not a foreground service: background
 * workers cannot promote themselves to an FGS on Android 12+ without expedited quota, and the work
 * itself already runs under WorkManager. In-app surfaces own progress while the app is open.
 */
class IndexWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val client = MlClient(applicationContext, AssetRefResolver.None)
        client.connect()
        try {
            val ctx =
                if (inputData.getBoolean(IndexScheduler.KEY_EXPEDITED, false)) BulkContext.Expedited
                else BulkContext.Worker
            val token = client.openBulkWindow(ctx)
            val startedAt = SystemClock.elapsedRealtime()
            try {
                return coroutineScope {
                    val progress = launch { postProgressWhileAway(client) }
                    try {
                        val end =
                            withTimeoutOrNull(MAX_RUN_MS) {
                                client.state.first { s ->
                                    bulkWindowSettled(
                                        s,
                                        SystemClock.elapsedRealtime() - startedAt,
                                    )
                                }
                            }
                        val endState = end ?: client.state.value
                        Log.i(
                            "LumaIndex",
                            "bulk window end phase=${endState.bulkPhase} wait=${endState.waitingFor} " +
                                "remaining=${endState.bulkRemaining} " +
                                "elapsedMs=${SystemClock.elapsedRealtime() - startedAt}",
                        )
                        when {
                            // Ran out of the ~10 min window with work left: continue later.
                            end == null -> Result.retry()
                            end.bulkPhase == BulkPhase.Waiting -> Result.retry()
                            end.bulkRemaining > 0 -> Result.retry()
                            else -> {
                                // The index is complete: release the app-process foreground service
                                // so its notification does not outlive the work.
                                IndexingForegroundService.stop(applicationContext)
                                Result.success()
                            }
                        }
                    } finally {
                        progress.cancelAndJoin()
                    }
                }
            } finally {
                client.closeBulkWindow(token)
            }
        } finally {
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
                    notice.kind != IndexNoticeKind.Off &&
                    !IndexingForegroundService.active &&
                    MlNotifications.canPost(applicationContext)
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
    }
}

/**
 * Whether a bulk window can end. Nothing-remaining is the only honest "done" signal: a
 * just-connected runtime can publish Idle/Complete before it has claimed anything, and trusting the
 * phase alone let the worker return success with thousands of images still queued, silently
 * stopping background indexing until the app was reopened. A short grace absorbs that cold start.
 */
internal fun bulkWindowSettled(
    state: app.luma.core.ml.api.RuntimeState,
    elapsedMillis: Long,
    graceMillis: Long = 20_000L,
): Boolean {
    if (!state.connected) return false
    return when {
        state.bulkPhase == BulkPhase.Paused -> true
        state.bulkPhase == BulkPhase.Waiting -> state.waitingFor != WaitReason.DeviceInUse
        state.bulkRemaining > 0 -> false
        else -> elapsedMillis >= graceMillis
    }
}

/**
 * Model pack download (section 9): unmetered by default, resumable, SHA-256 verified, atomic.
 *
 * Updates (`KEY_SHADOW`) download into a shadow directory and only replace the live pack after
 * every pinned file verifies, so a working model is never lost mid-update.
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
        return when (r) {
            DownloadResult.Done -> Result.success()
            is DownloadResult.Network,
            is DownloadResult.Corrupt -> Result.retry()
            is DownloadResult.NoSpace ->
                Result.failure(
                    workDataOf(KEY_NEEDED to r.neededBytes, KEY_AVAILABLE to r.availableBytes)
                )
            DownloadResult.Unpinned -> Result.failure()
        }
    }

    companion object {
        const val KEY_PACK = "pack"
        const val KEY_DONE = "done"
        const val KEY_TOTAL = "total"
        const val KEY_NEEDED = "needed"
        const val KEY_AVAILABLE = "available"
        const val KEY_SHADOW = "shadow"

        /** Tag on shadow-update work so a network-policy change keeps the update semantics. */
        const val TAG_SHADOW = "model-shadow"

        /** Live packs. `models-next` is the update shadow, never read by the runtime. */
        const val MODELS_DIR = "models"
        const val SHADOW_DIR = "models-next"

        /** One unique work name per pack: progress and cancellation cannot cross packs. */
        fun uniqueWork(packId: String): String = "luma-model-$packId"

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
                            .setRequiresStorageNotLow(true)
                            .build()
                    )
                    // A transient charger/thermal wait must not grow into a 40-minute indexing
                    // stall.
                    .setBackoffCriteria(BackoffPolicy.LINEAR, 30, TimeUnit.SECONDS)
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
