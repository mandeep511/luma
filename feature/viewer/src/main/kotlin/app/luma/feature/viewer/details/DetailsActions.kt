package app.luma.feature.viewer.details

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import app.luma.core.model.MediaId
import app.luma.core.model.PersonCorrection
import app.luma.core.model.WatermarkService
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

/** A named person offered by "It's someone else…" / "Same as someone you've named…". */
@Immutable data class PersonChoice(val id: Long, val name: String, val photoCount: Int)

/** Why one photo's whole-image understanding did not produce a committed index entry. */
enum class UnderstandFailure {
    /** The runtime is not connected right now. */
    RuntimeUnavailable,

    /** The photo cannot be understood here (remote, video, hidden or inaccessible). */
    NotEligible,

    /** Queueing threw; nothing was promised. */
    Error,
}

/**
 * Truthful state of one photo's whole-image understanding. "Done" means the catalog holds a
 * committed image vector for this exact revision; queued/working never mean understood.
 */
@Immutable
sealed interface PhotoUnderstanding {
    data object Idle : PhotoUnderstanding

    /** The viewport item is in the durable ledger but the runtime is not running it now. */
    data object Queued : PhotoUnderstanding

    /** The runtime is processing the bulk queue; this photo's result is not committed yet. */
    data object Working : PhotoUnderstanding

    /** The catalog has committed the current revision's image vector. */
    data object Done : PhotoUnderstanding

    data class Failed(val reason: UnderstandFailure) : PhotoUnderstanding

    /** Understanding consent is off. */
    data object NeedsConsent : PhotoUnderstanding

    /** The verified search pack is not on disk. */
    data object NeedsModel : PhotoUnderstanding
}

/** Shared idle state for previews and fakes that do not model understanding. */
private val IdleUnderstanding: StateFlow<PhotoUnderstanding> =
    kotlinx.coroutines.flow.MutableStateFlow<PhotoUnderstanding>(PhotoUnderstanding.Idle)

/**
 * Commands the story sheet issues. The viewer's ViewModel implements them on its own scope, so a
 * correction or revert commits even if the user leaves at once; results come back as snackbars
 * (with Undo) through the viewer, never by rebuilding the sheet. Every method returns at once and
 * never blocks the main thread.
 */
@Stable
interface DetailsActions {
    /** Per-photo "Remove location from shared copies". Never edits the file. */
    fun setRemoveLocation(id: MediaId, remove: Boolean)

    fun revertEdits(id: MediaId)

    fun reapplyEdits(id: MediaId)

    /** "Index this photo for search": whole-image understanding for this item. */
    fun understandNow(id: MediaId)

    /**
     * Live whole-image understanding state for [id]. Read in the smallest leaf that shows it;
     * "Done" is catalog truth, never an optimistic timer.
     */
    fun understanding(id: MediaId): StateFlow<PhotoUnderstanding> = IdleUnderstanding

    /** Applies a people correction for one face; [personName] is the name the snackbar uses. */
    fun correct(correction: PersonCorrection, personName: String?)

    /** Names an unnamed group, or makes this face a new named person when it has no group yet. */
    fun nameFace(person: DetailsPerson, name: String)

    /** The user's own watermark-check result after the browser hand-off. */
    fun recordWatermarkCheck(id: MediaId, service: WatermarkService, found: Boolean)

    /** Banner "Try again": re-reads metadata and provenance for this item. */
    fun recheck(id: MediaId)

    /**
     * Opens the on-photo text selection overlay for [id]. The viewer collects
     * [textSelectionRequests] and owns the overlay; the sheet only expresses the intent.
     */
    fun selectText(id: MediaId) = Unit

    /** One-shot requests from details ("Select text"). Empty in previews and fakes. */
    fun textSelectionRequests(): Flow<MediaId> = flowOf()

    /** Named people for the move/merge pickers, best first. Cold; collected only while shown. */
    fun peopleChoices(): Flow<ImmutableList<PersonChoice>>

    companion object {
        /** No-op actions for previews and screenshot tests. */
        val None: DetailsActions =
            object : DetailsActions {
                override fun setRemoveLocation(id: MediaId, remove: Boolean) = Unit

                override fun revertEdits(id: MediaId) = Unit

                override fun reapplyEdits(id: MediaId) = Unit

                override fun understandNow(id: MediaId) = Unit

                override fun correct(correction: PersonCorrection, personName: String?) = Unit

                override fun nameFace(person: DetailsPerson, name: String) = Unit

                override fun recordWatermarkCheck(
                    id: MediaId,
                    service: WatermarkService,
                    found: Boolean,
                ) = Unit

                override fun recheck(id: MediaId) = Unit

                override fun peopleChoices(): Flow<ImmutableList<PersonChoice>> =
                    flowOf(persistentListOf())
            }
    }
}
