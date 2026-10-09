package app.luma.feature.editor.recipe

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

/**
 * One undoable state: the recipe plus the ratio lock that produced it, so undo also restores the
 * selected ratio tile.
 */
@Immutable
@Serializable
data class EditStep(
    val recipe: EditRecipe = EditRecipe.Identity,
    val aspect: AspectChoice = AspectChoice(),
)

/**
 * Undo/redo over immutable [EditStep]s. Steps are tiny (a few floats), so the whole stack is kept
 * and persisted with the draft. A push equal to the present is dropped (a tap that changed nothing
 * is not an undo step); a push clears the redo stack; the past is capped at [limit].
 */
@Immutable
@Serializable
data class EditHistory(
    val present: EditStep = EditStep(),
    val past: List<EditStep> = emptyList(),
    val future: List<EditStep> = emptyList(),
    val limit: Int = DefaultLimit,
) {
    val canUndo: Boolean
        get() = past.isNotEmpty()

    val canRedo: Boolean
        get() = future.isNotEmpty()

    fun push(step: EditStep): EditHistory {
        if (step == present) return this
        val newPast = (past + present).let { if (it.size > limit) it.drop(it.size - limit) else it }
        return copy(present = step, past = newPast, future = emptyList())
    }

    fun undo(): EditHistory =
        if (past.isEmpty()) this
        else copy(present = past.last(), past = past.dropLast(1), future = listOf(present) + future)

    fun redo(): EditHistory =
        if (future.isEmpty()) this
        else copy(present = future.first(), past = past + present, future = future.drop(1))

    companion object {
        const val DefaultLimit = 100

        fun startingAt(step: EditStep) = EditHistory(present = step)
    }
}
