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
import app.luma.core.ml.api.RuntimeState
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPack
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.work.ModelDownloadWorker
import app.luma.feature.settings.SettingsCopy
import app.luma.feature.settings.ai.ModelAction
import app.luma.feature.settings.ai.ModelActionResult
import app.luma.feature.settings.ai.ModelRow
import app.luma.feature.settings.ai.PackDisk
import app.luma.feature.settings.ai.SearchWorkPhase
import app.luma.feature.settings.ai.SearchWorkState
import app.luma.feature.settings.ai.modelPackRow
import java.io.File
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Truthful model evidence for every catalog pack.
 *
 * Disk: [ModelPackFiles.probe] runs on IO and only trusts the `.ok` marker; a complete `.part` is
 * never "verified", and an old revision marker becomes `UpdateAvailable`, not a fake download.
 * Work: each pack's unique `luma-model-<pack>` record maps to [SearchWorkState] without guessing
 * constraints. Runtime: [Ml.state] only distinguishes verified-but-cold from resident; the mapping
 * is deduplicated so a 4 Hz runtime snapshot does not rebuild the rows.
 *
 * No model is hashed, loaded or warmed here; hashing only happens for an explicit Check action.
 */
class ModelPackMonitor(
    context: Context,
    private val ml: Ml,
    private val scope: CoroutineScope,
    private val catalog: List<ModelPack> = orderedPacks(),
    filesOverride: ModelPackFiles? = null,
    private val queue: PackDownloadQueue = WorkManagerSearchDownload(context),
    private val refreshRuntime: suspend () -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val specs = catalogSpecs(catalog)

    // Resolved on the IO lane: `filesDir` and ModelPackManager creation must not touch Main while
    // Settings is opening. Rows stay null until the first probe answers.
    private val files: ModelPackFiles by lazy {
        filesOverride
            ?: DiskModelPackFiles(File(appContext.filesDir, ModelDownloadWorker.MODELS_DIR))
    }
    private val runner: PackActionRunner by lazy {
        PackActionRunner(catalog, files, queue, refreshRuntime)
    }

    /**
     * Disk evidence, or null until the first probe answers. A null map is "not measured yet":
     * [rows] stays null and the UI says so instead of drawing "0 B / not downloaded".
     */
    private val disk = MutableStateFlow<Map<String, PackDisk>?>(null)
    private val work = MutableStateFlow<Map<String, SearchWorkState>>(emptyMap())
    private val verifying = MutableStateFlow<Set<String>>(emptySet())

    /**
     * Live free bytes on the models volume, or null until measured. The one number the
     * waiting-for-space rows quote, measured with the disk probe so it cannot go stale on screen.
     */
    private val free = MutableStateFlow<Long?>(null)

    /** Resident slots change at most on load/release; ignore the runtime's 4 Hz battery ticks. */
    private val residentByPack: Flow<Map<String, Boolean>> =
        ml.state
            .map { runtime ->
                catalog.associate { pack -> pack.id to isResident(pack, runtime) }
            }
            .distinctUntilChanged()

    /** True only when the search embedder itself is verified on disk; false until proven. */
    val verified: StateFlow<Boolean> =
        disk
            .map { packs -> packs?.let(::searchEmbedderVerified) ?: false }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.Eagerly, false)

    /** Every catalog pack in display order, or null until the disk probe has answered. */
    val rows: StateFlow<ImmutableList<ModelRow>?> =
        combine(disk, work, residentByPack, verifying, free) {
                packs,
                work,
                resident,
                verifying,
                free ->
                packs?.let { evidence ->
                    specs
                        .map { spec ->
                            val disk = evidence[spec.id] ?: PackDisk(totalBytes = spec.totalBytes)
                            modelPackRow(
                                spec = spec,
                                disk = disk,
                                work = work[spec.id] ?: SearchWorkState(),
                                resident = resident[spec.id] == true,
                                verifying = spec.id in verifying,
                                freeBytes = free,
                                spaceNeededBytes =
                                    (disk.totalBytes - disk.downloadedBytes).coerceAtLeast(0L) +
                                        ModelPackManager.SPACE_HEADROOM_BYTES,
                            )
                        }
                        .toImmutableList()
                }
            }
            .stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            refresh()
            observeWork()
        }
    }

    /** Re-reads disk evidence on IO; call after an action that may have changed files. */
    suspend fun refresh() {
        val evidence: Map<String, PackDisk>
        withContext(Dispatchers.IO) {
            evidence = catalog.associate { pack ->
                pack.id to
                    runCatching { files.probe(pack) }
                        .getOrDefault(PackDisk(totalBytes = pack.totalBytes))
            }
            free.value = appContext.filesDir.usableSpace
        }
        disk.value = evidence
    }

    /** One pack action. Verification is exposed as `Verifying` while the re-hash runs. */
    suspend fun modelAction(
        id: String,
        action: ModelAction,
        allowMetered: Boolean,
    ): ModelActionResult {
        if (action == ModelAction.Verify) verifying.update { it + id }
        return try {
            withContext(Dispatchers.IO) { runner.run(id, action, allowMetered) }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ModelActionResult.Failed("The download queue didn't confirm it. Try again.")
        } finally {
            if (action == ModelAction.Verify) verifying.update { it - id }
            refresh()
        }
    }

    private suspend fun observeWork() =
        kotlinx.coroutines.coroutineScope {
            // WorkManager's first getInstance reads its DB; never do that while Settings opens.
            val workManager = withContext(Dispatchers.IO) { WorkManager.getInstance(appContext) }
            catalog.forEach { pack ->
                launch {
                    workManager
                        .getWorkInfosForUniqueWorkFlow(ModelDownloadWorker.uniqueWork(pack.id))
                        .catch { emit(emptyList<WorkInfo>()) }
                        .collect { infos ->
                            val chosen =
                                infos.firstOrNull { !it.state.isFinished } ?: infos.lastOrNull()
                            val state = chosen?.toPackWorkState() ?: SearchWorkState()
                            // Refresh disk before publishing a finished state so a successful
                            // download never flashes "did not verify" while the marker is read.
                            // Progress leaves borrow WorkManager's bytes; disk changes only at the
                            // end of an attempt, so avoid probing on every progress tick.
                            if (chosen == null || chosen.state.isFinished) refresh()
                            work.update { it + (pack.id to state) }
                        }
                }
            }
        }

    private fun isResident(pack: ModelPack, runtime: RuntimeState): Boolean {
        if (!runtime.connected) return false
        val known = SLOTS_BY_PACK[pack.id]
        return runtime.residency.any { residency ->
            val matches =
                if (known != null) residency.slot in known
                else fallbackMatch(pack.id, residency.slot)
            matches && residency.isResident()
        }
    }

    companion object {
        private val SLOTS_BY_PACK =
            mapOf(
                // Search readiness is the semantic embedder; the optional object detector does
                // not make the search pack resident by itself.
                ModelCatalog.SearchPack.id to setOf("embedder.semantic"),
                "search-accel" to setOf("embedder.semantic"),
                "objects" to setOf("detector.object"),
                ModelCatalog.PeoplePack.id to setOf("detector.face", "embedder.face"),
                ModelCatalog.EditingPack.id to
                    setOf(
                        "segmenter.encoder",
                        "segmenter.decoder",
                        "segmenter.lowend",
                        "subject.matte",
                    ),
            )

        /** Unknown future packs never claim "Loaded"; text/OCR gets a conservative slot match. */
        private fun fallbackMatch(packId: String, slot: String): Boolean {
            val p = packId.lowercase()
            val s = slot.lowercase()
            return ("text" in p || "ocr" in p) && ("text" in s || "ocr" in s)
        }
    }
}

