package app.luma.feature.editor.recipe

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeCodecTest {
    private val everyNode =
        EditRecipe(
            geometry =
                Geometry(
                    quarterTurns = 3,
                    flipH = true,
                    straighten = -7.5f,
                    crop = NormRect(0.4f, 0.55f, 0.5f, 0.6f),
                ),
            adjustments =
                Adjustments.Neutral.with(AdjustParam.Exposure, 0.25f)
                    .with(AdjustParam.Saturation, -0.5f)
                    .with(AdjustParam.Vignette, 1f),
        )

    @Test
    fun roundTripsEveryNodeType() {
        val nodes = everyNode.toNodes()
        val kinds = nodes.map { it::class }.toSet()
        assertEquals(
            setOf(
                EditNode.Rotate::class,
                EditNode.Flip::class,
                EditNode.Straighten::class,
                EditNode.Crop::class,
                EditNode.Adjust::class,
            ),
            kinds,
        )
        val text = RecipeCodec.encode(everyNode, "rev:42|4000x3000|1700000000")
        val decoded = RecipeCodec.decode(text)
        assertNotNull(decoded)
        assertEquals(everyNode, decoded!!.first)
        assertEquals("rev:42|4000x3000|1700000000", decoded.second)
    }

    @Test
    fun nodesUseTheOpDiscriminator() {
        val text = RecipeCodec.encode(everyNode, "fp")
        val root = RecipeCodec.json.parseToJsonElement(text).jsonObject
        val ops = root["nodes"]!!.jsonArray.map { it.jsonObject["op"]!!.jsonPrimitive.content }
        assertEquals(
            listOf("rotate", "flip", "straighten", "crop", "adjust", "adjust", "adjust"),
            ops,
        )
    }

    @Test
    fun identityEncodesToNoNodes() {
        assertTrue(EditRecipe.Identity.toNodes().isEmpty())
        val text = RecipeCodec.encode(EditRecipe.Identity, "fp")
        val root = RecipeCodec.json.parseToJsonElement(text) as JsonObject
        assertEquals(JsonArray(emptyList()), root["nodes"])
        assertEquals(EditRecipe.Identity to "fp", RecipeCodec.decode(text))
    }

    @Test
    fun newerSchemaDecodesToNull() {
        val newer =
            """{"schema":${RecipeDocument.SCHEMA + 1},"sourceFingerprint":"fp","nodes":[]}"""
        assertNull(RecipeCodec.decode(newer))
        val current = """{"schema":${RecipeDocument.SCHEMA},"sourceFingerprint":"fp","nodes":[]}"""
        assertEquals(EditRecipe.Identity to "fp", RecipeCodec.decode(current))
    }

    @Test
    fun garbageDecodesToNull() {
        assertNull(RecipeCodec.decode(""))
        assertNull(RecipeCodec.decode("not json"))
        assertNull(RecipeCodec.decode("{\"nodes\":"))
        assertNull(RecipeCodec.decode("[1,2,3]"))
        // Missing the required fingerprint.
        assertNull(RecipeCodec.decode("""{"nodes":[]}"""))
        // A wrongly typed field.
        assertNull(
            RecipeCodec.decode(
                """{"sourceFingerprint":"fp","nodes":[{"op":"rotate","quarterTurns":"x"}]}"""
            )
        )
    }

    @Test
    fun unknownNodeTypeFailsClosed() {
        val text =
            """{"sourceFingerprint":"fp","nodes":[{"op":"rotate","quarterTurns":1},{"op":"curves","pts":[]}]}"""
        assertNull(RecipeCodec.decode(text))
    }

    @Test
    fun unknownExtraKeysAreIgnored() {
        val text =
            """
            {"schema":1,"sourceFingerprint":"fp","future":{"a":1},
             "nodes":[
               {"op":"rotate","quarterTurns":1,"pivot":"centre"},
               {"op":"crop","rect":{"cx":0.5,"cy":0.5,"w":0.5,"h":0.25,"angle":3}},
               {"op":"adjust","param":"Contrast","value":0.3,"curve":"linear"}
             ]}
            """
                .trimIndent()
        val decoded = RecipeCodec.decode(text)
        assertNotNull(decoded)
        val r = decoded!!.first
        assertEquals(1, r.geometry.quarterTurns)
        assertEquals(NormRect(0.5f, 0.5f, 0.5f, 0.25f), r.geometry.crop)
        assertEquals(0.3f, r.adjustments[AdjustParam.Contrast], 1e-6f)
    }

    @Test
    fun decodeNormalisesOutOfRangeValues() {
        val text =
            """
            {"sourceFingerprint":"fp","nodes":[
              {"op":"rotate","quarterTurns":5},
              {"op":"straighten","degrees":90},
              {"op":"adjust","param":"Exposure","value":3}
            ]}
            """
                .trimIndent()
        val r = RecipeCodec.decode(text)!!.first
        assertEquals(1, r.geometry.quarterTurns)
        assertEquals(CropMath.MaxStraighten, r.geometry.straighten, 0f)
        assertEquals(1f, r.adjustments[AdjustParam.Exposure], 0f)
    }

    @Test
    fun editHistoryRoundTripsThroughRecipeJson() {
        val a =
            EditStep(
                everyNode,
                AspectChoice(RatioPreset.Custom, portrait = true, customW = 7, customH = 5),
            )
        val b =
            EditStep(
                EditRecipe(geometry = Geometry(quarterTurns = 1)),
                AspectChoice(RatioPreset.Square),
            )
        val c =
            EditStep(EditRecipe(adjustments = Adjustments.Neutral.with(AdjustParam.Tint, -0.2f)))
        val history = EditHistory(limit = 10).push(a).push(b).push(c).undo()
        val text = RecipeCodec.json.encodeToString(EditHistory.serializer(), history)
        val back = RecipeCodec.json.decodeFromString(EditHistory.serializer(), text)
        assertEquals(history, back)
        assertEquals(b, back.present)
        assertEquals(listOf(c), back.future)
        assertEquals(10, back.limit)

        val empty = EditHistory()
        assertEquals(
            empty,
            RecipeCodec.json.decodeFromString(
                EditHistory.serializer(),
                RecipeCodec.json.encodeToString(EditHistory.serializer(), empty),
            ),
        )
    }

    @Test
    fun adjustmentsIgnoreUnknownParams() {
        val text = """{"present":{"recipe":{"adjustments":{"Exposure":0.5,"Clarity":0.9}}}}"""
        val h = RecipeCodec.json.decodeFromString(EditHistory.serializer(), text)
        assertEquals(0.5f, h.present.recipe.adjustments[AdjustParam.Exposure], 0f)
    }
}
