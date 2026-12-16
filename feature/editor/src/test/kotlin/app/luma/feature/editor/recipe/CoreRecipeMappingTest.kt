package app.luma.feature.editor.recipe

import app.luma.core.model.AdjustParam as CoreAdjustParam
import app.luma.core.model.EditNode as CoreNode
import app.luma.core.model.EditRecipe as CoreRecipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreRecipeMappingTest {
    private val recipe =
        EditRecipe(
            geometry =
                Geometry(
                    quarterTurns = 1,
                    flipH = true,
                    straighten = 3.5f,
                    crop = NormRect(0.4f, 0.5f, 0.6f, 0.7f),
                ),
            adjustments =
                Adjustments.Neutral.with(AdjustParam.Exposure, 0.3f)
                    .with(AdjustParam.Vignette, -0.2f),
            markup = listOf(MarkupNode.Redact(RedactStyle.Solid, 0.5f, 0.5f, 0.1f, 0.1f)),
        )

    @Test
    fun curveAndEveryMixerChannelSurviveSharedAndJsonRoundTrips() {
        val values = FloatArray(Adjustments.Count) { (it + 1f) / Adjustments.Count }
        val edit = EditRecipe(adjustments = Adjustments.of(values))
        val core = CoreRecipeMapping.toCore(edit, "fp")
        assertEquals(
            CoreRecipeMapping.Decoded.Ok(edit),
            CoreRecipeMapping.fromCore(core, emptyList()),
        )
        assertEquals(edit to "fp", RecipeCodec.decode(RecipeCodec.encode(edit, "fp")))
    }

    @Test
    fun adjustParamsMatchTheSharedModelByName() {
        assertEquals(AdjustParam.entries.map { it.name }, CoreAdjustParam.entries.map { it.name })
    }

    @Test
    fun roundTripsGeometryAndAdjustWithMarkupFromTheSidecar() {
        val core = CoreRecipeMapping.toCore(recipe, "fp")
        assertEquals("fp", core.sourceFingerprint)
        assertTrue(core.nodes.none { it is CoreNode.Unsupported })
        val back = CoreRecipeMapping.fromCore(core, recipe.markup)
        assertEquals(CoreRecipeMapping.Decoded.Ok(recipe), back)
    }

    @Test
    fun markupOnlyEditKeepsAnAnchorNode() {
        val markupOnly = EditRecipe(markup = recipe.markup)
        val core = CoreRecipeMapping.toCore(markupOnly, "fp")
        assertTrue(!core.isIdentity)
        val back = CoreRecipeMapping.fromCore(core, recipe.markup) as CoreRecipeMapping.Decoded.Ok
        assertEquals(markupOnly, back.recipe)
    }

    @Test
    fun unsupportedNodeFailsClosed() {
        val core =
            CoreRecipe(
                sourceFingerprint = "fp",
                nodes = listOf(CoreNode.Rotate(1), CoreNode.Unsupported("curves")),
            )
        assertEquals(
            CoreRecipeMapping.Decoded.Unsupported("curves"),
            CoreRecipeMapping.fromCore(core),
        )
    }

    @Test
    fun signatureChangesWithTheNodes() {
        val a = CoreRecipeMapping.toCore(recipe, "fp")
        val b =
            CoreRecipeMapping.toCore(
                recipe.copy(geometry = recipe.geometry.copy(straighten = 1f)),
                "fp",
            )
        assertTrue(CoreRecipeMapping.signature(a) != CoreRecipeMapping.signature(b))
        assertEquals(
            CoreRecipeMapping.signature(a),
            CoreRecipeMapping.signature(CoreRecipeMapping.toCore(recipe, "other")),
        )
    }
}
