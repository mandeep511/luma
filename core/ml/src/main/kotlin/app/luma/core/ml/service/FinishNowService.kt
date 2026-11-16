package app.luma.core.ml.service

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.BulkPhase
import app.luma.core.ml.api.RuntimeState
import app.luma.core.ml.notice.IndexNoticeKind
import app.luma.core.model.IndexSpace
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * "Finish now" (D2): the only foreground-service path for indexing. User-started from the
 * foreground, `mediaProcessing` on API 35+ (dataSync on 34), 6 h per 24 h. Runs in the `:ml`
 * process so the runtime itself holds FGS importance. Posts the notifications.md section 5.1
 * progress notification at most once per second and only when the visible notice changes; stops
 * cleanly on completion, pause and onTimeout.
 *
 * The visible copy comes from the same pure [app.luma.core.ml.notice.indexNotice] table as the
 * quiet worker and the app-process keeper: a charging-only pause says charging-only, a battery wait
 * names the user's floor, and a quota stop never claims it resumes by itself.
 */
class FinishNowService : Service() {
    private val host: MlHost
        get() = MlHost.get(applicationContext)

    private var token: Long = -1
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * The Visual space's runtime coverage, used only for model presence and the durable pending
     * count. The visible numbers come from the app process's [IndexProgressFeed], which this
     * `:ml`-process service cannot see: it therefore says what is happening without a count rather
     * than printing the ledger's per-run counter.
     */
    private fun coverage(): app.luma.core.ml.api.Coverage =
        host.runtime.coverage(IndexSpace.Visual).value

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> {
                runBlocking { host.runtime.setBulkPaused(true) }
                finish(Ending.Paused)
                return START_NOT_STICKY
            }
            else -> start()
        }
        return START_NOT_STICKY
    }

    private fun start() {
        MlNotifications.ensureChannel(this)
        // Let the platform use the service's manifest-declared types
        // (`mediaProcessing|dataSync`). Passing an explicit bit here was rejected on API 37 as
        // "type none" even though the manifest declared it, which crashed "Finish now".
        val type =
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_MANIFEST else 0
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            progress(host.runtime.state.value),
            type,
        )
        if (watcher != null) return
        watcher =
            host.scope.launch {
                host.ready.await()
                host.runtime.setBulkPaused(false)
                token = host.runtime.openBulkWindow(BulkContext.FinishNow)
                var lastPost = 0L
                host.runtime.state
                    .map { progressNotice(it) }
                    .distinctUntilChanged()
                    .collect { notice ->
                        when (notice.kind) {
                            IndexNoticeKind.Complete,
                            IndexNoticeKind.Idle -> finish(Ending.Finished)
                            // A user pause ends the run. A power/thermal wait keeps the window and
                            // says why it is waiting; those are `Waiting*`, not `Paused`.
                            IndexNoticeKind.Paused -> finish(Ending.Paused)
                            else -> {
                                val now = System.currentTimeMillis()
                                if (now - lastPost >= 1_000) {
                                    lastPost = now
                                    notify(
                                        NOTIFICATION_ID,
                                        MlNotifications.notice(
                                            this@FinishNowService,
                                            notice,
                                        ),
                                    )
                                }
                            }
                        }
                    }
            }
    }

    /**
     * API 35: the 6 h mediaProcessing budget is spent. Stop cleanly and say it will not restart.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        finish(Ending.Stopped)
    }

    private sealed interface Ending {
        data object Finished : Ending

        data object Paused : Ending

        data object Stopped : Ending
    }

    private fun finish(ending: Ending) {
        val state = host.runtime.state.value
        watcher?.cancel()
        watcher = null
        if (token >= 0) {
            val t = token
            token = -1
            host.scope.launch { host.runtime.closeBulkWindow(t) }
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        val notice =
            when (ending) {
                Ending.Finished ->
                    runtimeNotice(
                        state.copy(bulkPhase = BulkPhase.Complete, waitingFor = null),
                        coverage(),
                        finishNow = true,
                    )
                Ending.Paused ->
                    runtimeNotice(
                        state.copy(bulkPhase = BulkPhase.Paused, waitingFor = null),
                        coverage(),
                        finishNow = true,
                    )
                Ending.Stopped -> runtimeNotice(state, coverage(), finishNow = true, stopped = true)
            }
        notify(STATUS_ID, MlNotifications.status(this, notice))
    }

    private fun notify(id: Int, n: Notification) {
        MlNotifications.post(this, id, n)
    }

    private fun progressNotice(state: RuntimeState) =
        runtimeNotice(state, coverage(), finishNow = true)

    private fun progress(state: RuntimeState): Notification =
        MlNotifications.notice(this, progressNotice(state))

    companion object {
        const val ACTION_START = "app.luma.core.ml.FINISH_NOW"
        const val ACTION_PAUSE = "app.luma.core.ml.FINISH_NOW_PAUSE"
        private const val CHANNEL = MlNotifications.CHANNEL
        private const val NOTIFICATION_ID = MlNotifications.FINISH_NOW_ID
        private const val STATUS_ID = MlNotifications.STATUS_ID

        /** Starts Finish now. Must be called while the app is in the foreground (FGS rules). */
        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, FinishNowService::class.java).setAction(ACTION_START),
            )
        }

        fun ensureChannel(context: Context) = MlNotifications.ensureChannel(context)
    }
}
