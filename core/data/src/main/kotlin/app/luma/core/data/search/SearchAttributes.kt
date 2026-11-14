package app.luma.core.data.search

/**
 * A query that names both a colour and a garment/object ("black tshirt", "red dress").
 *
 * One embedding cannot reliably bind the two: on the owner's 1,050-vector index a teal t-shirt
 * ranked 0.725 for "black tshirt" while the actual black t-shirt ranked 0.727 — a 0.002 gap, far
 * inside any useful top band. The hybrid path therefore scores the image against the full phrase
 * and against each attribute separately, and requires both attribute signals.
 */
public data class SearchAttributes(val colour: String, val item: String) {
    /** Human-readable form for evidence: "black t-shirt". */
    public val label: String
        get() = "$colour $item"

    /**
     * Conservative parser for multi-attribute visual queries. Only a single colour and a single
     * garment/object trigger the hybrid path; "black and white shirt" or "shirt and jeans" stay on
     * the normal single-embedding path rather than guessing which attribute wins.
     */
    public companion object {
    private data class ColourWord(val word: String, val canonical: String)

    private data class ItemPattern(val pattern: Regex, val canonical: String)

    private val COLOURS =
        listOf(
            ColourWord("black", "black"),
            ColourWord("white", "white"),
            ColourWord("red", "red"),
            ColourWord("blue", "blue"),
            ColourWord("green", "green"),
            ColourWord("yellow", "yellow"),
            ColourWord("orange", "orange"),
            ColourWord("purple", "purple"),
            ColourWord("pink", "pink"),
            ColourWord("brown", "brown"),
            ColourWord("grey", "grey"),
            ColourWord("gray", "grey"),
            ColourWord("beige", "beige"),
            ColourWord("navy", "navy"),
            ColourWord("teal", "teal"),
            ColourWord("maroon", "maroon"),
            ColourWord("gold", "gold"),
            ColourWord("golden", "gold"),
            ColourWord("silver", "silver"),
        )

    /** Longest forms first: "t shirt" must win over "shirt". */
    private val ITEMS =
        listOf(
            ItemPattern(Regex("\\bt\\s?shirt(s)?\\b"), "t-shirt"),
            ItemPattern(Regex("\\btee(s)?\\b"), "t-shirt"),
            ItemPattern(Regex("\\bhoodie(s)?\\b"), "hoodie"),
            ItemPattern(Regex("\\bsweatshirt(s)?\\b"), "sweatshirt"),
            ItemPattern(Regex("\\bswimsuit(s)?\\b"), "swimsuit"),
            ItemPattern(Regex("\\bbikini(s)?\\b"), "bikini"),
            ItemPattern(Regex("\\bblouse(s)?\\b"), "blouse"),
            ItemPattern(Regex("\\bdress(es)?\\b"), "dress"),
            ItemPattern(Regex("\\bshirt(s)?\\b"), "shirt"),
            ItemPattern(Regex("\\btop(s)?\\b"), "top"),
            ItemPattern(Regex("\\bjacket(s)?\\b"), "jacket"),
            ItemPattern(Regex("\\bcoat(s)?\\b"), "coat"),
            ItemPattern(Regex("\\bjeans\\b"), "jeans"),
            ItemPattern(Regex("\\btrousers\\b"), "trousers"),
            ItemPattern(Regex("\\bpants\\b"), "trousers"),
            ItemPattern(Regex("\\bskirt(s)?\\b"), "skirt"),
            ItemPattern(Regex("\\bshorts\\b"), "shorts"),
            ItemPattern(Regex("\\bsaree(s)?\\b|\\bsari(s)?\\b"), "saree"),
            ItemPattern(Regex("\\bkurta(s)?\\b"), "kurta"),
            ItemPattern(Regex("\\bsuit(s)?\\b"), "suit"),
            ItemPattern(Regex("\\bcap(s)?\\b"), "cap"),
            ItemPattern(Regex("\\bhat(s)?\\b"), "hat"),
        )

    private val DASHES = Regex("[-‐‑–—]")
    private val NON_WORD = Regex("[^a-z0-9\\s]")
    private val SPACES = Regex("\\s+")

    public fun parse(text: String?): SearchAttributes? {
        val raw = text?.lowercase()?.replace(DASHES, " ")?.replace(NON_WORD, " ") ?: return null
        val normal = raw.replace(SPACES, " ").trim()
        if (normal.isEmpty()) return null

        val colours =
            COLOURS.filter { c ->
                Regex("\\b${Regex.escape(c.word)}\\b").containsMatchIn(normal)
            }
        if (colours.size != 1) return null
        val colour = colours.single().canonical

        // Match one garment, then remove its span before looking for another. "t shirt" must not
        // also match "shirt"; "shirt and jeans" must still report two different garments.
        var remaining = normal
        var item: String? = null
        for (candidate in ITEMS) {
            val match = candidate.pattern.find(remaining) ?: continue
            if (item != null && item != candidate.canonical) return null
            item = candidate.canonical
            remaining = remaining.replaceRange(match.range, " ".repeat(match.value.length))
        }
        return SearchAttributes(colour, item ?: return null)
    }
    }
}
