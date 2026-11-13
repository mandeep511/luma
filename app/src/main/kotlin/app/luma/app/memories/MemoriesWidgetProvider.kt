package app.luma.app.memories

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.RemoteViews
import app.luma.app.LumaApplication
import app.luma.app.MainActivity
import app.luma.app.R
import app.luma.core.imageloading.LoadPriority
import app.luma.core.imageloading.ThumbnailKey
import app.luma.core.imageloading.ThumbnailRequest
import app.luma.core.imageloading.ThumbnailResult
import app.luma.core.ml.work.IndexScheduler
import app.luma.core.model.MemoriesState
import app.luma.core.model.MemoryCard
import app.luma.core.model.MemoryType
import app.luma.feature.memories.state.MemoryCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A home-screen memory: the cover and the date, or the honest "No memory today." It never declares
 * the keyguard category, so it does not appear on the lock screen; the label is "Memory" and never
 * a person's name. Refreshes daily and on update, not on a timer.
 */
class MemoriesWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val pending = goAsync()
        val app = context.applicationContext as? LumaApplication
        if (app == null) {
            pending.finish()
            return
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val repository = app.graph.memoriesRepository
                // A bounded refresh keeps a cold widget honest without holding the update open.
                withTimeoutOrNull(8_000) { repository.materialize() }
                val feed = repository.observeFeed().first()
                val card =
                    feed.cards.firstOrNull {
                        it.type == MemoryType.OnThisDay && !it.approximateDate
                    }
                val views = build(context, feed.state, card)
                val manager = AppWidgetManager.getInstance(context)
                for (id in appWidgetIds) manager.updateAppWidget(id, views)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun build(
        context: Context,
        state: MemoriesState,
        card: MemoryCard?,
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_memories)
        val open =
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java)
                    .putExtra(IndexScheduler.EXTRA_DESTINATION, "memories")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        views.setOnClickPendingIntent(R.id.widget_root, open)
        if (card == null) {
            views.setTextViewText(R.id.widget_kicker, "Memories")
            views.setTextViewText(
                R.id.widget_title,
                if (state == MemoriesState.NotReady) "Reading today's photos…"
                else "No memory today.",
            )
            views.setTextViewText(
                R.id.widget_meta,
                if (state == MemoriesState.NotReady) "Tap to open Memories."
                else "Tap to open Memories.",
            )
            views.setViewVisibility(R.id.widget_cover, android.view.View.GONE)
            return views
        }
        val copy = MemoryCopy.card(card)
        views.setTextViewText(R.id.widget_kicker, copy.kickerLabel)
        views.setTextViewText(R.id.widget_title, copy.title)
        views.setTextViewText(R.id.widget_meta, copy.meta)
        val cover = loadCover(context, card)
        if (cover != null) {
            views.setImageViewBitmap(R.id.widget_cover, cover)
            views.setViewVisibility(R.id.widget_cover, android.view.View.VISIBLE)
        } else {
            views.setViewVisibility(R.id.widget_cover, android.view.View.GONE)
        }
        return views
    }

    private suspend fun loadCover(context: Context, card: MemoryCard): Bitmap? {
        val app = context.applicationContext as? LumaApplication ?: return null
        val mediaId = card.coverMediaId ?: return null
        val request =
            ThumbnailRequest(
                ThumbnailKey(mediaId, card.coverRevision, card.coverRotationDegrees),
                card.coverUri.orEmpty(),
                512,
                384,
                LoadPriority.Prefetch,
            )
        return when (val result = app.graph.thumbnailPipeline.load(request)) {
            is ThumbnailResult.Ready -> result.bitmap
            is ThumbnailResult.Failed -> null
        }
    }
}

/** Keeps the widget current after a picker/photo change without opening the app. */
fun requestMemoriesWidgetUpdate(context: Context) {
    val manager = AppWidgetManager.getInstance(context)
    val ids = manager.getAppWidgetIds(ComponentName(context, MemoriesWidgetProvider::class.java))
    if (ids.isEmpty()) return
    context.sendBroadcast(
        Intent(context, MemoriesWidgetProvider::class.java)
            .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
    )
}
