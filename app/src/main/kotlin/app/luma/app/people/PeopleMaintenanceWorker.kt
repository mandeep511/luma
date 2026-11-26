package app.luma.app.people

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.luma.app.LumaApplication
import app.luma.core.data.people.CatalogPeopleRepository
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Durable People maintenance: catalog-only work must not depend on a visible Activity's lifetime.
 *
 * It is a foreground worker on purpose. A plain worker is cancelled at WorkManager's ten-minute
 * limit, and a cached process can be frozen mid-plan; the 18:38 device kill published a generation
 * and then died before the person-level pass. [PeopleMaintenanceNotifications] removes both bounds
 * and tells the owner what is running.
 */
class PeopleMaintenanceWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {
    override suspend fun getForegroundInfo(): ForegroundInfo =
        PeopleMaintenanceNotifications.foregroundInfo(applicationContext)

    override suspend fun doWork(): Result {
        val app = applicationContext as? LumaApplication ?: return Result.failure()
        return try {
            app.graph.settingsStore.awaitLoaded()
            val people = app.graph.peopleRepository as CatalogPeopleRepository
            // Debug/qualification only: force one full generation to exercise the foreground path.
            val force = inputData.getBoolean(FORCE, false)
            if (!force && !people.maintenanceDue()) {
                android.util.Log.i("LumaPeople", "durable maintenance skipped: nothing due")
                return Result.success()
            }
            // Promote before the plan: setForeground is what lifts the ten-minute worker limit and
            // keeps the process out of the cached freezer while the screen is elsewhere.
            setForeground(getForegroundInfo())
            val changed = people.rebuildAutomaticGroups(force = force)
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

    companion object {
        /** Debug/qualification input: run one full generation even when the policy says idle. */
        const val FORCE = "force"
    }
}

object PeopleMaintenanceScheduler {
    private const val WORK = "people.catalog.maintenance"
    private const val PERIODIC = "people.catalog.maintenance.periodic"

    /**
     * One immediate attempt per process start, plus a durable revisit. The periodic run is what
     * keeps a library fresh while the owner is away: indexing can add faces without opening
     * Gallery, and this worker picks them up later. Both runs are foreground, and both stand down
     * (no notification) when [CatalogPeopleRepository.maintenanceDue] is false.
     */
    fun schedule(context: Context) {
        val workManager = WorkManager.getInstance(context.applicationContext)
        workManager.enqueueUniqueWork(
            WORK,
            ExistingWorkPolicy.KEEP,
            oneTime(force = false),
        )
        workManager.enqueueUniquePeriodicWork(
            PERIODIC,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PeopleMaintenanceWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build(),
        )
    }

    /** Debug/qualification entry: replace the pending one-time run, optionally forcing a pass. */
    fun scheduleNow(context: Context, force: Boolean) {
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, oneTime(force))
    }

    private fun oneTime(force: Boolean) =
        OneTimeWorkRequestBuilder<PeopleMaintenanceWorker>()
            .setInputData(workDataOf(PeopleMaintenanceWorker.FORCE to force))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
}
