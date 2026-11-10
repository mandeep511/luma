package app.luma.core.data.generation

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import app.luma.core.model.GenerationResult
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/** Quiet status for the offline queue (section 4.2): low importance, with a settings shortcut. */
interface GenerationQueueNotifier {
    fun queued(count: Int, network: QueueNetwork)

    suspend fun ready(result: GenerationResult)

    fun clear()
}

/**
 * Low-importance notifications on channel `gen_queue`. The "Network settings" action opens the app
 * with [ACTION_OPEN_QUEUE_NETWORK_SETTING]; `:app` routes it to Settings > Wardrobe > Image
 * generation > Send queued previews (WIRING.md). Tapping "ready" opens the app with
 * [ACTION_OPEN_RENDER] and [EXTRA_RENDER_KEY] (screen 20).
 *
 * TODO(app): suppress the queued notification while the app is in the foreground (the in-app chip
 *   is the indicator there) once a process-lifecycle signal is available to :core:data.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class AndroidGenerationQueueNotifier(
    private val context: Context,
    private val settings: SettingsStore,
) : GenerationQueueNotifier {
    private val manager: NotificationManager? =
        context.getSystemService(NotificationManager::class.java)

    override fun queued(count: Int, network: QueueNetwork) {
        if (!canPost()) return
        ensureChannel()
        val text =
            if (network == QueueNetwork.WifiOnly) "Waits for Wi-Fi" else "Waits for a connection"
        val title = if (count == 1) "Preview queued" else "$count previews queued"
        val notification =
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_upload)
                .setContentTitle(title)
                .setContentText(text)
                .setOnlyAlertOnce(true)
                .setOngoing(false)
                .setContentIntent(appIntent(ACTION_OPEN_QUEUE_NETWORK_SETTING, null, 1))
                .addAction(
                    Notification.Action.Builder(
                            null,
                            "Network settings",
                            appIntent(ACTION_OPEN_QUEUE_NETWORK_SETTING, null, 2),
                        )
                        .build()
                )
                .build()
        manager?.notify(ID_QUEUED, notification)
    }

    override suspend fun ready(result: GenerationResult) {
        clear()
        settings.awaitLoaded()
        if (!settings.observe(SettingKeys.GenNotifyReady).value || !canPost()) return
        ensureChannel()
        val notification =
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_sys_upload_done)
                .setContentTitle("Your preview is ready")
                .setAutoCancel(true)
                .setContentIntent(appIntent(ACTION_OPEN_RENDER, result.renderKey.value, 3))
                .build()
        manager?.notify(ID_READY, notification)
    }

    override fun clear() {
        manager?.cancel(ID_QUEUED)
    }

    private fun canPost(): Boolean {
        val m = manager ?: return false
        if (!m.areNotificationsEnabled()) return false
        return Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
    }

    private fun ensureChannel() {
        val m = manager ?: return
        if (m.getNotificationChannel(CHANNEL) != null) return
        m.createNotificationChannel(
            NotificationChannel(CHANNEL, "AI previews", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
        )
    }

    private fun appIntent(action: String, renderKey: String?, requestCode: Int): PendingIntent? {
        val launch =
            context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        launch.action = action
        launch.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        if (renderKey != null) launch.putExtra(EXTRA_RENDER_KEY, renderKey)
        return PendingIntent.getActivity(
            context,
            requestCode,
            launch,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    companion object {
        const val CHANNEL = "gen_queue"
        const val ACTION_OPEN_QUEUE_NETWORK_SETTING = "app.luma.action.GEN_QUEUE_NETWORK_SETTING"
        const val ACTION_OPEN_RENDER = "app.luma.action.OPEN_RENDER"
        const val EXTRA_RENDER_KEY = "app.luma.extra.RENDER_KEY"
        private const val ID_QUEUED = 0x6E01
        private const val ID_READY = 0x6E02
    }
}
