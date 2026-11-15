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
import app.luma.core.model.IndexSpace
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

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
 * an hour claiming work that was not running. It now samples the same runtime state and Visual
 * coverage the worker uses and resolves the same pure [IndexNotice] table, so the text is always
 * the next real condition (charger, battery floor, thermal, saver, paused, complete).
 *
 * It is started from `onPause` (the app is still foreground there, which is what makes the FGS
 * start legal on Android 12+) and stopped when the app returns or the index completes.
 */
class IndexingForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var client: MlClient? = null
    private var watcher: Job? = null
    private var firstIndexDoneAtStart: Boolean? = null
    private var postedTerminal = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!MlNotifications.canPost(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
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
                    if (firstIndexDoneAtStart == null) {
                        firstIndexDoneAtStart = client.state.value.firstIndexDone
                    }
                    when (notice.kind) {
                        // Consent is off: there is nothing to keep alive or to claim.
                        IndexNoticeKind.Off -> stopSelf()
                        IndexNoticeKind.Complete,
                        IndexNoticeKind.Resolved -> completeFirstIndex(notice)
                        else ->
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

    /**
     * The first full index just finished while the app was hidden. That is the one completion worth
     * a dismissible status; a routine top-up should not leave "all photos understood" behind.
     */
    private fun completeFirstIndex(notice: IndexNotice): Boolean {
        val state = client?.state?.value ?: return false
        val wasDone = firstIndexDoneAtStart ?: state.firstIndexDone
        if (!wasDone && state.firstIndexDone) {
            MlNotifications.post(
                this,
                MlNotifications.STATUS_ID,
                MlNotifications.status(this, notice),
            )
            postedTerminal = true
        }
        // Nothing left: stop holding the UID. A routine top-up leaves no completion status.
        stopSelf()
        return true
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        active = false
        watcher?.cancel()
        watcher = null
        client?.disconnect()
        client = null
        scope.cancel()
        if (!postedTerminal) {
            MlNotifications.cancel(this, MlNotifications.BACKGROUND_ID)
        }
        super.onDestroy()
    }

    companion object {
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
