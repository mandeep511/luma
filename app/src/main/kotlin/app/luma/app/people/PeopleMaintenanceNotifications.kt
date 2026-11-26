package app.luma.app.people

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import androidx.work.ForegroundInfo
import app.luma.app.MainActivity
import app.luma.app.R

/**
 * The durable People refresh, made visible.
 *
 * The rebuild is a long CPU task in the app process. WorkManager otherwise enforces its ten-minute
 * worker limit and the process can be cached and frozen, which is exactly where the 18:38 device
 * kill landed: publication had committed but the person-level pass never ran. Promoting the worker
 * to a foreground service removes both bounds, and this low-importance notification is the honest
 * price: no percentage (the plan does not report one), no sound, no peek.
 */
internal object PeopleMaintenanceNotifications {
    const val CHANNEL = "people_refresh"
    const val ID = 0x4c55_0010

    fun foregroundInfo(context: Context): ForegroundInfo {
        ensureChannel(context)
        return ForegroundInfo(
            ID,
            notification(context),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
    }

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                    CHANNEL,
                    context.getString(R.string.people_refresh_channel),
                    NotificationManager.IMPORTANCE_LOW,
                )
                .apply {
                    description = context.getString(R.string.people_refresh_channel_description)
                    setShowBadge(false)
                    setSound(null, null)
                    enableVibration(false)
                }
        )
    }

    private fun notification(context: Context) =
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(app.luma.core.ml.R.drawable.ic_ml_understanding)
            .setContentTitle(context.getString(R.string.people_refresh_title))
            .setContentText(context.getString(R.string.people_refresh_text))
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText(context.getString(R.string.people_refresh_text))
            )
            .setContentIntent(openGallery(context))
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion(context))
            .setProgress(0, 0, true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    /** Faces and names are private; the lock screen gets the fact, never the content. */
    private fun publicVersion(context: Context) =
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(app.luma.core.ml.R.drawable.ic_ml_understanding)
            .setContentTitle(context.getString(R.string.people_refresh_public))
            .setSilent(true)
            .build()

    private fun openGallery(context: Context): PendingIntent {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
