package app.luma.feature.editor.data

import app.luma.feature.editor.recipe.Adjustments
import app.luma.feature.editor.recipe.AspectChoice
import app.luma.feature.editor.recipe.EditHistory
import app.luma.feature.editor.recipe.EditRecipe
import app.luma.feature.editor.recipe.EditStep
import app.luma.feature.editor.recipe.Geometry
import app.luma.feature.editor.recipe.MarkupLimits
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.RecipeCodec
import java.util.IdentityHashMap
import kotlinx.serialization.Serializable

/**
 * The unsaved editing session, persisted on every commit so edits survive process death: the whole
 * undo history (so undo still works after a restore) and the mode. [mode] is the `EditorMode` name.
 */
data class EditorDraft(val fingerprint: String, val history: EditHistory, val mode: String)

/**
 * Compact draft format. Undo steps share markup nodes (a step only adds or removes a few), so
 * markup is stored once in a node table and steps refer to it by index: the file grows with the
 * markup, not with markup × steps. Encoding and decoding allocate and parse; call them off the main
 * thread.
 */
object DraftCodec {
    private const val VERSION = 1

    @Serializable
    private class Doc(
        val v: Int = VERSION,
        val fingerprint: String,
        val mode: String,
        val limit: Int = EditHistory.DefaultLimit,
        val table: List<MarkupNode> = emptyList(),
        val present: Step,
        val past: List<Step> = emptyList(),
        val future: List<Step> = emptyList(),
    )

    @Serializable
    private class Step(
        val geometry: Geometry = Geometry.Identity,
        val adjustments: Adjustments = Adjustments.Neutral,
        val aspect: AspectChoice = AspectChoice(),
        val markup: List<Int> = emptyList(),
    )

    fun encode(draft: EditorDraft): String {
        val index = IdentityHashMap<MarkupNode, Int>()
        val table = ArrayList<MarkupNode>()
        fun step(s: EditStep): Step {
            val refs =
                s.recipe.markup.map { n ->
                    index.getOrPut(n) {
                        table += n
                        table.size - 1
                    }
                }
            return Step(s.recipe.geometry, s.recipe.adjustments, s.aspect, refs)
        }
        val h = draft.history
        val doc =
            Doc(
                fingerprint = draft.fingerprint,
                mode = draft.mode,
                limit = h.limit,
                present = step(h.present),
                past = h.past.map(::step),
                future = h.future.map(::step),
                table = table,
            )
        return RecipeCodec.json.encodeToString(Doc.serializer(), doc)
    }

    /** Null for a corrupt, newer or otherwise unreadable draft (the editor then starts clean). */
    fun decode(text: String): EditorDraft? =
        runCatching {
                val doc = RecipeCodec.json.decodeFromString(Doc.serializer(), text)
                if (doc.v > VERSION) return null
                val table = doc.table.map { MarkupLimits.sanitize(it) }
                fun step(s: Step): EditStep {
                    val markup = s.markup.mapNotNull { table.getOrNull(it) }
                    return EditStep(EditRecipe(s.geometry, s.adjustments, markup), s.aspect)
                }
                EditorDraft(
                    fingerprint = doc.fingerprint,
                    history =
                        EditHistory(
                            present = step(doc.present),
                            past = doc.past.map(::step),
                            future = doc.future.map(::step),
                            limit = doc.limit.coerceIn(1, EditHistory.DefaultLimit),
                        ),
                    mode = doc.mode,
                )
            }
            .getOrNull()

    @Serializable
    private class Sidecar(val signature: String, val markup: List<MarkupNode> = emptyList())

    /** Markup sidecar payload (see `EditorDraftStore.saveMarkup`). */
    fun encodeSidecar(signature: String, markup: List<MarkupNode>): String =
        RecipeCodec.json.encodeToString(Sidecar.serializer(), Sidecar(signature, markup))

    /** (signature, markup), or null when unreadable. */
    fun decodeSidecar(text: String): Pair<String, List<MarkupNode>>? =
        runCatching {
                val doc = RecipeCodec.json.decodeFromString(Sidecar.serializer(), text)
                doc.signature to doc.markup.mapNotNull { MarkupLimits.sanitize(it) }
            }
            .getOrNull()
}
