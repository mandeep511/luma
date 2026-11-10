package app.luma.core.ml.work

import android.content.Context
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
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
import app.luma.core.ml.client.AssetRefResolver
import app.luma.core.ml.client.MlClient
import app.luma.core.ml.models.DownloadResult
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.model.WaitReason
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Quiet background indexing (D2): WorkManager in allowed windows, no notification, ever.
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
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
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
}

/**
 * Opens a bulk window on the `:ml` runtime and waits until the work is done, the runtime reports a
 * wait reason (charger, battery, thermal, saver), or the ~10 min execution limit approaches.
 * Stopping (onStopped) cancels the coroutine, which closes the window; leases in the ledger make
 * any interrupted batch resumable.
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
            try {
                val end =
                    withTimeoutOrNull(MAX_RUN_MS) {
                        client.state.first { s ->
                            s.connected &&
                                (s.bulkPhase == BulkPhase.Complete ||
                                    s.bulkPhase == BulkPhase.Idle ||
                                    s.bulkPhase == BulkPhase.Paused ||
                                    (s.bulkPhase == BulkPhase.Waiting &&
                                        s.waitingFor != WaitReason.DeviceInUse))
                        }
                    }
                return when {
                    end == null ->
                        Result.retry() // ran out of window with work left: continue later
                    end.bulkPhase == BulkPhase.Waiting -> Result.retry()
                    else -> Result.success()
                }
            } finally {
                client.closeBulkWindow(token)
            }
        } finally {
            client.disconnect()
        }
    }

    private companion object {
        const val MAX_RUN_MS = 9L * 60 * 1000
    }
}

/**
 * Model pack download (section 9): unmetered by default, resumable, SHA-256 verified, atomic.
 *
 * TODO(notifications.md 5.2): run as a user-initiated data transfer job with the download
 *   notification; plain WorkManager has no UIDT support yet.
 */
class ModelDownloadWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val packId = inputData.getString(KEY_PACK) ?: return Result.failure()
        val pack = ModelCatalog.packs.firstOrNull { it.id == packId } ?: return Result.failure()
        val manager = ModelPackManager(File(applicationContext.filesDir, "models"))
        val r =
            manager.download(pack) { done, total ->
                setProgressAsync(workDataOf(KEY_DONE to done, KEY_TOTAL to total))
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

        fun request(packId: String, allowMetered: Boolean = false): OneTimeWorkRequest =
            OneTimeWorkRequestBuilder<ModelDownloadWorker>()
                .setInputData(Data.Builder().putString(KEY_PACK, packId).build())
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(
                            if (allowMetered) NetworkType.CONNECTED else NetworkType.UNMETERED
                        )
                        .setRequiresStorageNotLow(true)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()

        /** The Operation acknowledges the WorkManager database commit, not a coroutine launch. */
        fun enqueue(context: Context, packId: String, allowMetered: Boolean = false): Operation =
            WorkManager.getInstance(context)
                .enqueueUniqueWork(
                    "luma-model-$packId",
                    ExistingWorkPolicy.KEEP,
                    request(packId, allowMetered),
                )
    }
}
