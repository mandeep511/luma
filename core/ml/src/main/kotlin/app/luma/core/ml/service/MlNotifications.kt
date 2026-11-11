package app.luma.core.ml.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.luma.core.ml.R
import app.luma.core.ml.work.IndexScheduler
import java.text.NumberFormat

/**
 * One identity for the photo-understanding channel. "Finish now" owns a foreground service
 * notification; quiet WorkManager indexing posts its own progress notification on the same channel
 * while the UI is not visible. Distinct IDs mean the worker can never remove the service's
 * notification (and vice versa).
 */
internal object MlNotifications {
    const val CHANNEL = "understanding"
    const val FINISH_NOW_ID = 0x4c55_0001
    const val STATUS_ID = 0x4c55_0002
    const val BACKGROUND_ID = 0x4c55_0003

    /**
     * Created (or updated) on every start so an install that predates background progress gets the
     * current description. Importance stays LOW: understanding never makes a sound or peeks.
     */
    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                    CHANNEL,
                    context.getString(R.string.ml_channel_understanding),
                    NotificationManager.IMPORTANCE_LOW,
                )
                .apply {
                    description = context.getString(R.string.ml_channel_understanding_description)
                    setShowBadge(false)
                }
        )
    }

    /** Permission plus the app-level switch. Both are user-controlled and both matter. */
    fun canPost(context: Context): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED)

    fun post(context: Context, id: Int, notification: Notification) {
        if (!canPost(context)) return
        NotificationManagerCompat.from(context).notify(id, notification)
    }

    fun cancel(context: Context, id: Int) {
        runCatching { NotificationManagerCompat.from(context).cancel(id) }
    }

    /**
     * Progress for indexing that the user did not explicitly start, posted only while Gallery is
     * not visible. Determinate when the runtime knows the visual total; otherwise honestly
     * indeterminate ("Getting your photos ready"), never a fake percentage.
     */
    fun backgroundProgress(context: Context, done: Int, total: Int): Notification {
        val n = NumberFormat.getIntegerInstance()
        val hasTotal = total > 0
        val text =
            if (hasTotal)
                context.getString(
                    R.string.ml_understanding_text_background,
                    n.format(done),
                    n.format(total),
                )
            else context.getString(R.string.ml_understanding_preparing)
        val public =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_ml_understanding)
                .setContentTitle(context.getString(R.string.ml_public_name))
                .setContentText(context.getString(R.string.ml_understanding_public_text))
                .build()
        return NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_ml_understanding)
            .setContentTitle(context.getString(R.string.ml_understanding_title))
            .setContentText(text)
            .setProgress(
                if (hasTotal) total else 0,
                if (hasTotal) done.coerceIn(0, total) else 0,
                !hasTotal,
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            // A worker can be killed without unwinding; never leave a stale progress claim behind.
            .setTimeoutAfter(30 * 60_000L)
            .setContentIntent(launchIntent(context))
            .build()
    }

    fun launchIntent(context: Context): PendingIntent? =
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            it.putExtra(IndexScheduler.EXTRA_DESTINATION, IndexScheduler.DESTINATION_INDEXING)
            PendingIntent.getActivity(
                context,
                0,
                it,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
}
