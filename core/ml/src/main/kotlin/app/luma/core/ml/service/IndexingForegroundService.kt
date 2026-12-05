package app.luma.core.ml.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.content.ContextCompat
import app.luma.core.ml.client.AssetRefResolver
import app.luma.core.ml.client.MlClient
import app.luma.core.ml.notice.IndexNotice
import app.luma.core.ml.notice.IndexNoticeKind
import app.luma.core.model.IndexPauseReason
import app.luma.core.model.IndexPhase
import app.luma.core.model.IndexProgress
import app.luma.core.model.IndexSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Keeps the app's UID out of the cached-process freezer while Gallery is hidden and photo
 * understanding is enabled.
 *
 * Why this exists: Android freezes the separate `:ml` process when the app is cached (measured on a
 * Pixel 9: `cch-empty`, 0 % CPU, all threads asleep in the middle of an embedding invoke). The
 * bound ML service inherits the client's adjustment, so a foreground service in the app process
 * keeps the runtime runnable. This service does no inference itself; WorkManager still owns the
 * window.
 *
 * It also owns the notification while it is alive. The previous version posted a fixed "Getting
 * your photos ready" on start and never changed it, so an unplugged, charging-only phone spent half
 * an hour claiming work that was not running. It now samples the same runtime state the worker uses
 * and resolves the same pure [IndexNotice] table, with the counts published by the app process
 * ([IndexProgressFeed]), so the text is always the next real condition (charger, battery floor,
 * thermal, saver, paused, complete).
 *
 * States with nothing to show — complete, idle, or a pause the user caused by using their own phone
 * — stop the service instead of posting a line the user did not ask for.
 *
 * It is started from `onPause` (the app is still foreground there, which is what makes the FGS
 * start legal on Android 12+) and stopped when the app returns or the index completes.
 */
class IndexingForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var client: MlClient? = null
    private var watcher: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // POST_NOTIFICATIONS governs shade visibility, not permission to host an FGS.
        // Android still requires the foreground notification when the shade is disabled.
        MlNotifications.ensureChannel(this)
        // Claim the ID before the first post so the worker never races this service for it.
        active = true
        val initial = MlNotifications.notice(this, IndexNotice.Preparing)
        runCatching {
            startForeground(
                MlNotifications.BACKGROUND_ID,
                initial,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        }
            .onFailure {
                // The platform refused the promotion; the worker falls back to a plain
                // notification.
                android.util.Log.w("LumaIndex", "indexing foreground promotion refused", it)
                active = false
                stopSelf()
                return START_NOT_STICKY
            }
        if (watcher == null) watch()
        return START_NOT_STICKY
    }

    private fun watch() {
        val client = MlClient(applicationContext, AssetRefResolver.None)
        this.client = client
        client.connect()
        watcher = scope.launch {
            combine(client.state, client.coverage(IndexSpace.Visual)) { state, coverage ->
                    runtimeNotice(state, coverage)
                }
                .distinctUntilChanged()
                .collect { notice ->
                    when {
                        // The user is using their own phone. Keep the last honest line; posting
                        // "paused because you're using it" is noise the user caused.
                        notice.kind == IndexNoticeKind.WaitingInUse -> Unit
                        // Off, complete, idle, or the user's own pause (the set IndexNotice.visible
                        // owns): nothing to keep alive or to claim. Stopping releases the UID and
                        // removes this notification; the worker re-promotes if work returns.
                        !notice.visible -> stopSelf()
                        else ->
                            // Building (resources, number formatting, PendingIntent) and posting
                            // (notification permission, notify) are binder work plus formatting.
                            // Do both on a worker while this collector waits, so the app's last
                            // visible frames never share the main looper with index bookkeeping.
                            // The collector still serializes posts, so the shade always shows the
                            // newest notice and never an older one that finished late.
                            withContext(Dispatchers.Default) {
                                MlNotifications.post(
                                    this@IndexingForegroundService,
                                    MlNotifications.BACKGROUND_ID,
                                    MlNotifications.notice(
                                        this@IndexingForegroundService,
                                        notice,
                                    ),
                                )
                            }
                    }
                }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ bounds dataSync time. Release promptly instead of crashing the app.
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        active = false
        watcher?.cancel()
        watcher = null
        client?.disconnect()
        client = null
        scope.cancel()
        MlNotifications.cancel(this, MlNotifications.BACKGROUND_ID)
        super.onDestroy()
    }

    companion object {
        /** App exit clears an interaction gate; reserve the legal FGS start before it does. */
        fun shouldStart(progress: IndexProgress): Boolean =
            progress.total == 0 ||
                progress.phase == IndexPhase.Running ||
                (progress.phase == IndexPhase.Paused &&
                    progress.pauseReason == IndexPauseReason.InUse)

        /**
         * True while this service owns [MlNotifications.BACKGROUND_ID]. The WorkManager worker
         * reads it so the two writers never fight over the same notification.
         */
        @Volatile
        var active: Boolean = false
            private set

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, IndexingForegroundService::class.java),
                )
            }
                .onFailure {
                    // Android 12+ refuses a background FGS start; the caller must be foreground
                    // (MainActivity.onPause is the only intended caller). Log it so device
                    // qualification can tell "refused" from "not started".
                    android.util.Log.w("LumaIndex", "indexing FGS start refused", it)
                }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, IndexingForegroundService::class.java))
            }
        }
    }
}
