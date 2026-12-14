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
import app.luma.core.database.LumaDatabase
import app.luma.core.model.FaceGroupingConsent
import app.luma.core.model.IndexPhase
import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.SpaceCoverage
import app.luma.core.model.WaitReason
import app.luma.core.model.indexProgress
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
    /**
     * High-water mark of the last displayed searchable count, so a vector-space rollback reads as a
     * re-check rather than a silent backwards jump. Read and written on the status flow's single
     * collector (IO), never on the main thread.
     */
    private var lastSearchable: Int? = null
    private var lastTotal: Int = 0

    private fun progress(ml: MlGateway, space: IndexSpace): Flow<SpaceProgress?> =
        ml.coverage(space).map<SpaceProgress, SpaceProgress?> { it }.onStart { emit(null) }

    override val status: StateFlow<IndexingStatus> =
        combine(
                combine(
                    db.mediaDao().observeIndexableCount(),
                    db.searchDao().observeActiveImageVectorCount(),
                ) { photos, vectors ->
                    photos to vectors
                },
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
            ) { counts, runtime, consent, understandingEnabled, spaces ->
                build(counts.first, counts.second, runtime, consent, understandingEnabled, spaces)
            }
            .distinctUntilChanged()
            .indexingUpdates()
            .flowOn(io)
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), IndexingStatus.Idle)

    /**
     * One computation for every user-facing surface. The corpus is the catalog's **in-scope**
     * visible photos, not the whole library: a folder the user turned out of AI indexing must not
     * keep a progress bar from ever reaching 100%. The Visual count is the catalog's active-space
     * vector rows (what the user can actually find), never the ledger's per-run `done`, which
     * restarts when the ledger is re-seeded. [IndexingStatus.progress] is that model; the rest of
     * the status is the per-space detail the Coverage sheet and People still read.
     */
    private fun build(
        total: Int,
        vectorRows: Int,
        runtime: RuntimeSnapshot,
        consent: FaceGroupingConsent,
        understandingEnabled: Boolean,
        spaces: List<Pair<IndexSpace, SpaceProgress?>>,
    ): IndexingStatus {
        val enabled = spaces.filter { (space, _) ->
            if (space == IndexSpace.Faces) consent == FaceGroupingConsent.Granted
            else understandingEnabled
        }
        val visual = spaces.firstOrNull { (space, _) -> space == IndexSpace.Visual }?.second
        val searchable = minOf(vectorRows, total).coerceAtLeast(0)
        val coverage = enabled.map { (space, p) ->
            SpaceCoverage(
                space,
                if (space == IndexSpace.Visual) searchable else (p?.done ?: 0).coerceAtMost(total),
                if (space == IndexSpace.Provenance) p?.total ?: 0 else total,
                p?.modelMissing,
                p?.pending,
            )
        }
        // Completion is the scheduler's claim ("nothing left to schedule"), which includes skips;
        // it is not "every photo has a vector". Read it from the ledger, before the Visual row is
        // replaced with the searchable count.
        val complete =
            total > 0 &&
                enabled.isNotEmpty() &&
                enabled.all { (_, p) -> p?.scheduled == true }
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
                phase == IndexingPhase.Waiting && runtime.onlyWhileCharging &&
                    runtime.charging == false -> WaitReason.Charger
                else -> null
            }
        val progress =
            indexProgress(
                searchable = searchable,
                total = total,
                processing = null,
                phase = phase,
                waitingFor = waiting,
                charging = runtime.charging,
                onlyWhileCharging = runtime.onlyWhileCharging,
                firstIndexDone = runtime.firstIndexDone,
                consent = understandingEnabled,
                modelPresent = visual?.modelMissing?.let { !it },
            )
        // A drop with an unchanged photo total is a vector-space event (rollback/undo), not a photo
        // deletion. Name it as a re-check while the runtime is actually rebuilding; once work
        // stops, the lower number is simply the new truth.
        val high = lastSearchable
        val dropped = high != null && searchable < high && total >= lastTotal
        lastTotal = total
        val rechecking = dropped && progress.phase == IndexPhase.Running
        when {
            high == null || searchable >= high -> lastSearchable = searchable
            progress.phase != IndexPhase.Running -> lastSearchable = null
        }
        val shown = progress.copy(rechecking = rechecking)
        val percent = if (total <= 0) 0 else (shown.fraction * 100).toInt().coerceIn(0, 100)
        return IndexingStatus(
            phase = phase,
            searchable = searchable,
            total = total,
            spaces = coverage,
            waitingFor = waiting,
            percent = percent,
            etaMinutes = runtime.etaMinutes,
            progress = shown,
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
