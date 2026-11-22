package app.luma.app.people

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.luma.app.LumaApplication
import app.luma.core.data.people.CatalogPeopleRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/** Durable startup fallback: catalog-only work must not depend on a visible Activity's lifetime. */
class PeopleMaintenanceWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? LumaApplication ?: return Result.failure()
        return try {
            app.graph.settingsStore.awaitLoaded()
            val changed =
                (app.graph.peopleRepository as CatalogPeopleRepository).rebuildAutomaticGroups()
            android.util.Log.i(
                "LumaPeople",
                "durable maintenance completed changed=$changed attempt=$runAttemptCount",
            )
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            android.util.Log.w(
                "LumaPeople",
                "durable maintenance failed attempt=$runAttemptCount",
                failure,
            )
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }
}

object PeopleMaintenanceScheduler {
    private const val WORK = "people.catalog.maintenance"

    fun schedule(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(
                WORK,
                ExistingWorkPolicy.KEEP,
                OneTimeWorkRequestBuilder<PeopleMaintenanceWorker>()
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                    .build(),
            )
    }
}
