package app.luma.feature.memories.state

import app.luma.core.model.MediaId
import app.luma.feature.memories.MemoryFixtures
import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryResumeTest {

    @Test
    fun firstUnseenByRank_notIndex() {
        val card =
            MemoryFixtures.card(count = 3, seen = 1, resumeRank = 1_000, resumeMediaId = MediaId(2))
        val items = (0 until 3).map { MemoryFixtures.item(it) }
        assertEquals(1, MemoryResume.index(card, items))
    }

    @Test
    fun missingMedia_resumesAtTheNextLaterRank() {
        val card =
            MemoryFixtures.card(
                count = 3,
                seen = 1,
                resumeRank = 1_500,
                resumeMediaId = MediaId(99),
            )
        val items = (0 until 3).map { MemoryFixtures.item(it) }
        assertEquals(2, MemoryResume.index(card, items))
    }

    @Test
    fun allSeen_opensAtTheStart() {
        val card = MemoryFixtures.card(count = 3, seen = 3, resumeRank = null, resumeMediaId = null)
        assertEquals(0, MemoryResume.index(card, (0 until 3).map { MemoryFixtures.item(it) }))
    }

    @Test
    fun firstUnseen_whenTheEngineHasNoResumeId() {
        val card = MemoryFixtures.card(count = 3, seen = 0, resumeRank = null, resumeMediaId = null)
        val items =
            listOf(
                MemoryFixtures.item(0).copy(isSeen = true),
                MemoryFixtures.item(1),
                MemoryFixtures.item(2),
            )
        assertEquals(1, MemoryResume.index(card, items))
    }

    @Test
    fun emptyItems_isSafe() {
        assertEquals(0, MemoryResume.index(MemoryFixtures.card(count = 0), emptyList()))
    }
}
