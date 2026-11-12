package app.luma.feature.viewer.details

import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.RuntimeSnapshot
import app.luma.core.data.ml.UnderstandImageResult
import app.luma.core.model.IndexingPhase
import app.luma.core.model.MediaId
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import app.luma.feature.viewer.NoticeKind
import app.luma.feature.viewer.ViewerNotice
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Per-photo whole-image understanding state for the viewer. Only the settled photo is observed:
 * swiping away, leaving the viewer or revoking consent cancels the observation, so a completion
 * for another photo can never surface on this one.
 *
 * The durable plan itself lives in the ML ledger; cancelling here stops watching, not the work.
 * "Done" is emitted only by [MlGateway.observeImageIndexed], which reads the committed catalog
 * identity. Queueing is [PhotoUnderstanding.Queued], never "understood".
 */
internal class PhotoUnderstandingController(
    private val ml: MlGateway,
    private val settings: SettingsStore,
    private val scope: CoroutineScope,
    private val onNotice: (ViewerNotice) -> Unit = {},
) {
    private val states = ConcurrentHashMap<MediaId, MutableStateFlow<PhotoUnderstanding>>()
    private var activeId: MediaId? = null
    private var indexJob: Job? = null
    private var requestJob: Job? = null

    init {
        // Consent can be revoked while the request is queued or being observed.
        scope.launch {
            settings.awaitLoaded()
            settings
                .observe(SettingKeys.AiUnderstandEnabled)
                .collect { enabled ->
                    // The observe cache can still hold its pre-load default; trust the source.
                    if (!enabled && settings.read(SettingKeys.AiUnderstandEnabled)) return@collect
                    val id = activeId ?: return@collect
                    val current = state(id).value
                    if (!enabled) {
                        requestJob?.cancel()
                        indexJob?.cancel()
                        if (current is PhotoUnderstanding.Queued || current is PhotoUnderstanding.Working)
                            state(id).value = PhotoUnderstanding.NeedsConsent
                    } else if (current is PhotoUnderstanding.NeedsConsent) {
                        state(id).value = PhotoUnderstanding.Idle
                        observeIndex(id)
                    } else if (indexJob?.isActive != true) {
                        observeIndex(id)
                    }
                }
        }
    }

    fun status(id: MediaId): StateFlow<PhotoUnderstanding> = state(id)

    /** The pager settled on [id]. Previous in-flight state is dropped; facts stay with their photo. */
    fun onCurrentPhoto(id: MediaId) {
        if (activeId == id) {
            if (indexJob?.isActive != true) observeIndex(id)
            return
        }
        val previous = activeId
        activeId = id
        requestJob?.cancel()
        indexJob?.cancel()
        if (previous != null) {
            val old = state(previous).value
            when (old) {
                PhotoUnderstanding.Queued,
                PhotoUnderstanding.Working -> {
                    state(previous).value = PhotoUnderstanding.Idle
                    states.remove(previous)
                    Unit
                }
                PhotoUnderstanding.Idle -> {
                    states.remove(previous)
                    Unit
                }
                else -> Unit
            }
        }
        state(id)
        observeIndex(id)
    }

    /** User taps "Index this photo for search" for the settled photo. */
    fun understandNow(id: MediaId) {
        if (activeId != id) return
        requestJob?.cancel()
        observeIndex(id)
        requestJob =
            scope.launch {
                val result =
                    try {
                        ml.understandImage(id)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        UnderstandImageResult.Failed
                    }
                if (activeId != id) return@launch
                when (result) {
                    UnderstandImageResult.Accepted -> {
                        // A passive observation may already have found the committed identity.
                        if (state(id).value !is PhotoUnderstanding.Done)
                            state(id).value = PhotoUnderstanding.Queued
                        ml.runtime.collect { snapshot ->
                            if (activeId != id) return@collect
                            val current = state(id).value
                            if (
                                current is PhotoUnderstanding.Queued ||
                                    current is PhotoUnderstanding.Working
                            )
                                state(id).value = phaseOf(snapshot)
                        }
                    }
                    UnderstandImageResult.ConsentOff -> {
                        if (state(id).value !is PhotoUnderstanding.Done)
                            state(id).value = PhotoUnderstanding.NeedsConsent
                        onNotice(ViewerNotice(NoticeKind.NeedsConsent))
                    }
                    UnderstandImageResult.ModelMissing -> {
                        if (state(id).value !is PhotoUnderstanding.Done)
                            state(id).value = PhotoUnderstanding.NeedsModel
                        onNotice(ViewerNotice(NoticeKind.NeedsModel))
                    }
                    UnderstandImageResult.OutOfScope ->
                        state(id).value =
                            PhotoUnderstanding.Failed(UnderstandFailure.NotEligible)
                    UnderstandImageResult.RuntimeUnavailable ->
                        state(id).value =
                            PhotoUnderstanding.Failed(UnderstandFailure.RuntimeUnavailable)
                    UnderstandImageResult.Failed ->
                        state(id).value = PhotoUnderstanding.Failed(UnderstandFailure.Error)
                }
            }
    }

    private fun phaseOf(snapshot: RuntimeSnapshot): PhotoUnderstanding =
        if (
            snapshot.phase == IndexingPhase.Running ||
                snapshot.phase == IndexingPhase.FinishingNow
        )
            PhotoUnderstanding.Working
        else PhotoUnderstanding.Queued

    private fun observeIndex(id: MediaId) {
        indexJob?.cancel()
        indexJob =
            scope.launch {
                ml.observeImageIndexed(id).distinctUntilChanged().collect { indexed ->
                    if (activeId != id) return@collect
                    val before = state(id).value
                    if (indexed) {
                        state(id).value = PhotoUnderstanding.Done
                        if (
                            before is PhotoUnderstanding.Queued || before is PhotoUnderstanding.Working
                        )
                            onNotice(ViewerNotice(NoticeKind.Understood))
                    } else if (before is PhotoUnderstanding.Done) {
                        state(id).value = PhotoUnderstanding.Idle
                    }
                }
            }
    }

    private fun state(id: MediaId): MutableStateFlow<PhotoUnderstanding> =
        states.getOrPut(id) { MutableStateFlow(PhotoUnderstanding.Idle) }
}
