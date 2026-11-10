package app.luma.feature.editor.recipe

import app.luma.core.model.AdjustParam as CoreAdjustParam
import app.luma.core.model.EditNode as CoreNode
import app.luma.core.model.EditRecipe as CoreRecipe
import app.luma.core.model.NormRect as CoreRect

/**
 * Maps between the editor's internal recipe and the shared `app.luma.core.model.EditRecipe` (which
 * `EditRepository` persists) by node and parameter *name*, as docs/architecture/contracts.md asks.
 *
 * Geometry and adjust nodes map one to one. The shared model has no markup nodes yet, so markup
 * travels beside the shared recipe: [toCore] drops it and [fromCore] takes it back from the
 * editor's markup sidecar, keyed by [signature] of the shared nodes so a sidecar can never attach
 * to a different version (see `EditorDraftStore.loadMarkup`). When `:core:model` gains markup
 * nodes, map them here and retire the sidecar.
 */
object CoreRecipeMapping {
    sealed interface Decoded {
        data class Ok(val recipe: EditRecipe) : Decoded

        /**
         * The recipe has a node this build can't apply; it must not be edited or partly applied.
         */
        data class Unsupported(val op: String) : Decoded
    }

    /**
     * The shared recipe for [recipe]. A markup-only edit gets a full-frame crop node as an anchor:
     * an empty shared recipe means "revert", which would drop the markup.
     */
    fun toCore(recipe: EditRecipe, sourceFingerprint: String): CoreRecipe {
        val nodes = ArrayList<CoreNode>()
        for (n in recipe.toNodes()) {
            when (n) {
                is EditNode.Rotate -> nodes += CoreNode.Rotate(n.quarterTurns)
                is EditNode.Flip -> nodes += CoreNode.Flip(n.horizontal)
                is EditNode.Straighten -> nodes += CoreNode.Straighten(n.degrees)
                is EditNode.Crop -> nodes += CoreNode.Crop(n.rect.toCore())
                is EditNode.Adjust -> nodes += CoreNode.Adjust(n.param.toCore(), n.value)
                is MarkupNode -> Unit // Carried by the sidecar.
            }
        }
        if (nodes.isEmpty() && recipe.markup.isNotEmpty()) nodes += CoreNode.Crop(CoreRect.Full)
        return CoreRecipe(sourceFingerprint = sourceFingerprint, nodes = nodes.toList())
    }

    /** The internal recipe for [core], with [markup] from the sidecar (empty when none). */
    fun fromCore(core: CoreRecipe, markup: List<MarkupNode> = emptyList()): Decoded {
        val nodes = ArrayList<EditNode>(core.nodes.size + markup.size)
        for (n in core.nodes) {
            when (n) {
                is CoreNode.Rotate -> nodes += EditNode.Rotate(n.quarterTurns)
                is CoreNode.Flip -> nodes += EditNode.Flip(n.horizontal)
                is CoreNode.Straighten -> nodes += EditNode.Straighten(n.degrees)
                is CoreNode.Crop -> nodes += EditNode.Crop(n.rect.toInternal())
                is CoreNode.Adjust -> {
                    val p =
                        AdjustParam.entries.firstOrNull { it.name == n.param.name }
                            ?: return Decoded.Unsupported("adjust:${n.param.name}")
                    nodes += EditNode.Adjust(p, n.value)
                }
                is CoreNode.Unsupported -> return Decoded.Unsupported(n.op)
            }
        }
        nodes.addAll(markup)
        return Decoded.Ok(recipeOf(nodes))
    }

    /**
     * Identity of a shared recipe's nodes, for keying the markup sidecar. Data-class `toString` of
     * the nodes is deterministic for a given build and value set.
     */
    fun signature(core: CoreRecipe): String = core.nodes.joinToString(separator = "|")

    private fun NormRect.toCore() = CoreRect(cx, cy, w, h)

    private fun CoreRect.toInternal() = NormRect(cx, cy, w, h)

    private fun AdjustParam.toCore(): CoreAdjustParam =
        CoreAdjustParam.entries.first { it.name == name }
}
