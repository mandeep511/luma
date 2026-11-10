package app.luma.app.ai

import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Durable transport: return only after unique work is committed (or the pack is verified). */
interface SearchDownloadTransport {
    suspend fun ensureQueued(allowMobileData: Boolean)

    suspend fun cancel()
}

/** Application-owned consent effects; indexing can never hold the model queue hostage. */
class SearchSetupCoordinator(
    private val settings: SettingsStore,
    private val downloads: SearchDownloadTransport,
    private val resumeIndexing: suspend () -> Unit,
    private val scope: CoroutineScope,
) {
    private val started = AtomicBoolean()
    private val mutations = Mutex()
    private val consentWrites = Mutex()
    private var indexingWake: Job? = null

    fun start() {
        if (!started.compareAndSet(false, true)) return
        scope.launch {
            settings.awaitLoaded()
            // Create these after loading: restored consent must never observe default-off first.
            combine(
                    settings.observe(SettingKeys.AiUnderstandEnabled),
                    settings.observe(SettingKeys.AiModelDownloads),
                ) { _, _ ->
                    Unit
                }
                .collect {
                    try {
                        mutations.withLock { reconcileCurrent() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // A later settings change or explicit acceptance retries failed
                        // persistence.
                        // Explicit callers receive the original error, rather than a queued
                        // message.
                    }
                }
        }
    }

    suspend fun setSearchConsent(enabled: Boolean, allowMobileData: Boolean) {
        // Awaiting a child of the app scope does not transfer ownership to the screen's caller.
        scope
            .async {
                settings.awaitLoaded()
                // A newer revocation must persist even while an older enqueue awaits its DB commit.
                consentWrites.withLock {
                    if (enabled)
                        settings.set(
                            SettingKeys.AiModelDownloads,
                            if (allowMobileData) "any" else "wifi",
                        )
                    settings.set(SettingKeys.AiUnderstandEnabled, enabled)
                }
                mutations.withLock {
                    val currentEnabled = reconcileCurrent()
                    check(!enabled || currentEnabled) { "Search consent changed during setup" }
                }
            }
            .await()
    }

    /** Restored onboarding must retain Settings consent and its existing network policy. */
    suspend fun reconcile() {
        scope
            .async {
                settings.awaitLoaded()
                mutations.withLock { reconcileCurrent() }
                Unit
            }
            .await()
    }

    private suspend fun reconcileCurrent(): Boolean {
        // Cached UI flows only wake us. Authoritative source reads prevent old emissions from
        // reinstating revoked consent after a suspended enqueue, cancellation, or process restore.
        repeat(3) {
            if (!settings.read(SettingKeys.AiUnderstandEnabled)) {
                indexingWake?.cancel()
                downloads.cancel()
                return false
            }
            val mobile = settings.read(SettingKeys.AiModelDownloads) == "any"
            if (!settings.read(SettingKeys.AiUnderstandEnabled)) {
                indexingWake?.cancel()
                downloads.cancel()
                return false
            }
            downloads.ensureQueued(mobile)
            if (!settings.read(SettingKeys.AiUnderstandEnabled)) {
                indexingWake?.cancel()
                downloads.cancel()
                return false
            }
            if (mobile == (settings.read(SettingKeys.AiModelDownloads) == "any")) {
                wakeIndexing()
                return true
            }
        }
        // Continuous conflicting writes must not spin or acknowledge a queue under an old rule.
        // The pending settings observation (or explicit retry) reconciles the settled choice.
        downloads.cancel()
        error("Search download policy changed during setup; retry")
    }

    private fun wakeIndexing() {
        if (indexingWake?.isActive == true) return
        indexingWake = scope.launch {
            try {
                if (settings.read(SettingKeys.AiUnderstandEnabled)) resumeIndexing()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Indexing has its own resumable scheduler; its failure cannot undo queued work.
            }
        }
    }
}
