package app.luma.core.ml.models

import app.luma.core.ml.api.InteractiveWork
import app.luma.core.ml.scheduler.CheckpointRequested
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class EmbeddingPriorityTest {
    @Test
    fun bulkStillRunsWhenTheEngineIsFreeDuringInteractiveWork() {
        val priority = EmbeddingPriority()
        InteractiveWork.enter()
        try {
            assertEquals(7, priority.bulk { 7 })
        } finally {
            InteractiveWork.exit()
        }
    }

    @Test
    fun bulkYieldsInsteadOfHoldingTheLaneBehindAQuery() {
        val priority = EmbeddingPriority()
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val holder =
            thread(name = "test-query-holds-engine") {
                priority.query(TimeUnit.SECONDS.toMillis(5)) {
                    held.countDown()
                    release.await()
                }
            }
        held.await()
        InteractiveWork.enter()
        try {
            assertThrows(CheckpointRequested::class.java) {
                priority.bulk { error("the bulk item must not enter the engine") }
            }
        } finally {
            release.countDown()
            holder.join()
            InteractiveWork.exit()
        }
    }
}
