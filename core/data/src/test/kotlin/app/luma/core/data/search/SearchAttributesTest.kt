package app.luma.core.data.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchAttributesTest {
    @Test
    fun compoundColourAndGarment() {
        assertEquals(SearchAttributes("black", "t-shirt"), SearchAttributes.parse("black tshirt"))
        assertEquals(
            SearchAttributes("black", "t-shirt"),
            SearchAttributes.parse("black t-shirt"),
        )
        assertEquals(SearchAttributes("black", "t-shirt"), SearchAttributes.parse("a black tee"))
        assertEquals(
            SearchAttributes("white", "t-shirt"),
            SearchAttributes.parse("white t shirt"),
        )
        assertEquals(SearchAttributes("red", "dress"), SearchAttributes.parse("red dress"))
        assertEquals(SearchAttributes("navy", "shirt"), SearchAttributes.parse("navy shirt"))
    }

    @Test
    fun canonicalLabelIsStableForEvidence() {
        assertEquals("black t-shirt", SearchAttributes.parse("BLACK T-SHIRT")!!.label)
        assertEquals("grey", SearchAttributes.parse("gray hoodie")!!.colour)
    }

    @Test
    fun ambiguousOrSingleAttributeQueriesStaySingleEmbedding() {
        assertNull(SearchAttributes.parse("black and white shirt"))
        assertNull(SearchAttributes.parse("navy blue shirt"))
        assertNull(SearchAttributes.parse("shirt and jeans"))
        assertNull(SearchAttributes.parse("black"))
        assertNull(SearchAttributes.parse("tshirt"))
        assertNull(SearchAttributes.parse("dog"))
        assertNull(SearchAttributes.parse("blackberry shirt"))
        assertNull(SearchAttributes.parse(null))
    }
}
