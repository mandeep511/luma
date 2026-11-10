package app.luma.feature.editor.data

import app.luma.feature.editor.recipe.AspectChoice
import app.luma.feature.editor.recipe.EditHistory
import app.luma.feature.editor.recipe.EditRecipe
import app.luma.feature.editor.recipe.EditStep
import app.luma.feature.editor.recipe.Geometry
import app.luma.feature.editor.recipe.MarkupNode
import app.luma.feature.editor.recipe.RatioPreset
import app.luma.feature.editor.recipe.RecipeCodec
import app.luma.feature.editor.recipe.RedactStyle
import app.luma.feature.editor.recipe.StrokeTool
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class DraftCodecTest {
    private val stroke =
        MarkupNode.Stroke(StrokeTool.Pen, -1, 0.006f, floatArrayOf(0.1f, 0.1f, 0.2f, 0.3f))
    private val text = MarkupNode.Text("Hi", -1, 0.04f, 0.5f, 0.5f)
    private val redact = MarkupNode.Redact(RedactStyle.Blur, 0.3f, 0.3f, 0.1f, 0.05f, 2f)

    private fun history(): EditHistory {
        val a = EditStep(EditRecipe(markup = listOf(stroke)))
        val b =
            EditStep(EditRecipe(markup = listOf(stroke, text)), AspectChoice(RatioPreset.Square))
        val c =
            EditStep(
                EditRecipe(
                    geometry = Geometry(quarterTurns = 2),
                    markup = listOf(stroke, text, redact),
                )
            )
        return EditHistory().push(a).push(b).push(c).undo()
    }

    @Test
    fun roundTripsTheWholeHistory() {
        val draft = EditorDraft("fp", history(), "Markup")
        val back = DraftCodec.decode(DraftCodec.encode(draft))
        assertEquals(draft, back)
    }

    @Test
    fun sharedNodesAreStoredOnceAndStaySharedAfterDecode() {
        val text = DraftCodec.encode(EditorDraft("fp", history(), "Frame"))
        val table = RecipeCodec.json.parseToJsonElement(text).jsonObject["table"]!!.jsonArray
        assertEquals(3, table.size)
        val back = DraftCodec.decode(text)!!.history
        assertSame(back.present.recipe.markup[0], back.past.last().recipe.markup[0])
    }

    @Test
    fun corruptDraftDecodesToNull() {
        assertNull(DraftCodec.decode("{"))
        assertNull(DraftCodec.decode("""{"v":99,"fingerprint":"fp","mode":"Frame","present":{}}"""))
    }

    @Test
    fun sidecarKeepsItsSignature() {
        val s = DraftCodec.encodeSidecar("sig", listOf(text, redact))
        assertEquals("sig" to listOf(text, redact), DraftCodec.decodeSidecar(s))
    }
}
