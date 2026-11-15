package app.luma.app.ai

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.WorkManager
import app.luma.app.settings.PackDownloadQueue
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.work.ModelDownloadWorker
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Durable per-pack model downloads. The search pack keeps its original consent behaviour through
 * [SearchDownloadTransport]; every catalog pack shares the same unique-work and network policy
 * machinery (one `luma-model-<pack>` record per pack).
 */
class WorkManagerSearchDownload(
    context: Context,
    private val workManager: WorkManager? = null,
) : SearchDownloadTransport, PackDownloadQueue {
    private val appContext = context.applicationContext

    // Both are created on the IO lane; the transport is constructed from application startup.
    private val models by lazy { ModelPackManager(File(appContext.filesDir, ModelDownloadWorker.MODELS_DIR)) }
    private val workManagerOrGet: WorkManager
        get() = workManager ?: WorkManager.getInstance(appContext)

    override suspend fun ensureQueued(allowMobileData: Boolean) {
        val portableVerified =
            withContext(Dispatchers.IO) { models.isVerified(ModelCatalog.SearchPack) }
        if (!portableVerified) {
            ensure(ModelCatalog.SearchPack.id, allowMobileData, replace = false, shadow = false)
            return
        }
        // The TPU bundle is an optional optimization, never a readiness gate. Download it only
        // over unmetered data after the portable pack is usable, so a 513-559 MB failure cannot
        // block search/indexing on the device it would accelerate.
        val accelerator = ModelCatalog.SemanticAcceleratorPack ?: return
        val acceleratorVerified = withContext(Dispatchers.IO) { models.isVerified(accelerator) }
        if (!acceleratorVerified) {
            ensure(accelerator.id, allowMetered = false, replace = false, shadow = false)
        }
    }

    override suspend fun cancel() = cancel(ModelCatalog.SearchPack.id)

    override suspend fun ensure(
        packId: String,
        allowMetered: Boolean,
        replace: Boolean,
        shadow: Boolean,
    ) =
        withContext(Dispatchers.IO) {
            val network = if (allowMetered) NetworkType.CONNECTED else NetworkType.UNMETERED
            val wm = workManagerOrGet
            val unique = ModelDownloadWorker.uniqueWork(packId)
            val active =
                wm.getWorkInfosForUniqueWork(unique).get().filter { !it.state.isFinished }
            // KEEP preserves existing progress, except when the user deliberately changes policy
            // or asks for a fresh download/update.
            val policyChanged = active.any { it.constraints.requiredNetworkType != network }
            // A network-policy change while an update is running must not turn it into a live
            // download that overwrites the working model file by file.
            val keepShadow =
                !replace && active.any { ModelDownloadWorker.TAG_SHADOW in it.tags }
            if (replace || policyChanged) {
                wm.cancelUniqueWork(unique).result.get()
            }
            wm.enqueueUniqueWork(
                    unique,
                    ExistingWorkPolicy.KEEP,
                    ModelDownloadWorker.request(packId, allowMetered, shadow || keepShadow),
                )
                .result
                .get()
            Unit
        }

    override suspend fun cancel(packId: String) =
        withContext(Dispatchers.IO) {
            workManagerOrGet.cancelUniqueWork(ModelDownloadWorker.uniqueWork(packId)).result.get()
            Unit
        }

    companion object {
        const val UNIQUE_WORK = "luma-model-search"
    }
}
