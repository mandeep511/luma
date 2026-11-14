package app.luma.core.data.search

import app.luma.core.model.MatchStrength
import app.luma.core.model.MediaId
import app.luma.core.model.MediaKind
import app.luma.core.model.SearchEvidence
import app.luma.core.model.SearchHit
import org.junit.Assert.assertEquals
import org.junit.Test

class HybridRankerTest {
    private fun hit(id: Long, vararg evidence: SearchEvidence) =
        SearchHit(
            mediaId = MediaId(id),
            uri = "content://media/$id",
            kind = MediaKind.Image,
            revision = 1,
            orientationDegrees = 0,
            durationMillis = 0,
            score = 0f,
            evidence = evidence.toList(),
        )

    @Test
    fun exactNameBeatsPathAndFuzzyAndSemantic() {
        val namePath = hit(1, SearchEvidence.Metadata("File name", "aadhaar_1.jpg"))
        val fuzzyName = hit(2, SearchEvidence.Metadata("File name", "aadhar_2.jpg"))
        val pathOnly = hit(4, SearchEvidence.Metadata("Folder", "Pictures/aadhaar"))
        val semantic = hit(3, SearchEvidence.Visual(MatchStrength.Strong))
        val fused =
            HybridRanker.fuse(
                lexical =
                    listOf(
                        SourceList(LexicalSource.Name, MatchKind.Exact, listOf(namePath)),
                        SourceList(LexicalSource.Path, MatchKind.Exact, listOf(pathOnly)),
                        SourceList(LexicalSource.Name, MatchKind.Fuzzy, listOf(fuzzyName)),
                    ),
                semantic = listOf(semantic),
                limit = 10,
            )
        assertEquals(listOf(1L, 3L, 2L, 4L), fused.map { it.mediaId.value })
    }

    @Test
    fun moreMatchedTokensWinAtTheSameRank() {
        val all = hit(5, SearchEvidence.Metadata("File name", "aadhaar card.jpg"))
        val one = hit(6, SearchEvidence.Metadata("File name", "aadhaar.jpg"))
        val fused =
            HybridRanker.fuse(
                lexical =
                    listOf(
                        SourceList(
                            LexicalSource.Name,
                            MatchKind.Exact,
                            listOf(all, one),
                            listOf(1f, 0.5f),
                        )
                    ),
                semantic = emptyList(),
                limit = 10,
            )
        assertEquals(listOf(5L, 6L), fused.map { it.mediaId.value })
    }

    @Test
    fun tiesAreStableByMediaId() {
        val a = hit(9, SearchEvidence.Metadata("File name", "same.jpg"))
        val b = hit(7, SearchEvidence.Metadata("File name", "same.jpg"))
        val fused =
            HybridRanker.fuse(
                lexical =
                    listOf(
                        SourceList(LexicalSource.Name, MatchKind.Exact, listOf(a, b))
                    ),
                semantic = emptyList(),
                limit = 10,
            )
        // Same source/rank impossible for two rows; force an exact score tie through two sources.
        val tie =
            HybridRanker.fuse(
                lexical =
                    listOf(
                        SourceList(LexicalSource.Name, MatchKind.Exact, listOf(a)),
                        SourceList(LexicalSource.Name, MatchKind.Exact, listOf(b)),
                    ),
                semantic = emptyList(),
                limit = 10,
            )
        assertEquals(setOf(9L, 7L), fused.map { it.mediaId.value }.toSet())
        assertEquals(listOf(7L, 9L), tie.map { it.mediaId.value })
    }

    @Test
    fun semanticIsBelowExactLexicalAndAbovePath() {
        val name = hit(1, SearchEvidence.Metadata("File name", "aadhaar.jpg"))
        val path = hit(2, SearchEvidence.Metadata("Folder", "Pictures/aadhaar"))
        val semantic = hit(3, SearchEvidence.Visual(MatchStrength.Strong))
        val fused =
            HybridRanker.fuse(
                lexical =
                    listOf(
                        SourceList(LexicalSource.Name, MatchKind.Exact, listOf(name)),
                        SourceList(LexicalSource.Path, MatchKind.Exact, listOf(path)),
                    ),
                semantic = listOf(semantic),
                limit = 10,
            )
        assertEquals(listOf(1L, 3L, 2L), fused.map { it.mediaId.value })
    }
}
