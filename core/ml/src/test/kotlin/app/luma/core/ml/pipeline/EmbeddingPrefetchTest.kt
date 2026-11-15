package app.luma.core.ml.pipeline

import app.luma.core.ml.scheduler.CheckpointRequested
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EmbeddingPrefetchTest {
    @Test
    fun preparesNextImageDuringInferenceWithoutPreparingTheWholeBatch() = runBlocking {
        withTimeout(5_000) {
            val prepared = mutableListOf<Int>()
            val secondPrepared = CompletableDeferred<Unit>()
            val results =
                mapWithEmbeddingPrefetch(
                    items = listOf(1, 2, 3, 4),
                    prepare = { item ->
                        prepared += item
                        if (item == 2) secondPrepared.complete(Unit)
                        "image-$item"
                    },
                    consume = { item, result ->
                        if (item == 1) {
                            // Simulate an in-flight accelerator invoke while Decode prepares next.
                            secondPrepared.await()
                            assertEquals(listOf(1, 2), prepared)
                        }
                        result.getOrThrow()
                    },
                )
            assertEquals(listOf("image-1", "image-2", "image-3", "image-4"), results)
        }
    }

    @Test
    fun failedDecodeIsDeliveredForThatItemAndLaterImagesStillRun() = runBlocking {
        val failure = IOException("unreadable image")
        val results =
            mapWithEmbeddingPrefetch(
                items = listOf(1, 2, 3),
                prepare = { item ->
                    if (item == 2) throw failure
                    item * 10
                },
                consume = { item, result ->
                    if (item == 2) {
                        assertSame(failure, result.exceptionOrNull())
                        -1
                    } else result.getOrThrow()
                },
            )
        assertEquals(listOf(10, -1, 30), results)
    }

    @Test
    fun outOfMemoryIsDeliveredToExistingPerItemFailureHandling() = runBlocking {
        val failure = OutOfMemoryError("decode allocation")
        val results =
            mapWithEmbeddingPrefetch(
                items = listOf(1),
                prepare = { throw failure },
                consume = { _, result -> result.exceptionOrNull() },
            )
        assertSame(failure, results.single())
    }

    @Test
    fun checkpointDuringDecodePropagatesInsteadOfBecomingAnAssetFailure() = runBlocking {
        val checkpoint = CheckpointRequested()
        try {
            withTimeout(5_000) {
                mapWithEmbeddingPrefetch(
                    items = listOf(1),
                    prepare = { throw checkpoint },
                    consume = { _, _ ->
                        fail("checkpoint must not reach per-item failure handling")
                    },
                )
            }
            fail("checkpoint must propagate")
        } catch (actual: CheckpointRequested) {
            // Coroutine stacktrace recovery can copy exceptions across suspension boundaries.
            assertEquals(checkpoint.message, actual.message)
        }
    }

    @Test
    fun consumerCheckpointWaitsForPreparationCleanupBeforeReturning() = runBlocking {
        val nextStarted = CompletableDeferred<Unit>()
        var nextCleanedUp = false
        val checkpoint = CheckpointRequested()
        try {
            withTimeout(5_000) {
                mapWithEmbeddingPrefetch(
                    items = listOf(1, 2, 3),
                    prepare = { item ->
                        if (item == 2) {
                            try {
                                nextStarted.complete(Unit)
                                awaitCancellation()
                            } finally {
                                nextCleanedUp = true
                            }
                        }
                        item
                    },
                    consume = { _, _ ->
                        nextStarted.await()
                        throw checkpoint
                    },
                )
            }
            fail("checkpoint must propagate")
        } catch (actual: CheckpointRequested) {
            assertEquals(checkpoint.message, actual.message)
        }
        assertTrue(nextCleanedUp)
    }
}
