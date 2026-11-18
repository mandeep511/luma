package app.luma.app.settings

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.luma.app.LumaApplication
import app.luma.app.ai.WorkManagerSearchDownload
import app.luma.core.ml.models.ModelCatalog
import app.luma.core.ml.models.ModelPack
import app.luma.core.ml.models.ModelPackManager
import app.luma.core.ml.work.ModelDownloadWorker
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import app.luma.feature.settings.ai.PackDisk
import app.luma.feature.settings.ai.SearchWorkPhase
import app.luma.feature.settings.ai.SearchWorkState
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The pack health pass (16 Nov ormbg incident): finds packs the user wants that are not on this
 * phone, and re-arms exactly those. It is the piece that was missing for two days — a download that
 * failed for space ended as a terminal WorkManager record nothing ever looked at again.
 *
 * Conditions, not hope. Each decision is made from measured facts:
 * - **Space:** the pass re-arms only when free space covers [ModelPackManager.spaceNeeded]
 *   (remaining bytes plus stated headroom). While it does not, the row says the live numbers and
 *   the pass does nothing.
 * - **Network:** a re-armed record keeps its own unmetered/metered constraint, so connectivity
 *   re-arms it — WorkManager's job, not a poll here.
 * - **Charger:** the periodic pass itself only runs while charging (cheap, quiet). Downloads keep
 *   their own no-charger policy, as before.
 *
 * Consent stays authoritative. The pass never arms a pack the user has not asked for:
 * - the search pack follows photo-understanding consent (the setup coordinator owns that gate; the
 *   pass mirrors the same persisted key so a space-failed search download heals too);
 * - the optional TPU accelerator follows the portable pack, unmetered only;
 * - every other pack counts as wanted only with durable evidence — a live or terminal-but-
 *   attempted work record, or files of that pack already on disk (an update to a pack the user owns
 *   rides that consent). A record the user *cancelled* is a withdrawal: not wanted.
 *
 * One downloader, one copy per version: every arm goes through the same [PackDownloadQueue.ensure]
 * (unique `luma-model-<pack>`, KEEP) that a consent tap uses, so a repeat pass can never start a
 * second worker or fetch the same pinned bytes twice.
 */
sealed interface PackHealAction {
    /** Nothing to do: not wanted, verified, in flight, constraint-gated, or the condition holds. */
    data object Leave : PackHealAction

    /**
     * @param shadow download into the update directory (a working model is never risked).
     * @param resetBackoff cancel and re-insert a pending record whose blocking condition cleared,
     *   so its next attempt is now instead of the backoff's tail.
     */
    data class Arm(val shadow: Boolean, val resetBackoff: Boolean) : PackHealAction
}

/** Measured facts for one pack. Every field is evidence; none is a guess. */
data class PackHealthFacts(
    val packId: String,
    /** Durable consent evidence (see [PackHealth] header for the exact rules). */
    val wanted: Boolean,
    val verified: Boolean,
    /** A different pinned revision is live on this phone; a download must be a shadow update. */
    val updatePending: Boolean,
    val phase: SearchWorkPhase,
    /** Run attempts already counted on the pending record (backoff depth). */
    val attempt: Int,
    /** The pending record is itself a shadow update. */
    val recordIsShadow: Boolean,
    /** Free space covers [spaceNeededBytes]. */
    val spaceSufficient: Boolean,
    val spaceNeededBytes: Long,
)

/**
 * Pure, so the pass is testable without WorkManager or a disk. One decision per pack per pass;
 * idempotent by construction — the same facts twice produce the same action, and the enqueue
 * underneath is unique-work KEEP.
 */
fun packHealAction(f: PackHealthFacts): PackHealAction {
    if (!f.wanted || f.verified) return PackHealAction.Leave
    if (!f.spaceSufficient) return PackHealAction.Leave
    return when (f.phase) {
        // In flight, or gated on a constraint WorkManager re-evaluates itself (network).
        SearchWorkPhase.Running,
        SearchWorkPhase.Blocked -> PackHealAction.Leave
        // About to run on its own; touching it would only reset progress.
        SearchWorkPhase.Enqueued if (f.attempt == 0) -> PackHealAction.Leave
        // Backoff outlived the condition that earned it: run now.
        SearchWorkPhase.Enqueued,
        SearchWorkPhase.Retrying ->
            PackHealAction.Arm(shadow = f.recordIsShadow || f.updatePending, resetBackoff = true)
        // Terminal (the pre-fix space failures landed here) or nothing scheduled: a fresh record.
        SearchWorkPhase.Failed,
        SearchWorkPhase.Succeeded,
        SearchWorkPhase.Missing ->
            PackHealAction.Arm(shadow = f.recordIsShadow || f.updatePending, resetBackoff = false)
        // A cancellation is the user's own withdrawal; only a consent tap re-arms it.
        SearchWorkPhase.Cancelled -> PackHealAction.Leave
    }
}

/**
 * One pass over the catalog. Reads only markers and WorkManager records (no hashing, no model
 * loads, no network); arms at most once per pack. Safe to run repeatedly: every arm is a
 * unique-work KEEP, and the decision core is idempotent. Returns the packs it armed, for the
 * one-line log.
 */