@Deprecated("Generalized to ModelPackMonitor", ReplaceWith("ModelPackMonitor"))
typealias SearchPackMonitor = ModelPackMonitor

/**
 * Readiness needs the semantic embedder, not an optional object detector that shares the pack. If
 * the catalog ever moves the embedder out of the search pack, fall back to pack-level evidence.
 */
internal fun searchEmbedderVerified(packs: Map<String, PackDisk>): Boolean {
    val search = packs[ModelCatalog.SearchPack.id] ?: return false
    val semanticPinned =
        ModelCatalog.SearchPack.files.any { it.pinned && it.name == ModelCatalog.Semantic.name }
    return if (semanticPinned) ModelCatalog.Semantic.name in search.verifiedFiles
    else search.verified
}

internal fun ModelResidency.isResident(): Boolean =
    level != ResidencyLevel.Absent && level != ResidencyLevel.OnDisk

/** Maps one WorkManager record to the feature's honest work view. */
internal fun WorkInfo.toPackWorkState(): SearchWorkState =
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

/**
 * Worker storage failure output (a terminal record from the pre-fix builds): the same words as the
 * live waiting row, from the bytes the attempt measured. "Needs ~240 MB free · 3.2 GB available."
 */
internal fun storageFailure(output: Data): String? {
    val needed = output.longOrNull(ModelDownloadWorker.KEY_NEEDED) ?: return null
    val available = output.longOrNull(ModelDownloadWorker.KEY_AVAILABLE) ?: return null
    return "Needs ~${SettingsCopy.bytes(needed + ModelPackManager.SPACE_HEADROOM_BYTES)} free · " +
        "${SettingsCopy.bytes(available)} available."
}

private fun Data.longOrNull(key: String): Long? =
    if (keyValueMap.containsKey(key)) getLong(key, 0L) else null
