package app.luma.feature.memories.reminders

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import app.luma.core.data.api.MemoriesRepository
import app.luma.core.model.MemoriesState
import app.luma.core.model.MemoryNotification
import app.luma.core.model.MemoryType
import app.luma.feature.memories.R
import app.luma.feature.memories.state.MemoriesReminderSettings
import app.luma.feature.memories.state.MemoryCopy
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.first

/**
 * The one quiet surface outside the app. Opt-in, LOW importance, no sound, no vibration, no badge,
 * private on the lock screen, anniversary only. Nothing here runs until the user turns it on; the
 * channel is created at that moment, never at first launch.
 *
 * The tap is a broadcast in `:app`, which re-resolves the story (it may have been hidden since the
 * post), cancels the notification and opens the page or the story. That keeps the privacy decision
 * at tap time, not at post time.
 */
object MemoriesNotifier {
    const val CHANNEL_ID: String = "memories"

    private const val QUIET_FROM_HOUR = 9
    private const val QUIET_TO_HOUR = 20
    private const val WEEK_MILLIS = 7L * 24 * 60 * 60 * 1000
    private const val DAY_MILLIS = 24L * 60 * 60 * 1000
    private const val MEMORIES_URI = "gallery://memories/story/"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(CHANNEL_ID, "Memories", NotificationManager.IMPORTANCE_LOW).apply {
                description = "One memory a week, at most. It never makes a sound."
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
        manager.createNotificationChannel(channel)
    }

    /** Posts at most one anniversary a week, inside the quiet window. Returns true if posted. */
    suspend fun postAnniversary(
        context: Context,
        repository: MemoriesRepository,
        nowMillis: Long = System.currentTimeMillis(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (!canPost(context)) return false
        val hour = Instant.ofEpochMilli(nowMillis).atZone(zone).hour
        if (hour < QUIET_FROM_HOUR || hour >= QUIET_TO_HOUR) return false

        val settings = MemoriesReminderSettings(context.applicationContext)
        if (!settings.isEnabled()) return false
        if (nowMillis - settings.lastPostedAt() < WEEK_MILLIS - DAY_MILLIS) return false

        val feed = repository.observeFeed().first()
        if (feed.state != MemoriesState.Ready) return false
        val card =
            feed.cards.firstOrNull {
                it.type == MemoryType.OnThisDay && !it.approximateDate
            } ?: return false
        val resolved = repository.resolveNotification(card.id)
        if (resolved !is MemoryNotification.Ready) return false

        ensureChannel(context)
        val copy = MemoryCopy.card(card)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        manager.notify(card.id.value.hashCode(), build(context, resolved, copy.title))
        settings.markPosted(card.id.value, nowMillis)
        return true
    }

    fun cancel(context: Context, storyId: String) {
        context.getSystemService(NotificationManager::class.java)?.cancel(storyId.hashCode())
    }

    fun cancelAll(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancelAll()
    }

    private fun build(
        context: Context,
        ready: MemoryNotification.Ready,
        date: String,
    ): Notification {
        val count = ready.card.itemCount
        val text = if (count == 1) "1 photo from $date." else "$count photos from $date."
        val open =
            PendingIntent.getActivity(
                context,
                0,
                Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse(MEMORIES_URI + Uri.encode(ready.card.id.value)),
                    )
                    .setPackage(context.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val publicVersion =
            Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_memories_notification)
                .setContentTitle(ready.neutralTitle)
                .setContentText("Tap to look.")
                .setContentIntent(open)
                .setShowWhen(false)
                .build()
        return Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_memories_notification)
            .setContentTitle(ready.neutralTitle)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setWhen(0)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setCategory(Notification.CATEGORY_RECOMMENDATION)
            .setPriority(Notification.PRIORITY_LOW)
            .setTimeoutAfter(DAY_MILLIS)
            .setPublicVersion(publicVersion)
            .build()
    }

    private fun canPost(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return context
                .getSystemService(NotificationManager::class.java)
                ?.areNotificationsEnabled() != false
        }
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }
}
