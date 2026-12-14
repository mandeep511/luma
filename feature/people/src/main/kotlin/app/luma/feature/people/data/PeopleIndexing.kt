package app.luma.feature.people.data

import androidx.compose.runtime.Immutable
import app.luma.core.common.Outcome
import app.luma.core.data.api.IndexingControl
import app.luma.core.data.api.IndexingStatusSource
import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.WaitReason
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Face pass progress for the People status line, copied from the one `IndexingStatus` the
 * notification and Settings also read. Coarse by contract (whole photos, at most about 4 Hz), so a
 * leaf can read it directly.
 */
@Immutable
data class FaceIndexProgress(
    val done: Int,
    val total: Int,
    /**
     * The runtime's real phase. Kept rather than collapsed to a boolean: "Waiting" and "Paused" are
     * different facts and must not be shown as running work.
     */
    val phase: IndexingPhase = IndexingPhase.Idle,
    /** The runtime's real wait reason while [phase] is [IndexingPhase.Waiting]. */
    val waitingFor: WaitReason? = null,
    /**
     * The face model is verifiably absent, so the next stage (learning identity vectors) cannot
     * run. `null` is "the runtime has not said" - never treated as missing.
     */
    val modelMissing: Boolean? = null,
    val pending: Int? = null,
) {
    /** True when nothing is left to analyse (or there is nothing to analyse at all). */
    val complete: Boolean
        get() = total <= 0 || done >= total

    /** Work is moving right now. A waiting or paused runtime is not running. */
    val running: Boolean
        get() = phase == IndexingPhase.Running || phase == IndexingPhase.FinishingNow

    val paused: Boolean
        get() = phase == IndexingPhase.Paused

    val fraction: Float
        get() = if (total <= 0) 1f else (done.toFloat() / total).coerceIn(0f, 1f)

    companion object {
        val Complete = FaceIndexProgress(0, 0)
    }
}

/** What People needs from the indexing runtime: the face space only, plus pause and resume. */
interface PeopleIndexing {
    val faces: StateFlow<FaceIndexProgress>

    suspend fun pause(): Outcome<Unit>

    suspend fun resume(): Outcome<Unit>
}

/**
 * The real adapter over `:core:data`'s indexing contracts. Not contributed yet because nothing
 * binds [IndexingStatusSource] / [IndexingControl] today; see WIRING.md for the one-line swap.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class StatusPeopleIndexing(
    status: IndexingStatusSource,
    private val control: IndexingControl,
    @app.luma.core.common.ApplicationScope scope: CoroutineScope,
) : PeopleIndexing {
    override val faces: StateFlow<FaceIndexProgress> =
        status.status
            .map { s ->
                val space = s.spaces.firstOrNull { it.space == IndexSpace.Faces }
                FaceIndexProgress(
                    done = space?.done ?: 0,
                    total = space?.total ?: 0,
                    phase = s.phase,
                    waitingFor = if (s.phase == IndexingPhase.Waiting) s.waitingFor else null,
                    modelMissing = space?.modelMissing,
                    pending = space?.pending,
                )
            }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.Eagerly, FaceIndexProgress.Complete)

    override suspend fun pause(): Outcome<Unit> = control.pause()

    override suspend fun resume(): Outcome<Unit> = control.resume()
}

/**
 * Stand-in until the indexing runtime is bound: the face pass is complete. Tests drive [progress]
 * directly to exercise `people_clustering`.
 *
 * TODO-move: replace with [StatusPeopleIndexing] once `IndexingStatusSource` has a binding.
 */
@Inject
@SingleIn(AppScope::class)
class FakePeopleIndexing : PeopleIndexing {
    val progress = MutableStateFlow(FaceIndexProgress.Complete)

    override val faces: StateFlow<FaceIndexProgress> = progress.asStateFlow()

    override suspend fun pause(): Outcome<Unit> {
        progress.value = progress.value.copy(phase = IndexingPhase.Paused, waitingFor = null)
        return Outcome.Success(Unit)
    }

    override suspend fun resume(): Outcome<Unit> {
        val p = progress.value
        progress.value =
            p.copy(
                phase = if (p.complete) IndexingPhase.Complete else IndexingPhase.Running,
                waitingFor = null,
            )
        return Outcome.Success(Unit)
    }
}
