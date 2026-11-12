package app.luma.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import app.luma.core.ml.client.AssetRefResolver
import app.luma.core.ml.client.MlClient
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.work.IndexScheduler
import app.luma.core.ml.work.IndexWorker
import app.luma.core.ml.work.ModelDownloadWorker
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.preferences.SettingKeys
import java.io.File
import kotlinx.coroutines.launch

/**
 * Debug-only entry point for the real indexing path, used by device qualification and automation.
 * It is contributed by the `debug` source set only, so release builds never expose it.
 */
class DebugIndexReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as LumaApplication
        Log.i("LumaIndex", "debug receive ${intent.action}")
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
            ACTION_DOWNLOAD -> {
                val pack = intent.getStringExtra("pack") ?: return
                ModelDownloadWorker.enqueue(context, pack, allowMetered = true)
                Log.i("LumaIndex", "debug download pack=$pack")
            }
            ACTION_SET_AI -> {
                app.onboardingScope.launch {
                    try {
                        val store = app.graph.settingsStore
                        if (intent.getBooleanExtra("purge_faces", false)) {
                            app.graph.peopleRepository.setConsent(
                                FaceGroupingConsent.Declined,
                                purge = true,
                            )
                        }
                        if (intent.hasExtra("understanding"))
                            store.set(
                                SettingKeys.AiUnderstandEnabled,
                                intent.getBooleanExtra("understanding", false),
                            )
                        if (intent.hasExtra("read_text"))
                            store.set(
                                SettingKeys.AiReadText,
                                intent.getBooleanExtra("read_text", false),
                            )
                        if (intent.hasExtra("faces")) {
                            val on = intent.getBooleanExtra("faces", false)
                            store.set(SettingKeys.AiFaces, on)
                            app.graph.peopleRepository.setConsent(
                                if (on) FaceGroupingConsent.Granted
                                else FaceGroupingConsent.Declined
                            )
                        }
                        // Planning walks the whole library over binder; it must never be awaited
                        // inside a broadcast receiver (that ANR killed the process and the worker).
                        Log.i("LumaIndex", "debug ai settings applied")
                        app.graph.mlGateway.enqueueLibraryIndex()
                        Log.i("LumaIndex", "debug plan enqueued")
                    } catch (t: Throwable) {
                        Log.e("LumaIndex", "debug ai settings failed", t)
                    }
                }
            }
            ACTION_PLAN -> {
                app.onboardingScope.launch {
                    try {
                        app.graph.mlGateway.enqueueLibraryIndex()
                        Log.i("LumaIndex", "debug library plan enqueued")
                    } catch (t: Throwable) {
                        Log.e("LumaIndex", "debug library plan failed", t)
                    }
                }
            }
            ACTION_RESET_PACK -> {
                val packId = intent.getStringExtra("pack") ?: return
                val pending = goAsync()
                app.onboardingScope.launch {
                    try {
                        val pack = ModelCatalog.packs.firstOrNull { it.id == packId }
                        if (pack == null) {
                            Log.w("LumaIndex", "debug reset pack unknown=$packId")
                            return@launch
                        }
                        val deleted =
                            ModelPackManager(File(context.filesDir, "models")).delete(pack)
                        val client = MlClient(context, AssetRefResolver.None)
                        client.connect()
                        try {
                            client.refreshModels()
                        } finally {
                            client.disconnect()
                        }
                        Log.i("LumaIndex", "debug reset pack=$packId deleted=$deleted refreshed")
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_FINISH_NOW = "app.luma.debug.FINISH_NOW"
        const val ACTION_STATE = "app.luma.debug.INDEX_STATE"
        const val ACTION_WORKER = "app.luma.debug.INDEX_WORKER"
        const val ACTION_BACKGROUND = "app.luma.debug.INDEX_BACKGROUND"
        const val ACTION_DOWNLOAD = "app.luma.debug.DOWNLOAD_PACK"
        const val ACTION_SET_AI = "app.luma.debug.SET_AI"
        const val ACTION_PLAN = "app.luma.debug.INDEX_PLAN"
        const val ACTION_RESET_PACK = "app.luma.debug.RESET_PACK"
    }
}
