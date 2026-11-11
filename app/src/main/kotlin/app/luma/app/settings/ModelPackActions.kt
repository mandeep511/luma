package app.luma.app.settings

import app.luma.core.ml.models.ModelPack
import app.luma.feature.settings.ai.ModelAction
import app.luma.feature.settings.ai.ModelActionResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Durable, per-pack download transport (unique WorkManager work in production). */
interface PackDownloadQueue {
    /**
     * Returns after WorkManager committed the work. [replace] cancels an existing attempt first;
     * [shadow] downloads into the update directory instead of the live pack.
     */
    suspend fun ensure(
        packId: String,
        allowMetered: Boolean,
        replace: Boolean,
        shadow: Boolean = false,
    )

    suspend fun cancel(packId: String)
}

/**
 * Real action semantics without WorkManager or network in the type. Disk effects are explicit:
 * - Retry keeps verified files and clears resumable partials.
 * - Reinstall clears live and shadow copies before enqueueing.
 * - Update downloads a shadow copy; the live model stays until the new files verify.
 * - Remove reports success only after both directories are gone.
 * - Verify hashes and repairs markers; it never reports a corrupt file as fine.
 */
class PackActionRunner(
    private val catalog: List<ModelPack>,
    private val files: ModelPackFiles,
    private val queue: PackDownloadQueue,
    private val refreshRuntime: suspend () -> Unit = {},
) {
    suspend fun run(
        packId: String,
        action: ModelAction,
        allowMetered: Boolean,
    ): ModelActionResult =
        withContext(Dispatchers.IO) {
            val pack =
                catalog.firstOrNull { it.id == packId }
                    ?: return@withContext ModelActionResult.Failed(
                        "That model pack isn't in this build."
                    )
            if (pack.files.none { it.pinned }) return@withContext ModelActionResult.Unavailable
            val disk = files.probe(pack)
            when (action) {
                ModelAction.Download -> {
                    if (disk.verified) ModelActionResult.AlreadyComplete
                    else {
                        queue.ensure(
                            pack.id,
                            allowMetered,
                            replace = disk.updatePending,
                            shadow = disk.updatePending,
                        )
                        ModelActionResult.Started
                    }
                }
                ModelAction.Retry -> {
                    queue.cancel(pack.id)
                    if (disk.updatePending) {
                        // Resume the shadow update; the old model files stay untouched.
                        queue.ensure(pack.id, allowMetered, replace = true, shadow = true)
                    } else {
                        files.deletePartials(pack)
                        queue.ensure(pack.id, allowMetered, replace = true, shadow = false)
                    }
                    ModelActionResult.Started
                }
                ModelAction.Update -> {
                    queue.cancel(pack.id)
                    queue.ensure(pack.id, allowMetered, replace = true, shadow = true)
                    ModelActionResult.Started
                }
                ModelAction.Reinstall -> {
                    queue.cancel(pack.id)
                    if (!files.delete(pack)) {
                        ModelActionResult.Failed("Couldn't remove the old files.")
                    } else {
                        queue.ensure(pack.id, allowMetered, replace = true, shadow = false)
                        ModelActionResult.Started
                    }
                }
                ModelAction.Cancel -> {
                    queue.cancel(pack.id)
                    ModelActionResult.Cancelled
                }
                ModelAction.Remove -> {
                    queue.cancel(pack.id)
                    if (!files.delete(pack)) {
                        ModelActionResult.Failed("Couldn't remove the files.")
                    } else {
                        refreshRuntimeQuietly()
                        ModelActionResult.Removed
                    }
                }
                ModelAction.Verify -> {
                    val valid = files.verify(pack)
                    // A repair changes disk truth even if the runtime link is down.
                    refreshRuntimeQuietly()
                    ModelActionResult.Verified(valid)
                }
            }
        }

    private suspend fun refreshRuntimeQuietly() {
        try {
            refreshRuntime()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Disk truth already changed; the runtime refreshes on its next load or app start.
        }
    }
}
