package app.luma.core.data.ml

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MlUpdateRecoveryTest {
    @Test
    fun failedSubscriptionsReconnectAndDeliverLaterResults() = runTest {
        var subscriptions = 0
        val source = flow {
            subscriptions++
            emit(subscriptions)
            if (subscriptions == 1) error("transport disconnected")
        }
        assertEquals(listOf(1, 2), source.recoveringMlUpdates("test").take(2).toList())
        assertEquals(2, subscriptions)
        assertEquals(1_000L, testScheduler.currentTime)
    }

    @Test
    fun completedSubscriptionsCannotSilentlyDisableFutureUpdates() = runTest {
        var subscriptions = 0
        val source = flow { emit(++subscriptions) }
        assertEquals(listOf(1, 2), source.recoveringMlUpdates("test").take(2).toList())
        assertEquals(1_000L, testScheduler.currentTime)
    }

    @Test
    fun aTransientWriteFailureDoesNotDropThePageAfterThreeAttempts() = runTest {
        var attempts = 0
        val committed = mutableListOf<Int>()
        retryMlCommit("faces") {
            attempts++
            if (attempts <= 3) error("writer temporarily unavailable")
            committed += 42
        }
        assertEquals(4, attempts)
        assertEquals(listOf(42), committed)
        assertEquals(6_000L, testScheduler.currentTime)
    }

    @Test
    fun cancellationAndDownstreamFailuresAreNeverRetried() = runTest {
        var attempts = 0
        try {
            retryMlCommit("test") {
                attempts++
                throw CancellationException("owner stopped")
            }
            error("cancellation must propagate")
        } catch (_: CancellationException) {}
        assertEquals(1, attempts)
        var subscriptions = 0
        try {
            flow {
                    subscriptions++
                    emit(1)
                }
                .recoveringMlUpdates("test")
                .collect {
                    throw IllegalArgumentException("downstream rejected result")
                }
            error("downstream failure must propagate")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("downstream"))
        }
        assertEquals(1, subscriptions)
        assertEquals(0L, testScheduler.currentTime)
    }
}