class PackHealth(
    private val catalog: List<ModelPack> = ModelCatalog.packs,
    private val settings: SettingsStore,
    private val files: ModelPackFiles,
    private val queue: PackDownloadQueue,
    private val liveRoot: File,
    private val workManager: () -> WorkManager,
    private val freeBytes: (File) -> Long = { it.usableSpace },
) {
    suspend fun pass(): List<String> = withContext(Dispatchers.IO) { passOnIo() }

    private suspend fun passOnIo(): List<String> {
        // The public manager is enough here: it owns the same live root and the shipped catalog,
        // and only marker reads happen through it.
        val manager = ModelPackManager(liveRoot)
        val wm =
            try {
                workManager()
            } catch (_: Exception) {
                return emptyList() // WorkManager not initialized in this process: say nothing.
            }
        val free = freeBytes(liveRoot)
        if (free <= 0L) return emptyList() // not measurable: the pass arms nothing.
        val allowMetered = settings.read(SettingKeys.AiModelDownloads) == "any"
        val searchVerified = runCatching {
            files.probe(ModelCatalog.SearchPack).verified
        }
            .getOrDefault(false)
        val armed = mutableListOf<String>()
        for (pack in catalog) {
            if (pack.files.none { it.pinned }) continue
            val facts =
                runCatching { factsFor(pack, manager, wm, free, searchVerified) }.getOrNull()
                    ?: continue
            val action = packHealAction(facts)
            if (action is PackHealAction.Arm) {
                // The accelerator is deliberately unmetered-only, mirroring its consent path.
                val metered =
                    if (pack.id == ModelCatalog.SemanticAcceleratorPack?.id) false else allowMetered
                runCatching {
                    queue.ensure(
                        pack.id,
                        metered,
                        replace = action.resetBackoff,
                        shadow = action.shadow,
                    )
                }
                    .onSuccess { armed += pack.id }
            }
        }
        return armed
    }

    private suspend fun factsFor(
        pack: ModelPack,
        manager: ModelPackManager,
        wm: WorkManager,
        free: Long,
        searchVerified: Boolean,
    ): PackHealthFacts {
        val disk: PackDisk = files.probe(pack)
        val infos = wm.getWorkInfosForUniqueWork(ModelDownloadWorker.uniqueWork(pack.id)).get()
        val chosen = infos.firstOrNull { !it.state.isFinished } ?: infos.lastOrNull()
        val work = chosen?.toPackWorkState() ?: SearchWorkState()
        val needed = manager.spaceNeeded(pack)
        return PackHealthFacts(
            packId = pack.id,
            wanted = wanted(pack, disk, chosen?.state, searchVerified = searchVerified),
            verified = disk.verified,
            updatePending = disk.updatePending,
            phase = work.phase,
            attempt = work.attempt,
            recordIsShadow = chosen?.let { ModelDownloadWorker.TAG_SHADOW in it.tags } ?: false,
            spaceSufficient = free >= needed,
            spaceNeededBytes = needed,
        )
    }

    /**
     * Durable consent evidence. `searchVerified` is the portable search pack's own disk state,
     * needed for the accelerator's follows-the-portable-pack rule.
     */
    private suspend fun wanted(
        pack: ModelPack,
        disk: PackDisk,
        recordState: WorkInfo.State?,
        searchVerified: Boolean,
    ): Boolean =
        when (pack.id) {
            ModelCatalog.SearchPack.id -> settings.read(SettingKeys.AiUnderstandEnabled)
            ModelCatalog.SemanticAcceleratorPack?.id -> searchVerified
            else ->
                recordState != null && recordState != WorkInfo.State.CANCELLED ||
                    disk.verifiedFiles.isNotEmpty() ||
                    disk.updatePending ||
                    disk.downloadedBytes > 0
        }
}

/** Runs one [PackHealth] pass; WorkManager is only the clock. */
class PackHealthWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? LumaApplication ?: return Result.success()
        val root = File(applicationContext.filesDir, ModelDownloadWorker.MODELS_DIR)
        val armed =
            PackHealth(
                    settings = app.graph.settingsStore,
                    files = DiskModelPackFiles(root),
                    queue = WorkManagerSearchDownload(applicationContext),
                    liveRoot = root,
                    workManager = { WorkManager.getInstance(applicationContext) },
                )
                .pass()
        if (armed.isNotEmpty()) Log.i("Luma", "pack health armed: $armed")
        return Result.success()
    }
}

/** Enables the quiet periodic pass; called at launch. */
object PackHealthScheduler {
    private const val WORK = "luma-pack-health"

    /** Quiet: every 6 h, and only while charging. The pass itself costs a few marker reads. */
    fun schedule(context: Context) {
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(
                WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<PackHealthWorker>(6, TimeUnit.HOURS)
                    .setConstraints(
                        androidx.work.Constraints.Builder().setRequiresCharging(true).build()
                    )
                    .build(),
            )
    }
}
