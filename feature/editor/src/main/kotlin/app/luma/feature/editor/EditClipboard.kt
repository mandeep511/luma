package app.luma.feature.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.luma.feature.editor.recipe.Adjustments
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/**
 * The edits copied from one photo and pasted into another: the Adjust values (light, colour,
 * detail), which include a Look because a Look is an [Adjustments]. App-scope so the copy survives
 * leaving the editor and opening the next photo; memory only, because this is a working gesture,
 * not a saved document. Crop, straighten and markup are deliberately not carried: they belong to
 * the photo they were drawn on, and pasting a crop across photos is how a batch edit ruins a set.
 */
@Inject
@SingleIn(AppScope::class)
class EditClipboard {
    var adjustments: Adjustments? by mutableStateOf(null)
        private set

    /** The photo the edits came from, for the menu's supporting line. */
    var sourceName: String? by mutableStateOf(null)
        private set

    val hasEdits: Boolean
        get() = adjustments?.isNeutral == false

    /** A neutral set is not worth pasting; storing it would enable a verb that changes nothing. */
    fun copy(values: Adjustments, sourceName: String?) {
        val worthKeeping = !values.isNeutral
        adjustments = if (worthKeeping) values else null
        this.sourceName = if (worthKeeping) sourceName else null
    }
}
