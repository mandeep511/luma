package app.luma.app.memories

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.luma.app.LumaApplication
import app.luma.feature.memories.reminders.MemoriesNotifier
import app.luma.feature.memories.state.MemoriesReminderSettings
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * One daily check. The notifier decides whether anything may be posted: opt-in, quiet hours, weekly
 * cap, a ready anniversary and the tap-time re-resolution. WorkManager is only the clock.
 */
class MemoriesReminderWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? LumaApplication ?: return Result.success()
        val settings = MemoriesReminderSettings(applicationContext)
        if (!settings.isEnabled()) return Result.success()
        MemoriesNotifier.postAnniversary(
            applicationContext,
            app.graph.memoriesRepository,
            System.currentTimeMillis(),
        )
        return Result.success()
    }
}

/** Enables or removes the quiet reminder; called when the setting changes and at launch. */
object MemoriesReminderScheduler {
    private const val WORK = "memories.reminder"

    fun sync(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        val work = WorkManager.getInstance(appContext)
        if (!enabled) {
            work.cancelUniqueWork(WORK)
            MemoriesNotifier.cancelAll(appContext)
            return
        }
        MemoriesNotifier.ensureChannel(appContext)
        val now = ZonedDateTime.now()
        val next =
            now.withHour(9).withMinute(0).withSecond(0).withNano(0).let {
                if (!it.isAfter(now)) it.plusDays(1) else it
            }
        val request =
            PeriodicWorkRequestBuilder<MemoriesReminderWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(Duration.between(now, next))
                .build()
        work.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}
