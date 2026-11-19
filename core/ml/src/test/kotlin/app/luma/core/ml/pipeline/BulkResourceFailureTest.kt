package app.luma.core.ml.pipeline

import app.luma.core.ml.api.AssetId
import app.luma.core.ml.api.AssetRef
import app.luma.core.ml.scheduler.*
import org.junit.Assert.*
import org.junit.Test

class BulkResourceFailureTest {
    private val item =
        ClaimedItem(
            ContentFp("test"),
            "embed.image",
            "version",
            AssetRef(
                AssetId(1),
                "content://test/1",
                1,
                100,
                0,
                0,
                "image/jpeg",
                null,
                false,
                100,
                100,
            ),
            listOf(1L),
            0,
        )

    @Test
    fun memoryPressureCheckpointsRatherThanFailingThePhoto() {
        try {
            outcome(item) { throw OutOfMemoryError("synthetic allocation pressure") }
            fail("expected retryable checkpoint")
        } catch (retry: CheckpointRequested) {
            assertEquals(30_000L, retry.backoffMillis)
        }
    }

    @Test
    fun unreadableContentStillFailsIndividually() {
        val failure = outcome(item) { throw java.io.IOException("private URI must not be logged") }
        assertTrue(failure is BulkOutcome.Fail)
        assertEquals("IOException", (failure as BulkOutcome.Fail).message)
    }
}
