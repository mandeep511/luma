package app.luma.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import app.luma.core.ml.work.IndexScheduler
import app.luma.core.ml.work.IndexWorker
import kotlinx.coroutines.launch

/**
 * Debug-only entry point for the real indexing path, used by device qualification and automation.
 * It is contributed by the `debug` source set only, so release builds never expose it.
 */
class DebugIndexReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as LumaApplication
        when (intent.action) {
            ACTION_FINISH_NOW -> {
                val pending = goAsync()
                app.onboardingScope.launch {
                    try {
                        val result = app.graph.indexingControl.finishNow()
                        Log.i("LumaIndex", "debug finishNow -> $result")
                    } catch (t: Throwable) {
                        Log.e("LumaIndex", "debug finishNow failed", t)
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_STATE -> {
                val status = app.graph.indexingStatus.status.value
                Log.i(
                    "LumaIndex",
                    "debug status phase=${status.phase} wait=${status.waitingFor} " +
                        "spaces=${status.spaces} percent=${status.percent}",
                )
            }
            ACTION_WORKER -> {
                IndexScheduler.indexFreshCapture(context)
                Log.i("LumaIndex", "debug index worker enqueued")
            }
            ACTION_BACKGROUND -> {
                WorkManager.getInstance(context)
                    .enqueueUniqueWork(
                        "luma-debug-background-index",
                        ExistingWorkPolicy.REPLACE,
                        OneTimeWorkRequestBuilder<IndexWorker>().build(),
                    )
                Log.i("LumaIndex", "debug background index enqueued")
            }
        }
    }

    companion object {
        const val ACTION_FINISH_NOW = "app.luma.debug.FINISH_NOW"
        const val ACTION_STATE = "app.luma.debug.INDEX_STATE"
        const val ACTION_WORKER = "app.luma.debug.INDEX_WORKER"
        const val ACTION_BACKGROUND = "app.luma.debug.INDEX_BACKGROUND"
    }
}
