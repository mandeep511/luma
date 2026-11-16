package app.luma.feature.onboarding.ai

import androidx.compose.runtime.Immutable
import app.luma.core.data.api.IndexingStatusSource
import app.luma.core.model.IndexSpace
import app.luma.core.model.IndexingPhase
import app.luma.core.model.IndexingStatus
import app.luma.core.model.WaitReason as RuntimeWait
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * Device facts the indexing status doesn't carry (first-run.md §8.2 variants, §9.1). The ML runtime
 * already tracks all of them to schedule its work, so `:core:data` publishes them next to
 * [IndexingStatusSource]; until then [FakeIndexEnvironmentSource] stands in.
 *
 * Like the status, it changes only on coarse steps: MB are whole numbers, and a download progress
 * tick is a new value at most about 4 Hz.
 *
 * @param consented the person said yes to search (consent sheet 1, or restored on reinstall).
 * @param online any network. [unmetered] is false on mobile data, metered Wi-Fi and roaming.
 * @param firstIndexComplete the first full index has finished once, ever (D22). Never goes back.
 * @param upgrading a re-index with a new model is running behind a working index.
 */
@Immutable
data class IndexEnvironment(
    val consented: Boolean = false,
    val charging: Boolean = false,
    val online: Boolean = true,
    val unmetered: Boolean = true,
    val freeMb: Int = 0,
    val packMb: Int = IndexProgress.DEFAULT_PACK_MB,
    val downloadedMb: Int = 0,
    val firstIndexComplete: Boolean = false,
    val upgrading: Boolean = false,
)

interface IndexEnvironmentSource {
    val environment: StateFlow<IndexEnvironment>
}

/** Test and demo source. */
class FakeIndexEnvironmentSource(initial: IndexEnvironment = IndexEnvironment()) :
    IndexEnvironmentSource {
    private val state = MutableStateFlow(initial)
    override val environment: StateFlow<IndexEnvironment> = state.asStateFlow()

    fun set(value: IndexEnvironment) {
        state.value = value
    }

    fun update(transform: (IndexEnvironment) -> IndexEnvironment) = state.update(transform)
}

/**
 * Maps the shared [IndexingStatus] plus device facts to the UI's [IndexProgress]. Pure.
 *
 * - No consent, or the runtime waiting for consent: [IndexPhase.Off].
 * - Model wait: Offline, Space and Wi-Fi are told apart from [env]; otherwise it's the download.
 * - Charger / battery / saver / thermal waits become pauses with their own reason. Charger means
 *   "needs power": before the first pass always, after it only while "Only while charging" is on.
 *   Whatever the runtime says, [ringStateOf] shows the charger wait until the first full index is
 *   done (D22).
 * - [IndexingPhase.Complete] is the first full index finished.
 */
fun progressOf(status: IndexingStatus, env: IndexEnvironment): IndexProgress {
    val first = env.firstIndexComplete || status.phase == IndexingPhase.Complete
    val visual = status.spaces.firstOrNull { it.space == IndexSpace.Visual }
    val understood = visual?.done ?: status.searchable
    val accessible = visual?.total ?: status.total

    val tooLittleSpace = env.freeMb > 0 && env.freeMb < env.packMb + IndexProgress.SPACE_MARGIN_MB
    val modelPending = env.downloadedMb < env.packMb

    val phase: IndexPhase =
        if (!env.consented || status.waitingFor == RuntimeWait.Consent) {
            IndexPhase.Off
        } else {
            when (status.phase) {
                IndexingPhase.Complete -> IndexPhase.Done
                IndexingPhase.Paused -> IndexPhase.Paused(PauseReason.User)
                IndexingPhase.Idle -> if (first) IndexPhase.Done else IndexPhase.Off
                IndexingPhase.Running,
                IndexingPhase.FinishingNow ->
                    if (modelPending) IndexPhase.Downloading else working(env)
                IndexingPhase.Waiting ->
                    when (status.waitingFor) {
                        RuntimeWait.Charger -> IndexPhase.Paused(PauseReason.Charger)
                        RuntimeWait.BatteryLow -> IndexPhase.Paused(PauseReason.Battery)
                        RuntimeWait.PowerSaver -> IndexPhase.Paused(PauseReason.Saver)
                        RuntimeWait.Thermal -> IndexPhase.Paused(PauseReason.Thermal)
                        RuntimeWait.Storage -> IndexPhase.Waiting(WaitReason.Space)
                        RuntimeWait.Model ->
                            when {
                                !env.online -> IndexPhase.Waiting(WaitReason.Offline)
                                tooLittleSpace -> IndexPhase.Waiting(WaitReason.Space)
                                !env.unmetered -> IndexPhase.Waiting(WaitReason.Wifi)
                                else -> IndexPhase.Downloading
                            }
                        RuntimeWait.DeviceInUse,
                        RuntimeWait.Consent,
                        null -> working(env)
                    }
            }
        }
    return IndexProgress(
        phase = phase,
        downloadedMb = env.downloadedMb.coerceIn(0, env.packMb),
        packMb = env.packMb,
        understood = understood,
        accessible = accessible,
        firstIndexComplete = first,
        charging = env.charging,
        freeMb = env.freeMb,
    )
}

private fun working(env: IndexEnvironment): IndexPhase =
    if (env.upgrading && env.firstIndexComplete) IndexPhase.Upgrade else IndexPhase.Understanding

/**
 * The UI's progress source over the shared contracts. Both inputs are already coarse and at most ~4
 * Hz; `distinctUntilChanged` drops equal results (for example a space tick that doesn't move the
 * visual count). Mapping runs on the collector's dispatcher, which should be Default.
 */
class IndexingProgressSource(
    status: IndexingStatusSource,
    environment: IndexEnvironmentSource,
    scope: CoroutineScope,
) : IndexProgressSource {
    override val progress: StateFlow<IndexProgress> =
        combine(status.status, environment.environment, ::progressOf)
            .distinctUntilChanged()
            .stateIn(
                scope,
                SharingStarted.WhileSubscribed(5_000),
                progressOf(status.status.value, environment.environment.value),
            )
}
