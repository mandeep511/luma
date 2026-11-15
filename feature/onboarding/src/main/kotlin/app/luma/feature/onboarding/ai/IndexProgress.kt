package app.luma.feature.onboarding.ai

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Why the download hasn't started (first-run.md §9.1 "Waiting"). */
enum class WaitReason {
    Wifi,
    Offline,
    Space,
}

/**
 * Why understanding is paused. [Charger] is a wait for power: always before the first full index
 * (D22), and after it when "Only while charging" is on. [Battery] is a top-up waiting for the user
 * threshold, which only exists after the first index.
 */
enum class PauseReason {
    User,
    Thermal,
    Saver,
    Charger,
    Battery,
}

/** What the runtime is doing. Immutable; each phase change is a new value. */
@Immutable
sealed interface IndexPhase {
    /** No consent yet (or turned off). */
    data object Off : IndexPhase

    data class Waiting(val reason: WaitReason) : IndexPhase

    data object Downloading : IndexPhase

    data object Understanding : IndexPhase

    data class Paused(val reason: PauseReason) : IndexPhase

    data object Done : IndexPhase

    /** Re-index with a new model. Search keeps working on the old index meanwhile. */
    data object Upgrade : IndexPhase
}

/**
 * One snapshot of the ML runtime's progress. The runtime doesn't exist yet; this is the contract it
 * will publish as a `StateFlow` (first-run.md §16.1). The UI never reads it in composition: rings
 * and bars read it in draw, numbers in [app.luma.feature.onboarding.ui.LiveCount] leaves.
 *
 * @param downloadedMb pack bytes on disk, whole MB.
 * @param packMb pack size from the manifest.
 * @param understood accessible photos with an embedding.
 * @param accessible photos the app can read (the denominator).
 * @param firstIndexComplete the first full index has finished (D22). Until then the ring never
 *   completes and the work runs only on the charger.
 * @param charging the device is on power.
 * @param freeMb free storage, for the "needs space" copy.
 */
@Immutable
data class IndexProgress(
    val phase: IndexPhase,
    val downloadedMb: Int = 0,
    val packMb: Int = DEFAULT_PACK_MB,
    val understood: Int = 0,
    val accessible: Int = 0,
    val firstIndexComplete: Boolean = false,
    val charging: Boolean = false,
    val freeMb: Int = 0,
) {
    companion object {
        /** Publisher's figure for the search pack (first-run.md §8.2). Show the manifest value. */
        const val DEFAULT_PACK_MB = 388

        /** Free-space margin on top of the pack (first-run.md §8.2 low storage). */
        const val SPACE_MARGIN_MB = 32

        val Off = IndexProgress(IndexPhase.Off)
    }
}

/** What the ML runtime exposes to the UI. */
interface IndexProgressSource {
    val progress: StateFlow<IndexProgress>
}

/** Test and demo source: set or update the value directly. */
class FakeIndexProgressSource(initial: IndexProgress = IndexProgress.Off) : IndexProgressSource {
    private val state = MutableStateFlow(initial)
    override val progress: StateFlow<IndexProgress> = state.asStateFlow()

    fun set(value: IndexProgress) {
        state.value = value
    }

    fun update(transform: (IndexProgress) -> IndexProgress) = state.update(transform)
}
