package app.luma.app.settings

import android.content.Context
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.luma.app.ai.WorkManagerSearchDownload
import app.luma.core.ml.api.Ml
import app.luma.core.ml.api.ModelResidency
import app.luma.core.ml.api.ResidencyLevel
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.work.ModelDownloadWorker
import app.luma.feature.settings.SettingsCopy
import app.luma.feature.settings.ai.ModelRow
import app.luma.feature.settings.ai.SearchModelDisk
import app.luma.feature.settings.ai.SearchWorkPhase
import app.luma.feature.settings.ai.SearchWorkState
import app.luma.feature.settings.ai.searchModelRows
import java.io.File
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Truthful model evidence for Settings.
 *
 * Disk: [ModelPackManager.snapshot] runs on IO and only trusts the `.ok` marker; a complete `.part`
 * is never "verified". Work: the app's unique `luma-model-search` work is mapped to
 * [SearchWorkState] without guessing constraints. Runtime: [Ml.state] only distinguishes a
 * verified-but-cold file from a resident session, and supplies no battery truth while disconnected.
 *
 * No model is hashed, loaded or warmed here.
 */
class SearchPackMonitor(
    context: Context,
    private val ml: Ml,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext

    // Created on the IO lane: `filesDir` and WorkManager's first getInstance both touch disk, and
    // this monitor is constructed while the Settings screen is opening on the main thread.
    private val packs by lazy { ModelPackManager(File(appContext.filesDir, "models")) }

    private val disk = MutableStateFlow(SearchModelDisk())
    private val work = MutableStateFlow(SearchWorkState())

    /** True only when every pinned search artifact is verified on disk. */
    val verified: StateFlow<Boolean> =
        disk.map { it.verified }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.Eagerly, false)

    /** The models-on-this-phone rows shown by Settings. */
    val rows: StateFlow<ImmutableList<ModelRow>> =
        combine(disk, work, ml.state) { disk, work, runtime ->
            searchModelRows(
                semanticBytes = ModelCatalog.Semantic.bytes,
                objectDetectorBytes = ModelCatalog.ObjectDetector.bytes,
                disk = disk,
                work = work,
                resident = runtime.connected && runtime.residency.any { it.isSemanticInMemory() },
            )
        }
            .stateIn(scope, SharingStarted.Eagerly, initialRows())

    init {
        scope.launch { refresh() }
        scope.launch {
            // WorkManager's first getInstance reads its DB; never do that while Settings opens.
            val workManager = withContext(Dispatchers.IO) { WorkManager.getInstance(appContext) }
            workFlow(workManager)
                .catch { emit(emptyList<WorkInfo>()) }
                .collect { infos ->
                    val chosen = infos.firstOrNull { !it.state.isFinished } ?: infos.lastOrNull()
                    work.value = chosen?.toSearchWorkState() ?: SearchWorkState()
                    refresh()
                }
        }
    }

    /** Re-reads disk evidence on IO; call after an action that may have changed files. */
    suspend fun refresh() {
        val snapshot = withContext(Dispatchers.IO) { packs.snapshot(ModelCatalog.SearchPack) }
        disk.value =
            SearchModelDisk(
                verified = snapshot.ready,
                downloadedBytes = snapshot.downloadedBytes,
                totalBytes = snapshot.totalBytes,
            )
    }

    private fun initialRows(): ImmutableList<ModelRow> =
        searchModelRows(
            semanticBytes = ModelCatalog.Semantic.bytes,
            objectDetectorBytes = ModelCatalog.ObjectDetector.bytes,
            disk = SearchModelDisk(),
            work = SearchWorkState(),
            resident = false,
        )

    private fun workFlow(workManager: WorkManager): Flow<List<WorkInfo>> =
        workManager.getWorkInfosForUniqueWorkFlow(WorkManagerSearchDownload.UNIQUE_WORK)
}

private fun ModelResidency.isSemanticInMemory(): Boolean =
    slot == "embedder.semantic" &&
        level != ResidencyLevel.Absent &&
        level != ResidencyLevel.OnDisk

/** Maps one WorkManager record to the feature's honest work view. */
internal fun WorkInfo.toSearchWorkState(): SearchWorkState =
    searchWorkState(
        state = state,
        attempt = runAttemptCount,
        progress = progress,
        output = outputData,
        unmetered = constraints.requiredNetworkType == NetworkType.UNMETERED,
    )

/**
 * Pure WorkManager-state mapping. ENQUEUED is Queued unless a previous attempt was counted, in
 * which case it is Retrying (backoff). A BLOCKED job is Queued with the real constraint; Wi-Fi is
 * reported only when the work itself is unmetered-constrained.
 */
internal fun searchWorkState(
    state: WorkInfo.State,
    attempt: Int,
    progress: Data,
    output: Data,
    unmetered: Boolean,
): SearchWorkState {
    val done = progress.longOrNull(ModelDownloadWorker.KEY_DONE)
    val total = progress.longOrNull(ModelDownloadWorker.KEY_TOTAL)
    return when (state) {
        WorkInfo.State.ENQUEUED ->
            SearchWorkState(
                phase = if (attempt > 0) SearchWorkPhase.Retrying else SearchWorkPhase.Enqueued,
                attempt = attempt,
                doneBytes = done ?: 0L,
                totalBytes = total ?: 0L,
                unmetered = unmetered,
            )
        WorkInfo.State.RUNNING ->
            SearchWorkState(
                SearchWorkPhase.Running,
                attempt,
                done ?: 0L,
                total ?: 0L,
                unmetered = unmetered,
            )
        WorkInfo.State.BLOCKED ->
            SearchWorkState(
                SearchWorkPhase.Blocked,
                attempt,
                done ?: 0L,
                total ?: 0L,
                unmetered = unmetered,
            )
        WorkInfo.State.SUCCEEDED ->
            SearchWorkState(
                SearchWorkPhase.Succeeded,
                attempt,
                done ?: 0L,
                total ?: 0L,
                unmetered = unmetered,
            )
        WorkInfo.State.FAILED ->
            SearchWorkState(
                SearchWorkPhase.Failed,
                attempt,
                done ?: 0L,
                total ?: 0L,
                failure = storageFailure(output),
                unmetered = unmetered,
            )
        WorkInfo.State.CANCELLED ->
            SearchWorkState(
                SearchWorkPhase.Cancelled,
                attempt,
                done ?: 0L,
                total ?: 0L,
                unmetered = unmetered,
            )
    }
}

/** Worker storage failure output: "Needs 400 MB; 120 MB free." */
internal fun storageFailure(output: Data): String? {
    val needed = output.longOrNull(ModelDownloadWorker.KEY_NEEDED) ?: return null
    val available = output.longOrNull(ModelDownloadWorker.KEY_AVAILABLE) ?: return null
    return "Needs ${SettingsCopy.bytes(needed)}; ${SettingsCopy.bytes(available)} free."
}

private fun Data.longOrNull(key: String): Long? =
    if (keyValueMap.containsKey(key)) getLong(key, 0L) else null
