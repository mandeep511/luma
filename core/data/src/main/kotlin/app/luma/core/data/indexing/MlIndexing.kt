package app.luma.core.data.indexing

import app.luma.core.common.ApplicationScope
import app.luma.core.common.Dispatcher
import app.luma.core.common.LumaDispatcher
import app.luma.core.common.LumaError
import app.luma.core.common.Outcome
import app.luma.core.data.api.IndexingControl
import app.luma.core.data.api.IndexingStatusSource
import app.luma.core.data.ml.MlGateway
import app.luma.core.data.ml.MlResultsBridge
import app.luma.core.data.ml.RuntimeSnapshot
import app.luma.core.data.ml.SpaceProgress
import app.luma.core.data.people.PeopleConsent
import app.luma.core.data.util.throttleLatest
import app.luma.core.database.LumaDatabase
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.SpaceCoverage
import app.luma.core.model.WaitReason
import app.luma.core.preferences.SettingKeys
import app.luma.core.preferences.SettingsStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Coarse indexing status from the runtime's durable progress plus the catalog totals. Emits only
 * when a whole percent, phase or wait reason changes, and at most 4 Hz; shared while subscribed so
 * every screen reads the same StateFlow.
 */
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class MlIndexingStatusSource(
    db: LumaDatabase,
    ml: MlGateway,
    settings: SettingsStore,
    @ApplicationScope scope: CoroutineScope,
    @Dispatcher(LumaDispatcher.IO) io: CoroutineDispatcher,
) : IndexingStatusSource {
    private fun progress(ml: MlGateway, space: IndexSpace): Flow<SpaceProgress?> =
        ml.coverage(space).map<SpaceProgress, SpaceProgress?> { it }.onStart { emit(null) }

    override val status: StateFlow<IndexingStatus> =
        combine(
                db.mediaDao().observeVisibleCount(),
                ml.runtime.onStart { emit(RuntimeSnapshot.Idle) },
                db.searchDao().observeKv(PeopleConsent.KEY).map(PeopleConsent::parse),
                settings.observe(SettingKeys.AiUnderstandEnabled),
                combine(
                    progress(ml, IndexSpace.Visual),
                    progress(ml, IndexSpace.Text),
                    progress(ml, IndexSpace.Faces),
                    progress(ml, IndexSpace.Objects),
                    progress(ml, IndexSpace.Provenance),
                ) { v, t, f, o, p ->
                    listOf(
                        IndexSpace.Visual to v,
                        IndexSpace.Text to t,
                        IndexSpace.Faces to f,
                        IndexSpace.Objects to o,
                        IndexSpace.Provenance to p,
                    )
                },
            ) { total, runtime, consent, understandingEnabled, spaces ->
                build(total, runtime, consent, understandingEnabled, spaces)
            }
            .distinctUntilChanged()
            .throttleLatest(250)
            .flowOn(io)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), IndexingStatus.Idle)

    private fun build(
        total: Int,
        runtime: RuntimeSnapshot,
        consent: FaceGroupingConsent,
        understandingEnabled: Boolean,
        spaces: List<Pair<IndexSpace, SpaceProgress?>>,
    ): IndexingStatus {
        val enabled = spaces.filter { (space, _) ->
            if (space == IndexSpace.Faces) consent == FaceGroupingConsent.Granted
            else understandingEnabled
        }
        val coverage = enabled.map { (space, p) ->
            SpaceCoverage(
                space,
                (p?.done ?: 0).coerceAtMost(total),
                p?.total ?: total,
                p?.modelMissing,
            )
        }
        val understood = if (coverage.isEmpty()) 0 else coverage.minOf { it.done }
        val percent =
            if (total == 0 || coverage.isEmpty()) 0
            else
                (coverage.sumOf { it.done.toLong() * 100 / maxOf(1, it.total) } / coverage.size)
                    .toInt()
                    .coerceIn(0, 100)
        val complete = total > 0 && coverage.isNotEmpty() && coverage.all { it.complete }
        val phase =
            when {
                runtime.phase != IndexingPhase.Idle -> runtime.phase
                complete -> IndexingPhase.Complete
                total == 0 -> IndexingPhase.Idle
                else -> IndexingPhase.Waiting
            }
        val waiting =
            when {
                runtime.waitingFor != null -> runtime.waitingFor
                phase == IndexingPhase.Waiting && enabled.isEmpty() -> WaitReason.Consent
                phase == IndexingPhase.Waiting -> WaitReason.Charger
                else -> null
            }
        return IndexingStatus(
            phase = phase,
            understood = understood,
            total = total,
            spaces = coverage,
            waitingFor = waiting,
            percent = percent,
            etaMinutes = runtime.etaMinutes,
        )
    }
}

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class MlIndexingControl(
    private val ml: MlGateway,
    private val bridge: MlResultsBridge,
    @ApplicationScope private val appScope: CoroutineScope,
) : IndexingControl {
    override suspend fun finishNow(): Outcome<Unit> {
        bridge.start()
        // Open the foreground window first: it is what makes the conductor admit the expensive
        // vision work while the app is in use. Scanning the whole library can take a while, so it
        // must never delay the user-visible "working now" state.
        val started = ml.finishNow()
        if (!started) return Outcome.Failure(LumaError.Io("indexing runtime unavailable"))
        appScope.launch {
            try {
                ml.enqueueLibraryIndex()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Existing durable work still runs; a later resume retries the scan.
            }
        }
        return Outcome.Success(Unit)
    }

    override suspend fun pause(): Outcome<Unit> =
        if (ml.pause()) Outcome.Success(Unit)
        else Outcome.Failure(LumaError.Io("indexing runtime unavailable"))

    override suspend fun resume(): Outcome<Unit> =
        if (ml.resume()) Outcome.Success(Unit)
        else Outcome.Failure(LumaError.Io("indexing runtime unavailable"))
}
