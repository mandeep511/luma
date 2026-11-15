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
import app.luma.core.ml.notice.IndexNotice
import app.luma.core.ml.notice.IndexNoticeBody
import app.luma.core.ml.notice.IndexNoticeProgress
import app.luma.core.ml.notice.IndexNoticePublic
import app.luma.core.ml.notice.IndexNoticeTitle
import app.luma.core.ml.work.IndexScheduler
import java.text.NumberFormat
import java.util.Locale

/**
 * One identity for the photo-understanding channel. "Finish now" owns a foreground service
 * notification; quiet WorkManager indexing posts its own progress notification on the same channel
 * while the UI is not visible. Distinct IDs mean the worker can never remove the service's
 * notification (and vice versa).
 *
 * Copy is never assembled here: [IndexNotice] already encodes what the runtime and the user's
 * policy make true next. This object only resolves that notice into resources and keeps the channel
 * quiet, low-importance and determinate exactly when the ledger has a real fraction.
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
     * Ongoing progress: low importance, silent, never a heads-up. Determinate only for a real
     * `done/total`; an unknown denominator stays indeterminate instead of inventing a percentage.
     */
    fun notice(context: Context, notice: IndexNotice): Notification =
        build(context, notice, ongoing = true)

    /** A finished/paused/waiting status that may be dismissed; still low importance and silent. */
    fun status(context: Context, notice: IndexNotice): Notification =
        build(context, notice, ongoing = false)

    private fun build(context: Context, notice: IndexNotice, ongoing: Boolean): Notification {
        val public =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_ml_understanding)
                .setContentTitle(context.getString(R.string.ml_public_name))
                .setContentText(publicText(context, notice.public))
                .build()
        val text = body(context, notice)
        val builder =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_ml_understanding)
                .setContentTitle(title(context, notice.title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setOngoing(ongoing)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setContentIntent(launchIntent(context))
        when (val progress = notice.progress) {
            is IndexNoticeProgress.Determinate ->
                builder.setProgress(progress.total, progress.done, false)
            IndexNoticeProgress.Indeterminate -> builder.setProgress(0, 0, true)
            IndexNoticeProgress.None -> Unit
        }
        if (ongoing) {
            builder
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                // A worker can be killed without unwinding; never leave a stale claim behind.
                .setTimeoutAfter(30 * 60_000L)
        } else {
            builder.setCategory(NotificationCompat.CATEGORY_STATUS).setTimeoutAfter(2 * 3_600_000L)
        }
        return builder.build()
    }

    private fun title(context: Context, title: IndexNoticeTitle): String =
        context.getString(
            when (title) {
                IndexNoticeTitle.Understanding -> R.string.ml_understanding_title
                IndexNoticeTitle.FinishingNow -> R.string.ml_finishing_now_title
                IndexNoticeTitle.WaitingCharger -> R.string.ml_waiting_charger_title
                IndexNoticeTitle.WaitingBattery -> R.string.ml_waiting_battery_title
                IndexNoticeTitle.CoolingDown -> R.string.ml_thermal_title
                IndexNoticeTitle.WaitingSaver -> R.string.ml_waiting_saver_title
                IndexNoticeTitle.WaitingSpace -> R.string.ml_waiting_space_title
                IndexNoticeTitle.WaitingInUse -> R.string.ml_waiting_in_use_title
                IndexNoticeTitle.Paused -> R.string.ml_paused_title
                IndexNoticeTitle.Stopped -> R.string.ml_stopped_title
                IndexNoticeTitle.Complete -> R.string.ml_finished_title
                IndexNoticeTitle.UpToDate -> R.string.ml_up_to_date_title
                IndexNoticeTitle.Off -> R.string.ml_off_title
                IndexNoticeTitle.ModelMissing -> R.string.ml_model_missing_title
                IndexNoticeTitle.Preparing -> R.string.ml_preparing_title
            }
        )

    private fun body(context: Context, notice: IndexNotice): String {
        val args = notice.text.args
        val n = numberFormat(context)
        fun count(index: Int): String = n.format(args[index])
        fun percent(index: Int): String = n.format(args[index])
        return when (notice.text.body) {
            IndexNoticeBody.RunningFirstPass ->
                context.getString(R.string.ml_body_running_first_pass, count(0), count(1))
            IndexNoticeBody.RunningChargingOnly ->
                context.getString(R.string.ml_body_running_charging_only, count(0), count(1))
            IndexNoticeBody.RunningCharging ->
                context.getString(
                    R.string.ml_body_running_charging,
                    count(0),
                    count(1),
                    percent(2),
                )
            IndexNoticeBody.RunningOnBattery ->
                context.getString(
                    R.string.ml_body_running_battery,
                    count(0),
                    count(1),
                    percent(2),
                )
            IndexNoticeBody.RunningUnknown ->
                context.getString(R.string.ml_body_running, count(0), count(1))
            IndexNoticeBody.Working -> context.getString(R.string.ml_body_working)
            IndexNoticeBody.WaitingFirstPassCharger ->
                context.getString(R.string.ml_body_waiting_first_pass, count(0), count(1))
            IndexNoticeBody.WaitingFirstPassChargerNoCount ->
                context.getString(R.string.ml_body_waiting_first_pass_no_count)
            IndexNoticeBody.WaitingChargerOnly ->
                context.getString(R.string.ml_body_waiting_charger_only, count(0), count(1))
            IndexNoticeBody.WaitingChargerOnlyNoCount ->
                context.getString(R.string.ml_body_waiting_charger_only_no_count)
            IndexNoticeBody.WaitingCharger ->
                context.getString(R.string.ml_body_waiting_charger, count(0), count(1))
            IndexNoticeBody.WaitingChargerNoCount ->
                context.getString(R.string.ml_body_waiting_charger_no_count)
            IndexNoticeBody.WaitingBattery ->
                context.getString(
                    R.string.ml_body_waiting_battery,
                    count(0),
                    count(1),
                    percent(2),
                    percent(3),
                )
            IndexNoticeBody.WaitingBatteryUnknown ->
                context.getString(
                    R.string.ml_body_waiting_battery_unknown,
                    count(0),
                    count(1),
                    percent(2),
                )
            IndexNoticeBody.WaitingBatteryNoCount ->
                context.getString(R.string.ml_body_waiting_battery_no_count, percent(0))
            IndexNoticeBody.WaitingThermal ->
                context.getString(R.string.ml_body_waiting_thermal, count(0), count(1))
            IndexNoticeBody.WaitingThermalNoCount ->
                context.getString(R.string.ml_body_waiting_thermal_no_count)
            IndexNoticeBody.WaitingPowerSaver ->
                context.getString(R.string.ml_body_waiting_saver, count(0), count(1))
            IndexNoticeBody.WaitingPowerSaverNoCount ->
                context.getString(R.string.ml_body_waiting_saver_no_count)
            IndexNoticeBody.WaitingStorage ->
                context.getString(R.string.ml_body_waiting_storage, count(0), count(1))
            IndexNoticeBody.WaitingStorageNoCount ->
                context.getString(R.string.ml_body_waiting_storage_no_count)
            IndexNoticeBody.WaitingDeviceInUse ->
                context.getString(R.string.ml_body_waiting_in_use, count(0), count(1))
            IndexNoticeBody.WaitingDeviceInUseNoCount ->
                context.getString(R.string.ml_body_waiting_in_use_no_count)
            IndexNoticeBody.Paused -> context.getString(R.string.ml_paused_text, count(0), count(1))
            IndexNoticeBody.PausedNoCount -> context.getString(R.string.ml_paused_no_count)
            IndexNoticeBody.Complete ->
                context.resources.getQuantityString(
                    R.plurals.ml_body_complete,
                    args.firstOrNull() ?: 0,
                    count(0),
                )
            IndexNoticeBody.Off -> context.getString(R.string.ml_body_off)
            IndexNoticeBody.ModelMissing -> context.getString(R.string.ml_body_model_missing)
            IndexNoticeBody.Preparing -> context.getString(R.string.ml_understanding_preparing)
            IndexNoticeBody.Idle -> context.getString(R.string.ml_body_idle)
            IndexNoticeBody.Resolved ->
                context.getString(R.string.ml_body_resolved, count(0), count(1))
            IndexNoticeBody.Stopped ->
                if (args.size >= 2) context.getString(R.string.ml_body_stopped, count(0), count(1))
                else context.getString(R.string.ml_body_stopped_no_count)
        }
    }

    private fun publicText(context: Context, public: IndexNoticePublic): String =
        context.getString(
            when (public) {
                IndexNoticePublic.InProgress -> R.string.ml_public_text
                IndexNoticePublic.Waiting -> R.string.ml_public_waiting
                IndexNoticePublic.Paused -> R.string.ml_public_paused
                IndexNoticePublic.Finished -> R.string.ml_public_finished
                IndexNoticePublic.Off -> R.string.ml_public_off
            }
        )

    private fun numberFormat(context: Context): NumberFormat {
        val locales = context.resources.configuration.locales
        val locale = if (locales.isEmpty) Locale.getDefault() else locales.get(0)
        return NumberFormat.getIntegerInstance(locale)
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
