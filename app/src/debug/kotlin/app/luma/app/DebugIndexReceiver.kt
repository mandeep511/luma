package app.luma.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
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
        }
    }

    companion object {
        const val ACTION_FINISH_NOW = "app.luma.debug.FINISH_NOW"
        const val ACTION_STATE = "app.luma.debug.INDEX_STATE"
    }
}
