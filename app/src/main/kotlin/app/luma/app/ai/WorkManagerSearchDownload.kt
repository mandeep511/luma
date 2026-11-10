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
    private val workManager: WorkManager = WorkManager.getInstance(context),
) : SearchDownloadTransport {
    private val models = ModelPackManager(File(context.applicationContext.filesDir, "models"))

    override suspend fun ensureQueued(allowMobileData: Boolean) =
        withContext(Dispatchers.IO) {
            if (models.isVerified(ModelCatalog.SearchPack)) return@withContext
            val network = if (allowMobileData) NetworkType.CONNECTED else NetworkType.UNMETERED
            val active =
                workManager.getWorkInfosForUniqueWork(UNIQUE_WORK).get().filter {
                    !it.state.isFinished
                }
            // KEEP preserves existing progress, except when the user deliberately changes policy.
            if (active.any { it.constraints.requiredNetworkType != network }) {
                workManager.cancelUniqueWork(UNIQUE_WORK).result.get()
            }
            workManager
                .enqueueUniqueWork(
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
            workManager.cancelUniqueWork(UNIQUE_WORK).result.get()
            Unit
        }

    companion object {
        const val UNIQUE_WORK = "luma-model-search"
    }
}
