package app.luma.app.ai

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.WorkManager
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.work.ModelDownloadWorker
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** SearchPack only. Pinned model verification and WorkManager's durable DB stay off Main. */
class WorkManagerSearchDownload(
    context: Context,
    private val workManager: WorkManager? = null,
) : SearchDownloadTransport {
    private val appContext = context.applicationContext

    // Both are created on the IO lane; the transport is constructed from application startup.
    private val models by lazy { ModelPackManager(File(appContext.filesDir, "models")) }
    private val workManagerOrGet: WorkManager
        get() = workManager ?: WorkManager.getInstance(appContext)

    override suspend fun ensureQueued(allowMobileData: Boolean) =
        withContext(Dispatchers.IO) {
            if (models.isVerified(ModelCatalog.SearchPack)) return@withContext
            val network = if (allowMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
            val wm = workManagerOrGet
            val active =
                wm.getWorkInfosForUniqueWork(UNIQUE_WORK).get().filter {
                    !it.state.isFinished
                }
            // KEEP preserves existing progress, except when the user deliberately changes policy.
            if (active.any { it.constraints.requiredNetworkType != network }) {
                wm.cancelUniqueWork(UNIQUE_WORK).result.get()
            }
            wm.enqueueUniqueWork(
                    UNIQUE_WORK,
                    ExistingWorkPolicy.KEEP,
                    ModelDownloadWorker.request("search", allowMobileData),
                )
                .result
                .get()
            Unit
        }

    override suspend fun cancel() =
        withContext(Dispatchers.IO) {
            workManagerOrGet.cancelUniqueWork(UNIQUE_WORK).result.get()
            Unit
        }

    companion object {
        const val UNIQUE_WORK = "luma-model-search"
    }
}
