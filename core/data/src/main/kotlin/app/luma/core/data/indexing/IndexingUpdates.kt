package app.luma.core.data.indexing

import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.WaitReason
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformLatest

/** Phase/action changes are immediate; numeric progress remains at most four updates a second. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<IndexingStatus>.indexingUpdates(
    now: () -> Long = { System.nanoTime() / 1_000_000 }
): Flow<IndexingStatus> {
    var emittedAt = Long.MIN_VALUE / 2
    var phase: IndexingPhase? = null
    var wait: WaitReason? = null
    return transformLatest { status ->
        if (status.phase == phase && status.waitingFor == wait)
            delay((250 - (now() - emittedAt)).coerceAtLeast(0))
        emit(status)
        phase = status.phase
        wait = status.waitingFor
        emittedAt = now()
    }
}
