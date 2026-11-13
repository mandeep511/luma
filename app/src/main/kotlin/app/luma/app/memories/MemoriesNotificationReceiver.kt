package app.luma.app.memories

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.luma.app.LumaApplication
import app.luma.app.MainActivity
import app.luma.core.ml.work.IndexScheduler
import app.luma.core.model.MemoryId
import app.luma.core.model.MemoryNotification
import app.luma.feature.memories.reminders.MemoriesNotifier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Notification tap. Re-resolves at tap time: a story can be hidden between post and tap, so the
 * notification is removed and the neutral page is opened instead. The title and cover are never
 * reused from the posted notification.
 */
class MemoriesNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val storyId = intent.getStringExtra(MemoriesNotifier.EXTRA_STORY_ID) ?: return
        val pending = goAsync()
        val app = context.applicationContext as? LumaApplication
        val manager = context.getSystemService(NotificationManager::class.java)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val resolved =
                    app?.graph?.memoriesRepository?.resolveNotification(MemoryId(storyId))
                val destination =
                    if (resolved is MemoryNotification.Ready) "memories:$storyId" else "memories"
                context.startActivity(
                    Intent(context, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        .putExtra(IndexScheduler.EXTRA_DESTINATION, destination)
                )
                manager?.cancel(storyId.hashCode())
            } finally {
                pending.finish()
            }
        }
    }
}
