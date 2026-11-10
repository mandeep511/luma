package app.luma.core.ml.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.luma.core.ml.R
import app.luma.core.ml.api.BulkContext
import app.luma.core.ml.api.BulkPhase
import app.luma.core.ml.api.RuntimeState
import app.luma.core.model.IndexSpace
import app.luma.core.model.WaitReason
import java.text.NumberFormat
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * "Finish now" (D2): the only foreground-service path for indexing. User-started from the
 * foreground, `mediaProcessing` on API 35+ (dataSync on 34), 6 h per 24 h. Runs in the `:ml`
 * process so the runtime itself holds FGS importance. Posts the notifications.md section 5.1
 * progress notification at most once per second and only when the visible text changes; stops
 * cleanly on completion, pause, charger/battery/thermal waits and onTimeout.
 */
class FinishNowService : Service() {
    private val host: MlHost
        get() = MlHost.get(applicationContext)

    private var token: Long = -1
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    /** (understood, total) from the visual-search coverage, the space the notification counts. */
    private fun counts(): Pair<Int, Int> {
        val c = host.runtime.coverage(IndexSpace.Visual).value
        return c.done to c.total.coerceAtLeast(1)
    }

    /** Only these change the visible text: phase, wait reason, charging, whole percent. */
    private fun textKey(s: RuntimeState): String {
        val (done, total) = counts()
        return "${s.bulkPhase}|${s.waitingFor}|${s.charging}|${done * 100L / total}"
    }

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
        ensureChannel(this)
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
                    .map { it to textKey(it) }
                    .distinctUntilChanged { a, b -> a.second == b.second }
                    .collect { (s, _) ->
                        when {
                            s.bulkPhase == BulkPhase.Complete -> finish(Ending.Finished)
                            s.bulkPhase == BulkPhase.Paused -> finish(Ending.Paused)
                            // A transient power/thermal wait must not cancel an in-flight model
                            // load or a quantum. Keep the window and say why it is waiting.
                            else -> {
                                val now = System.currentTimeMillis()
                                if (now - lastPost >= 1_000) {
                                    lastPost = now
                                    notify(NOTIFICATION_ID, progress(s))
                                }
                            }
                        }
                    }
            }
    }

    /** API 35: the 6 h mediaProcessing budget is spent. Stop cleanly, say when it continues. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        finish(Ending.Waiting(WaitReason.Charger))
    }

    private sealed interface Ending {
        data object Finished : Ending

        data object Paused : Ending

        data class Waiting(val reason: WaitReason?) : Ending
    }

    private fun finish(ending: Ending) {
        val s = host.runtime.state.value
        val wasFirstIndex = !s.firstIndexDone || ending == Ending.Finished
        watcher?.cancel()
        watcher = null
        if (token >= 0) {
            val t = token
            token = -1
            host.scope.launch { host.runtime.closeBulkWindow(t) }
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
        val (done, total) = counts()
        val n = NumberFormat.getIntegerInstance()
        val (title, text, public) =
            when (ending) {
                Ending.Finished ->
                    if (wasFirstIndex)
                        Triple(
                            getString(R.string.ml_finished_title),
                            getString(R.string.ml_finished_text, n.format(total)),
                            R.string.ml_public_finished,
                        )
                    else return
                Ending.Paused ->
                    Triple(
                        getString(R.string.ml_paused_title),
                        getString(R.string.ml_paused_text, n.format(done), n.format(total)),
                        R.string.ml_public_paused,
                    )
                is Ending.Waiting ->
                    if (ending.reason == WaitReason.Thermal) {
                        Triple(
                            getString(R.string.ml_thermal_title),
                            getString(R.string.ml_thermal_text, n.format(done), n.format(total)),
                            R.string.ml_public_waiting,
                        )
                    } else {
                        Triple(
                            getString(R.string.ml_waiting_charger_title),
                            getString(R.string.ml_waiting_text, n.format(done), n.format(total)),
                            R.string.ml_public_waiting,
                        )
                    }
            }
        notify(STATUS_ID, status(title, text, public))
    }

    private fun notify(id: Int, n: Notification) {
        if (
            Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(
                    this,
                    android.Manifest.permission.POST_NOTIFICATIONS,
                ) != android.content.pm.PackageManager.PERMISSION_GRANTED
        )
            return
        NotificationManagerCompat.from(this).notify(id, n)
    }

    private fun progress(s: RuntimeState): Notification {
        val (done, total) = counts()
        val n = NumberFormat.getIntegerInstance()
        val text =
            if (!s.firstIndexDone || s.charging)
                getString(R.string.ml_understanding_text_charging, n.format(done), n.format(total))
            else
                getString(
                    R.string.ml_understanding_text_battery,
                    n.format(done),
                    n.format(total),
                    BATTERY_THRESHOLD,
                )
        val pause =
            PendingIntent.getService(
                this,
                1,
                Intent(this, FinishNowService::class.java).setAction(ACTION_PAUSE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val public =
            NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_ml_understanding)
                .setContentTitle(getString(R.string.ml_understanding_title))
                .setContentText(getString(R.string.ml_understanding_public_text))
                .build()
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_ml_understanding)
            .setContentTitle(getString(R.string.ml_understanding_title))
            .setContentText(text)
            .setProgress(total, done, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.ml_action_pause), pause)
            .setContentIntent(launchIntent())
            .build()
    }

    private fun status(title: String, text: String, publicText: Int): Notification {
        val public =
            NotificationCompat.Builder(this, CHANNEL)
                .setSmallIcon(R.drawable.ic_ml_understanding)
                .setContentTitle(getString(R.string.ml_public_name))
                .setContentText(getString(publicText))
                .build()
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_ml_understanding)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setTimeoutAfter(2 * 3_600_000L)
            .setContentIntent(launchIntent())
            .build()
    }

    /**
     * Tap target: the app's launch intent (deep link `gallery://settings/understanding` is TODO).
     */
    private fun launchIntent(): PendingIntent? =
        packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }

    companion object {
        const val ACTION_START = "app.luma.core.ml.FINISH_NOW"
        const val ACTION_PAUSE = "app.luma.core.ml.FINISH_NOW_PAUSE"
        private const val CHANNEL = "understanding"
        private const val NOTIFICATION_ID = 0x4c55_0001
        private const val STATUS_ID = 0x4c55_0002
        // TODO(wiring): read the user's threshold (Settings > Photo understanding).
        private const val BATTERY_THRESHOLD = 50
        private val STOPPING =
            setOf(
                WaitReason.Charger,
                WaitReason.BatteryLow,
                WaitReason.PowerSaver,
                WaitReason.Thermal,
            )

        /** Starts Finish now. Must be called while the app is in the foreground (FGS rules). */
        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, FinishNowService::class.java).setAction(ACTION_START),
            )
        }

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) != null) return
            nm.createNotificationChannel(
                NotificationChannel(
                        CHANNEL,
                        context.getString(R.string.ml_channel_understanding),
                        NotificationManager.IMPORTANCE_LOW,
                    )
                    .apply {
                        description =
                            context.getString(R.string.ml_channel_understanding_description)
                        setShowBadge(false)
                    }
            )
        }
    }
}
