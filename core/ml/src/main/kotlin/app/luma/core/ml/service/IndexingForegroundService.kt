package app.luma.core.ml.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.content.ContextCompat

/**
 * Keeps the app's UID out of the cached-process freezer while Gallery is hidden and photo
 * understanding is enabled.
 *
 * Why this exists: Android freezes the separate `:ml` process when the app is cached (measured on
 * a Pixel 9: `cch-empty`, 0 % CPU, all threads asleep in the middle of an embedding invoke). The
 * bound ML service inherits the client's adjustment, so a foreground service in the app process
 * keeps the runtime runnable. This service does no work itself; WorkManager still owns the window.
 *
 * It is started from `onStop` (the app is still foreground there, which is what makes the FGS start
 * legal on Android 12+) and stopped when the app returns or the index completes. The notification
 * is the same quiet `understanding` notification the worker updates, so progress stays live.
 */
class IndexingForegroundService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!MlNotifications.canPost(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val notification = MlNotifications.backgroundProgress(this, done = 0, total = 0)
        runCatching {
            startForeground(
                MlNotifications.BACKGROUND_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        }.onFailure {
            // The platform refused the promotion; the worker falls back to a plain notification.
            android.util.Log.w("LumaIndex", "indexing foreground promotion refused", it)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, IndexingForegroundService::class.java),
                )
            }.onFailure {
                // Android 12+ refuses a background FGS start; the caller must be foreground
                // (MainActivity.onPause is the only intended caller). Log it so device
                // qualification can tell "refused" from "not started".
                android.util.Log.w("LumaIndex", "indexing FGS start refused", it)
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, IndexingForegroundService::class.java)) }
        }
    }
}
