package app.luma.feature.viewer.details

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import app.luma.core.model.MediaId
import app.luma.core.model.PersonCorrection
import app.luma.core.model.WatermarkService
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** A named person offered by "It's someone else…" / "Same as someone you've named…". */
@Immutable data class PersonChoice(val id: Long, val name: String, val photoCount: Int)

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

    /** "Understand this photo now": face analysis for this item at visible priority. */
    fun understandNow(id: MediaId)

    /** Applies a people correction for one face; [personName] is the name the snackbar uses. */
    fun correct(correction: PersonCorrection, personName: String?)

    /** Names an unnamed group, or makes this face a new named person when it has no group yet. */
    fun nameFace(person: DetailsPerson, name: String)

    /** The user's own watermark-check result after the browser hand-off. */
    fun recordWatermarkCheck(id: MediaId, service: WatermarkService, found: Boolean)

    /** Banner "Try again": re-reads metadata and provenance for this item. */
    fun recheck(id: MediaId)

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
