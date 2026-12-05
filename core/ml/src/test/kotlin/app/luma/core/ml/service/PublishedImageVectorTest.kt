package app.luma.core.ml.service

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PublishedImageVectorTest {
    @Test
    fun duplicateJoiningAnInFlightBatchUsesItsSharedCommittedVector() = runBlocking {
        val vector = floatArrayOf(1f, 0f)
        val reads = mutableListOf<Pair<Long, Long>>()
        val actual =
            publishedImageVector(
                2,
                42,
                { id, seq ->
                    reads += id to seq
                    if (id == 10L) vector else null
                },
                { listOf(2, 10) },
            )
        assertSame(vector, actual)
        assertEquals(listOf(2L to 42L, 10L to 42L), reads)
    }

    @Test
    fun directResultNeverWalksOtherOwnersAndMissingEvidenceStaysMissing() = runBlocking {
        val vector = floatArrayOf(1f)
        assertSame(
            vector,
            publishedImageVector(
                2,
                42,
                { _, _ -> vector },
                {
                    error("direct vector should not query shared owners")
                },
            ),
        )
        assertNull(publishedImageVector(2, 42, { _, _ -> null }, { emptyList() }))
    }
}
