package app.luma.core.data

import app.luma.core.data.json.EditRecipeCodec
import app.luma.core.data.json.SearchQueryCodec
import app.luma.core.data.search.DatePhrases
import app.luma.core.data.search.SearchEngine
import app.luma.core.model.AdjustParam
import app.luma.core.model.AiFilter
import app.luma.core.model.EditNode
import app.luma.core.model.EditRecipe
import app.luma.core.model.FolderId
import app.luma.core.model.ImageQuery
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.NormBox
import app.luma.core.model.NormRect
import app.luma.core.model.PersonId
import app.luma.core.model.SearchQuery
import app.luma.core.model.SearchScope
import app.luma.core.model.TimeRange
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure codecs and parsers (no Android). */
class CodecsTest {
    @Test
    fun recipeRoundTripsEveryNode() {
        val recipe =
            EditRecipe(
                sourceFingerprint = "r1-s2-m3-4x5",
                nodes =
                    listOf(
                        EditNode.Rotate(1),
                        EditNode.Flip(horizontal = true),
                        EditNode.Straighten(2.5f),
                        EditNode.Crop(NormRect(0.4f, 0.5f, 0.6f, 0.7f)),
                        EditNode.Adjust(AdjustParam.Exposure, 0.25f),
                    ),
            )
        assertEquals(recipe, EditRecipeCodec.decode(EditRecipeCodec.encode(recipe)))
        assertEquals(5, EditRecipeCodec.stepCount(recipe))
    }

    @Test
    fun unknownNodesDecodeAsUnsupported() {
        val json =
            """{"schema":2,"fp":"x","nodes":[{"op":"relight","k":1},{"op":"adjust","param":"Glow","value":1}]}"""
        val recipe = EditRecipeCodec.decode(json)!!
        assertTrue(recipe.hasUnsupported)
        assertEquals(EditNode.Unsupported("relight"), recipe.nodes[0])
        assertEquals(EditNode.Unsupported("adjust:Glow"), recipe.nodes[1])
    }

    @Test
    fun malformedRecipeIsNull() {
        assertNull(EditRecipeCodec.decode("not json"))
        assertNull(EditRecipeCodec.decode("""{"schema":1}"""))
    }

    @Test
    fun searchQueryRoundTrips() {
        val q =
            SearchQuery(
                text = "goa beach",
                image = ImageQuery(MediaId(7), NormBox(0.1f, 0.2f, 0.3f, 0.4f)),
                scope =
                    SearchScope(
                        people = setOf(PersonId(2), PersonId(1)),
                        time = TimeRange(10, 20),
                        folders = setOf(FolderId(3)),
                        kinds = setOf(MediaKind.Image),
                        favoritesOnly = true,
                        ai = AiFilter.AnyAi,
                        includeAiEstimates = true,
                        hasText = true,
                    ),
                moreLike = listOf(MediaId(9)),
            )
        assertEquals(q, SearchQueryCodec.decode(SearchQueryCodec.encode(q)))
    }

    @Test
    fun recentKeyIgnoresCaseAndSpacing() {
        assertEquals(
            SearchQueryCodec.key(SearchQuery(text = "Goa  Beach")),
            SearchQueryCodec.key(SearchQuery(text = " goa beach ")),
        )
    }

    @Test
    fun ftsExpressionQuotesPrefixTerms() {
        assertEquals("\"goa\"* \"2026\"*", SearchEngine.ftsExpression("goa, 2026!"))
        assertNull(SearchEngine.ftsExpression("  !! "))
    }

    @Test
    fun snippetMarkersBecomeRanges() {
        val e =
            SearchEngine.snippetEvidence("boarding \u0001pass\u0002 to goa")
                as app.luma.core.model.SearchEvidence.Text
        assertEquals("boarding pass to goa", e.snippet)
        assertEquals(listOf(9 until 13), e.ranges)
    }

    @Test
    fun datePhrases() {
        val aug = DatePhrases.parse("August 2026", ZoneOffset.UTC)
        assertNotNull(aug)
        assertEquals(1_785_542_400_000L, aug!!.fromMillis) // 2026-08-01T00:00Z
        assertEquals(1_788_220_800_000L - 1, aug.toMillis) // 2026-09-01T00:00Z - 1
        assertNotNull(DatePhrases.parse("2024", ZoneOffset.UTC))
        assertNotNull(DatePhrases.parse("24 aug 2026", ZoneOffset.UTC))
        assertNull(DatePhrases.parse("sunset at goa", ZoneOffset.UTC))
        assertNull(DatePhrases.parse("augustus 2026", ZoneOffset.UTC))
    }
}
